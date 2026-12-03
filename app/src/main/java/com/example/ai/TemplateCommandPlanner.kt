package com.example.ai

import com.example.data.local.AppUiKnowledgeEntity
import com.example.data.repo.AppUiKnowledgeRepository
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Tier 1 Template Planner + 10-minute Plan Cache + Permanent App UI Knowledge lookup.
 * Resolves multi-step, app-scoped, English, Tamil, and Tanglish intents locally with ZERO cloud calls,
 * so Tier 0 + Tier 1 handle >= 90% of user commands without spending API quota.
 */
class TemplateCommandPlanner(
    private val uiKnowledgeRepo: AppUiKnowledgeRepository? = null
) {
    private data class CachedPlanEntry(
        val plan: JarvisLlmPlan,
        val cachedAtMs: Long
    )

    private val planCache = ConcurrentHashMap<String, CachedPlanEntry>()

    fun getCachedPlan(
        normalizedCommand: String,
        activePackage: String,
        nowMs: Long = System.currentTimeMillis()
    ): JarvisLlmPlan? {
        pruneExpired(nowMs)
        val key = buildCacheKey(normalizedCommand, activePackage)
        val entry = planCache[key] ?: return null
        if ((nowMs - entry.cachedAtMs) > PLAN_CACHE_TTL_MS) {
            planCache.remove(key)
            return null
        }
        return entry.plan.copy(
            sourceEngine = "10m Plan Cache (0 Cloud)",
            rawJson = entry.plan.rawJson
        )
    }

    fun cachePlan(
        normalizedCommand: String,
        activePackage: String,
        plan: JarvisLlmPlan,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (plan.actions.isEmpty()) return
        pruneExpired(nowMs)
        val key = buildCacheKey(normalizedCommand, activePackage)
        planCache[key] = CachedPlanEntry(plan = plan, cachedAtMs = nowMs)
    }

    fun clearPlanCache() {
        planCache.clear()
    }

    suspend fun tryPlan(
        rawCommand: String,
        normResult: TanglishNormalizationResult = TanglishNormalizer.normalize(rawCommand),
        activePackage: String = "unknown"
    ): JarvisLlmPlan? {
        val knowledge = if (activePackage.isNotBlank() && activePackage != "unknown") {
            runCatching { uiKnowledgeRepo?.getForApp(activePackage).orEmpty() }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        return tryPlanPure(rawCommand, normResult, activePackage, knowledge)
    }

    companion object {
        const val PLAN_CACHE_TTL_MS = 10L * 60L * 1000L

        private val ORDINAL_WORDS = setOf(
            "first", "second", "third", "fourth", "fifth", "last",
            "1st", "2nd", "3rd", "4th", "5th", "1", "2", "3", "4", "5",
            "mudhal", "onnu", "rendu", "moonu", "naalu", "anju", "kadaisi"
        )

        private fun buildCacheKey(normalizedCommand: String, activePackage: String): String {
            return "${activePackage.lowercase(Locale.US)}::${normalizedCommand.trim().lowercase(Locale.US)}"
        }

        /**
         * Pure JVM-testable Tier 1 template planner.
         */
        fun tryPlanPure(
            rawCommand: String,
            normResult: TanglishNormalizationResult = TanglishNormalizer.normalize(rawCommand),
            activePackage: String = "unknown",
            appKnowledge: List<AppUiKnowledgeEntity> = emptyList()
        ): JarvisLlmPlan? {
            val cleanNorm = normResult.normalizedText
                .replace(Regex("^(hey jarvis|jarvis|ok jarvis|hi jarvis|please|can you|could you)\\s+", RegexOption.IGNORE_CASE), "")
                .trim()
            if (cleanNorm.isEmpty()) return null
            val lower = cleanNorm.lowercase(Locale.US)
            val isTanglish = normResult.detectedLanguage == "ta" || normResult.detectedLanguage == "tanglish"

            val searchHint = appKnowledge.firstOrNull {
                it.featureKey == AppUiKnowledgeRepository.FEATURE_SEARCH_BAR ||
                    it.featureKey == AppUiKnowledgeRepository.FEATURE_SEARCH_ICON
            }

            // 1. Follow-up "then open that" / "aprom adha open pannu" / "open that"
            if (lower in setOf("then open that", "open that", "open it", "select that", "click that", "open first", "tap first")) {
                return buildTemplatePlan(
                    actions = listOf(JarvisPlannedAction(JarvisActionType.SELECT_RESULT, target = "1", expectedResult = "Open top item")),
                    reply = if (isTanglish) "Adha open panren boss." else "Opening that item, boss."
                )
            }

            // 2. Media playback in specific app: "play <song> on/in <app>"
            Regex("^(?:open\\s+([a-zA-Z0-9_ ]+?)\\s+(?:and|then)\\s+)?play\\s+(.+?)\\s+(?:on|in)\\s+([a-zA-Z0-9_ ]+)$", RegexOption.IGNORE_CASE)
                .matchEntire(cleanNorm)?.let { m ->
                    val app = m.groupValues[3].trim()
                    val query = m.groupValues[2].trim()
                    if (app.isNotEmpty() && query.isNotEmpty()) {
                        return buildTemplatePlan(
                            actions = listOf(
                                JarvisPlannedAction(JarvisActionType.OPEN_APP, target = app),
                                JarvisPlannedAction(JarvisActionType.WAIT_FOR, target = app, text = "2600"),
                                JarvisPlannedAction(JarvisActionType.SEARCH, target = query, text = query),
                                JarvisPlannedAction(JarvisActionType.WAIT, text = "900"),
                                JarvisPlannedAction(JarvisActionType.SELECT_RESULT, target = "1")
                            ),
                            reply = if (isTanglish) "$app-la $query play panren boss." else "Playing $query on $app, boss."
                        )
                    }
                }

            // 3. Open App + Search Query: "open Instagram then search cricket" / "open Photos and search beach"
            Regex("^(?:open|launch|start)\\s+([a-zA-Z0-9_ ]+?)\\s+(?:then|and)\\s+(?:search|find|look for|check)\\s+(.+)$", RegexOption.IGNORE_CASE)
                .matchEntire(cleanNorm)?.let { m ->
                    val app = m.groupValues[1].trim()
                    val query = m.groupValues[2].trim()
                    if (app.isNotEmpty() && query.isNotEmpty()) {
                        return buildTemplatePlan(
                            actions = listOf(
                                JarvisPlannedAction(JarvisActionType.OPEN_APP, target = app),
                                JarvisPlannedAction(JarvisActionType.WAIT_FOR, target = app, text = "2600"),
                                JarvisPlannedAction(JarvisActionType.SEARCH, target = query, text = query)
                            ),
                            reply = if (isTanglish) "$app-la $query search panren boss." else "Opening $app and searching $query, boss."
                        )
                    }
                }

            // 4. "search <query> on/in <app>" or "find <query> in <app>"
            Regex("^(?:search|find|look up|look for)\\s+(.+?)\\s+(?:on|in|inside)\\s+([a-zA-Z0-9_ ]+)$", RegexOption.IGNORE_CASE)
                .matchEntire(cleanNorm)?.let { m ->
                    val query = m.groupValues[1].trim()
                    val app = m.groupValues[2].trim()
                    if (app.isNotEmpty() && query.isNotEmpty()) {
                        return buildTemplatePlan(
                            actions = listOf(
                                JarvisPlannedAction(JarvisActionType.OPEN_APP, target = app),
                                JarvisPlannedAction(JarvisActionType.WAIT_FOR, target = app, text = "2600"),
                                JarvisPlannedAction(JarvisActionType.SEARCH, target = query, text = query)
                            ),
                            reply = if (isTanglish) "$app-la $query search panren boss." else "Searching $query in $app, boss."
                        )
                    }
                }

            // 5. Messaging in App (normalized from "WhatsApp-la Amma-ku hi anuppu" or natural English)
            Regex("^open\\s+([a-zA-Z0-9_ ]+?)\\s+then\\s+send\\s+\"?(.+?)\"?\\s+to\\s+(.+)$", RegexOption.IGNORE_CASE)
                .matchEntire(cleanNorm)?.let { m ->
                    val app = m.groupValues[1].trim()
                    val msg = m.groupValues[2].trim()
                    val person = m.groupValues[3].trim()
                    return buildTemplatePlan(
                        actions = listOf(
                            JarvisPlannedAction(JarvisActionType.OPEN_APP, target = app),
                            JarvisPlannedAction(JarvisActionType.WAIT_FOR, target = app, text = "2600"),
                            JarvisPlannedAction(JarvisActionType.SEARCH, target = person, text = person),
                            JarvisPlannedAction(JarvisActionType.SELECT_RESULT, target = "1"),
                            JarvisPlannedAction(JarvisActionType.TYPE, target = "", text = msg),
                            JarvisPlannedAction(JarvisActionType.CONFIRM, target = "send")
                        ),
                        reply = if (isTanglish) "$app-la $person-ku message prepare panren boss." else "Preparing $app message for $person, boss."
                    )
                }

            Regex("^(?:send|message|dm)\\s+(.+?)\\s+(?:to\\s+(.+?)|saying\\s+(.+?))\\s+(?:on|in)\\s+([a-zA-Z0-9_ ]+)$", RegexOption.IGNORE_CASE)
                .matchEntire(cleanNorm)?.let { m ->
                    val first = m.groupValues[1].trim()
                    val toPerson = m.groupValues[2].trim()
                    val sayingMsg = m.groupValues[3].trim()
                    val app = m.groupValues[4].trim()
                    val (person, msg) = if (toPerson.isNotEmpty()) {
                        toPerson to first
                    } else {
                        first to sayingMsg
                    }
                    if (person.isNotEmpty() && msg.isNotEmpty() && app.isNotEmpty()) {
                        return buildTemplatePlan(
                            actions = listOf(
                                JarvisPlannedAction(JarvisActionType.OPEN_APP, target = app),
                                JarvisPlannedAction(JarvisActionType.WAIT_FOR, target = app, text = "2600"),
                                JarvisPlannedAction(JarvisActionType.SEARCH, target = person, text = person),
                                JarvisPlannedAction(JarvisActionType.SELECT_RESULT, target = "1"),
                                JarvisPlannedAction(JarvisActionType.TYPE, target = "", text = msg),
                                JarvisPlannedAction(JarvisActionType.CONFIRM, target = "send")
                            ),
                            reply = "Preparing $app message to $person, boss."
                        )
                    }
                }

            // 6. Open App + Tab/Section: "open <app> and/then open/go to/tap <section>" or "in <app> open <section>"
            Regex("^(?:open|launch)\\s+([a-zA-Z0-9_ ]+?)\\s+(?:and|then)\\s+(?:open|go to|tap|click|show|view)\\s+(.+)$", RegexOption.IGNORE_CASE)
                .matchEntire(cleanNorm)?.let { m ->
                    val app = m.groupValues[1].trim()
                    val section = m.groupValues[2].trim()
                    if (app.equals("settings", true)) {
                        return buildTemplatePlan(
                            actions = listOf(
                                JarvisPlannedAction(JarvisActionType.OPEN_SETTINGS, target = "main"),
                                JarvisPlannedAction(JarvisActionType.WAIT, text = "900"),
                                JarvisPlannedAction(JarvisActionType.TAP_TEXT, target = section)
                            ),
                            reply = "Opening $section in Settings, boss."
                        )
                    }
                    return buildTemplatePlan(
                        actions = listOf(
                            JarvisPlannedAction(JarvisActionType.OPEN_APP, target = app),
                            JarvisPlannedAction(JarvisActionType.WAIT_FOR, target = app, text = "2600"),
                            JarvisPlannedAction(JarvisActionType.TAP_TEXT, target = section)
                        ),
                        reply = if (isTanglish) "$app-la $section open panren boss." else "Opening $section in $app, boss."
                    )
                }

            Regex("^in\\s+([a-zA-Z0-9_ ]+?)\\s+(?:open|go to|tap|show|view)\\s+(.+)$", RegexOption.IGNORE_CASE)
                .matchEntire(cleanNorm)?.let { m ->
                    val app = m.groupValues[1].trim()
                    val section = m.groupValues[2].trim()
                    return buildTemplatePlan(
                        actions = listOf(
                            JarvisPlannedAction(JarvisActionType.OPEN_APP, target = app),
                            JarvisPlannedAction(JarvisActionType.WAIT_FOR, target = app, text = "2600"),
                            JarvisPlannedAction(JarvisActionType.TAP_TEXT, target = section)
                        ),
                        reply = "Opening $section in $app, boss."
                    )
                }

            // 7. Generic WhatsApp voice/video call: "call <person> on whatsapp"
            Regex("^(?:call|video call)\\s+(.+?)\\s+(?:on|in)\\s+(whatsapp)$", RegexOption.IGNORE_CASE)
                .matchEntire(cleanNorm)?.let { m ->
                    val person = TanglishNormalizer.expandFamilyWord(m.groupValues[1].trim())
                    val callLabel = if (lower.startsWith("video")) "video call" else "voice call"
                    return buildTemplatePlan(
                        actions = listOf(
                            JarvisPlannedAction(JarvisActionType.OPEN_APP, target = "WhatsApp"),
                            JarvisPlannedAction(JarvisActionType.WAIT_FOR, target = "WhatsApp", text = "2600"),
                            JarvisPlannedAction(JarvisActionType.SEARCH, target = person, text = person),
                            JarvisPlannedAction(JarvisActionType.SELECT_RESULT, target = "1"),
                            JarvisPlannedAction(JarvisActionType.TAP_TEXT, target = callLabel)
                        ),
                        reply = "Starting $callLabel with $person on WhatsApp."
                    )
                }

            // 8. In-current-app search: "search <query>", "find <query>", "<query> search" (leverages permanent AppUiKnowledge!)
            Regex("^(?:search|search for|find|look for)\\s+(.+)$", RegexOption.IGNORE_CASE)
                .matchEntire(cleanNorm)?.let { m ->
                    val q = m.groupValues[1].trim()
                    if (q.isNotEmpty() && !q.contains(" web", true) && !q.contains(" google", true)) {
                        val expectedLabel = searchHint?.targetLabel ?: ""
                        return buildTemplatePlan(
                            actions = listOf(
                                JarvisPlannedAction(
                                    action = JarvisActionType.SEARCH,
                                    target = q,
                                    text = q,
                                    expectedResult = expectedLabel
                                )
                            ),
                            reply = if (isTanglish) "$q search panren boss." else "Searching for $q, boss."
                        )
                    }
                }

            Regex("^(.+?)\\s+search$", RegexOption.IGNORE_CASE).matchEntire(cleanNorm)?.let { m ->
                val q = m.groupValues[1].trim()
                if (q.isNotEmpty() && !q.contains("open ", true)) {
                    return buildTemplatePlan(
                        actions = listOf(JarvisPlannedAction(JarvisActionType.SEARCH, target = q, text = q)),
                        reply = if (isTanglish) "$q search panren boss." else "Searching for $q, boss."
                    )
                }
            }

            // 9. Type / Enter / Write text in current field
            Regex("^(?:type|enter|write|input)\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(cleanNorm)?.let { m ->
                val txt = m.groupValues[1].trim().removeSurrounding("\"")
                if (txt.isNotEmpty()) {
                    return buildTemplatePlan(
                        actions = listOf(JarvisPlannedAction(JarvisActionType.TYPE, target = "", text = txt)),
                        reply = "Typing now, boss."
                    )
                }
            }

            // 10. Ordinal item selection: "open/play/click/tap/select <first..5th/last> [result/video/song/item/photo]"
            Regex("^(?:open|play|click|tap|select|choose)\\s+(?:the\\s+)?(first|second|third|fourth|fifth|last|1st|2nd|3rd|4th|5th|\\d)(?:\\s+(?:result|item|video|song|chat|photo|link|option|one))?$", RegexOption.IGNORE_CASE)
                .matchEntire(cleanNorm)?.let { m ->
                    val ord = m.groupValues[1].lowercase(Locale.US)
                    if (ord in ORDINAL_WORDS) {
                        return buildTemplatePlan(
                            actions = listOf(JarvisPlannedAction(JarvisActionType.SELECT_RESULT, target = ord)),
                            reply = if (isTanglish) "$ord result open panren boss." else "Selecting $ord item, boss."
                        )
                    }
                }

            // 11. Long press / tap / click / press UI label
            Regex("^(?:long press|long click|hold)\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(cleanNorm)?.let { m ->
                val label = m.groupValues[1].trim()
                return buildTemplatePlan(
                    actions = listOf(JarvisPlannedAction(JarvisActionType.LONG_CLICK, target = label)),
                    reply = "Long pressing $label."
                )
            }
            Regex("^(?:tap|click|press|hit|select|confirm)\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(cleanNorm)?.let { m ->
                val label = m.groupValues[1].trim()
                return buildTemplatePlan(
                    actions = listOf(JarvisPlannedAction(JarvisActionType.TAP_TEXT, target = label)),
                    reply = "Tapping $label, boss."
                )
            }

            // 12. Simple 2-step chained commands separated by "then" / "and then"
            if (lower.contains(" then ")) {
                val parts = cleanNorm.split(Regex("\\s+then\\s+", RegexOption.IGNORE_CASE))
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                if (parts.size == 2) {
                    val firstPlan = tryPlanPure(parts[0], TanglishNormalizer.normalize(parts[0]), activePackage, appKnowledge)
                        ?: singleAppOrNavAction(parts[0])
                    val secondPlan = tryPlanPure(parts[1], TanglishNormalizer.normalize(parts[1]), activePackage, appKnowledge)
                        ?: singleAppOrNavAction(parts[1])
                    if (firstPlan != null && secondPlan != null) {
                        val combined = buildList {
                            addAll(firstPlan.actions)
                            if (firstPlan.actions.lastOrNull()?.action == JarvisActionType.OPEN_APP) {
                                add(JarvisPlannedAction(JarvisActionType.WAIT_FOR, target = firstPlan.actions.last().target, text = "2400"))
                            } else {
                                add(JarvisPlannedAction(JarvisActionType.WAIT, text = "600"))
                            }
                            addAll(secondPlan.actions)
                        }
                        return buildTemplatePlan(
                            actions = combined,
                            reply = if (isTanglish) "Seri boss, rendum seiren." else "Running both steps, boss."
                        )
                    }
                }
            }

            // 13. Send / Post / Confirm on screen
            if (lower in setOf("send", "send it", "post it", "submit", "confirm", "done", "ok", "allow", "accept", "next", "continue")) {
                return buildTemplatePlan(
                    actions = listOf(JarvisPlannedAction(JarvisActionType.CONFIRM, target = lower.removeSuffix(" it"))),
                    reply = "Confirming, boss."
                )
            }

            // 14. Scroll to top/bottom or repeat scroll
            when (lower) {
                "scroll to bottom", "go to bottom" -> return buildTemplatePlan(
                    actions = listOf(
                        JarvisPlannedAction(JarvisActionType.SCROLL, target = "down"),
                        JarvisPlannedAction(JarvisActionType.SCROLL, target = "down")
                    ),
                    reply = "Scrolling down."
                )
                "scroll to top", "go to top" -> return buildTemplatePlan(
                    actions = listOf(
                        JarvisPlannedAction(JarvisActionType.SCROLL, target = "up"),
                        JarvisPlannedAction(JarvisActionType.SCROLL, target = "up")
                    ),
                    reply = "Scrolling up."
                )
                "scroll", "scroll down", "next page" -> return buildTemplatePlan(
                    actions = listOf(JarvisPlannedAction(JarvisActionType.SCROLL, target = "down")),
                    reply = "Scrolling down."
                )
                "scroll up", "previous page" -> return buildTemplatePlan(
                    actions = listOf(JarvisPlannedAction(JarvisActionType.SCROLL, target = "up")),
                    reply = "Scrolling up."
                )
            }

            return null
        }

        private fun singleAppOrNavAction(clause: String): JarvisLlmPlan? {
            val c = clause.trim().lowercase(Locale.US)
            Regex("^(?:open|launch|start)\\s+(.+)$").matchEntire(c)?.let { m ->
                val target = m.groupValues[1].trim()
                if (target == "settings") {
                    return buildTemplatePlan(listOf(JarvisPlannedAction(JarvisActionType.OPEN_SETTINGS, target = "main")), "Opening Settings.")
                }
                return buildTemplatePlan(listOf(JarvisPlannedAction(JarvisActionType.OPEN_APP, target = target)), "Opening $target.")
            }
            return when (c) {
                "back", "go back" -> buildTemplatePlan(listOf(JarvisPlannedAction(JarvisActionType.BACK)), "Going back.")
                "home", "go home" -> buildTemplatePlan(listOf(JarvisPlannedAction(JarvisActionType.HOME)), "Going home.")
                "read screen", "describe screen" -> buildTemplatePlan(listOf(JarvisPlannedAction(JarvisActionType.READ_SCREEN)), "Reading screen.")
                else -> null
            }
        }

        private fun buildTemplatePlan(actions: List<JarvisPlannedAction>, reply: String): JarvisLlmPlan {
            val actionsJson = actions.joinToString(",") { a ->
                """{"action":"${a.action.wireName}","target":"${a.target.replace("\"", "\\\"")}","text":"${a.text.replace("\"", "\\\"")}"}"""
            }
            val raw = """{"actions":[$actionsJson],"reply":"${reply.replace("\"", "\\\"")}","done":true}"""
            return JarvisLlmPlan(
                actions = actions,
                spokenReply = reply,
                done = true,
                rawJson = raw,
                sourceEngine = "Tier 1 Template Planner (0 Cloud)"
            )
        }
    }

    private fun pruneExpired(nowMs: Long) {
        val it = planCache.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if ((nowMs - entry.value.cachedAtMs) > PLAN_CACHE_TTL_MS) {
                it.remove()
            }
        }
    }
}
