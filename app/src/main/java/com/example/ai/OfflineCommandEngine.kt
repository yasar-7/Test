package com.example.ai

import com.example.data.repo.AppPackageRepository

/**
 * Stronger built-in offline NLU & multi-intent engine.
 * Supports chained commands ("open youtube and search lo-fi"), 50+ app aliases,
 * calls, WhatsApp, SMS, camera, maps, brightness, ringer, alarms, timers,
 * battery/time/date status, local memory notes, and Accessibility screen actions.
 */
class OfflineCommandEngine(
    private val appRepo: AppPackageRepository
) {
    private val appAliases = mapOf(
        "yt" to "youtube",
        "you tube" to "youtube",
        "insta" to "instagram",
        "ig" to "instagram",
        "wa" to "whatsapp",
        "whats app" to "whatsapp",
        "fb" to "facebook",
        "tg" to "telegram",
        "mail" to "gmail",
        "email" to "gmail",
        "browser" to "chrome",
        "google chrome" to "chrome",
        "play store" to "google play store",
        "playstore" to "google play store",
        "maps" to "maps",
        "google maps" to "maps",
        "gallery" to "photos",
        "google photos" to "photos",
        "dialer" to "phone",
        "messages" to "messages",
        "sms" to "messages",
        "clock" to "clock",
        "alarm" to "clock",
        "calc" to "calculator",
        "cal" to "calendar",
        "music" to "spotify",
        "yt music" to "youtube music"
    )

    suspend fun tryParseOffline(
        rawCommand: String,
        snapshot: ScreenSnapshot?
    ): JarvisLlmPlan? {
        val cleaned = rawCommand.trim()
        if (cleaned.isEmpty()) return null

        // Split multi-step chained commands on " and then " / " then " / " and "
        // (avoid splitting "text Mom milk and bread" or "search cats and dogs")
        val segments = splitChainedSegments(cleaned)
        if (segments.size > 1) {
            val combinedActions = mutableListOf<JarvisPlannedAction>()
            val replies = mutableListOf<String>()
            for ((index, seg) in segments.withIndex()) {
                val parsed = parseSingleClause(seg, snapshot) ?: return null
                if (index > 0 && combinedActions.lastOrNull()?.action == JarvisActionType.OPEN_APP) {
                    combinedActions.add(JarvisPlannedAction(JarvisActionType.WAIT, text = "900"))
                }
                combinedActions.addAll(parsed.actions)
                replies.add(parsed.spokenReply.removeSuffix("."))
            }
            if (combinedActions.isNotEmpty()) {
                val finalReply = replies.joinToString(". ") + "."
                val raw = combinedActions.joinToString(
                    prefix = """{"actions":[""",
                    postfix = """],"reply":"$finalReply","done":true}"""
                ) {
                    """{"action":"${it.action.wireName}","target":"${it.target}","text":"${it.text}"}"""
                }
                return JarvisLlmPlan(
                    actions = combinedActions,
                    spokenReply = finalReply,
                    done = true,
                    rawJson = raw,
                    sourceEngine = "Offline Multi-Intent Engine"
                )
            }
        }

        return parseSingleClause(cleaned, snapshot)
    }

    private fun splitChainedSegments(text: String): List<String> {
        val lower = text.lowercase()
        if (lower.startsWith("remember ") || lower.startsWith("text ") ||
            lower.startsWith("send ") || lower.startsWith("whatsapp ") ||
            lower.startsWith("search ") || lower.startsWith("google ")
        ) {
            return listOf(text)
        }
        val parts = text.split(Regex("\\s+(?:and then|then|and)\\s+", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        return if (parts.size in 2..4) parts else listOf(text)
    }

    private suspend fun parseSingleClause(
        rawCommand: String,
        snapshot: ScreenSnapshot?
    ): JarvisLlmPlan? {
        val cmd = rawCommand.trim()
        val lower = cmd.lowercase()
            .replace(Regex("^(hey jarvis|jarvis|ok jarvis|hi jarvis|please|can you|could you|jarvis please)\\s+"), "")
            .trim()
        if (lower.isEmpty()) return null

        // 1. Phone Calls: "call mom", "dial 9876543210", "make a call to Alex"
        val callMatch = Regex("^(?:call|dial|ring|phone|make a call to|make call to)\\s+(.+)$")
            .find(lower)
        if (callMatch != null) {
            val target = callMatch.groupValues[1].trim()
            if (target.isNotEmpty()) {
                return singlePlan(
                    action = JarvisPlannedAction(JarvisActionType.CALL, target = target),
                    reply = "Calling $target, boss."
                )
            }
        }

        // 2. WhatsApp message: "whatsapp mom hello there", "send whatsapp to alex hi"
        val waMatch = Regex("^(?:whatsapp|send whatsapp to|send a whatsapp to)\\s+([a-zA-Z0-9+]+)\\s+(.+)$")
            .find(lower)
        if (waMatch != null) {
            return singlePlan(
                action = JarvisPlannedAction(
                    JarvisActionType.SEND_WHATSAPP,
                    target = waMatch.groupValues[1].trim(),
                    text = waMatch.groupValues[2].trim()
                ),
                reply = "Opening WhatsApp for ${waMatch.groupValues[1].trim()}."
            )
        }

        // 3. SMS: "text mom hello there", "send sms to alex running late"
        val smsMatch = Regex("^(?:text|sms|send message to|send sms to|message)\\s+([a-zA-Z0-9+]+)\\s+(.+)$")
            .find(lower)
        if (smsMatch != null) {
            return singlePlan(
                action = JarvisPlannedAction(
                    JarvisActionType.SEND_SMS,
                    target = smsMatch.groupValues[1].trim(),
                    text = smsMatch.groupValues[2].trim()
                ),
                reply = "Preparing message to ${smsMatch.groupValues[1].trim()}."
            )
        }

        // 4. YouTube / Web / Maps Search
        val ytSearch = Regex("^(?:search youtube for|youtube search|play on youtube|search on youtube for)\\s+(.+)$")
            .find(lower)
        if (ytSearch != null) {
            val q = ytSearch.groupValues[1].trim()
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.SEARCH_WEB, target = "youtube", text = q),
                reply = "Searching YouTube for $q."
            )
        }
        val mapsMatch = Regex("^(?:navigate to|directions to|take me to|route to|find on maps)\\s+(.+)$")
            .find(lower)
        if (mapsMatch != null) {
            val dest = mapsMatch.groupValues[1].trim()
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.NAVIGATE_MAPS, target = dest),
                reply = "Opening directions to $dest."
            )
        }
        val webSearch = Regex("^(?:search google for|google|search web for|search for|search)\\s+(.+)$")
            .find(lower)
        if (webSearch != null) {
            val q = webSearch.groupValues[1].trim()
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.SEARCH_WEB, target = "google", text = q),
                reply = "Searching for $q."
            )
        }

        // 5. Camera
        if (lower in setOf("take a photo", "take photo", "take picture", "take a picture", "open camera", "record a video", "record video")) {
            val mode = if (lower.contains("video")) "video" else "photo"
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.OPEN_CAMERA, target = mode),
                reply = "Opening camera, boss."
            )
        }

        // 6. Flashlight / Torch
        if (lower.contains("flashlight") || lower.contains("torch") || lower.contains("flash light")) {
            val mode = when {
                lower.contains("off") -> "off"
                lower.contains("on") -> "on"
                else -> "toggle"
            }
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.FLASHLIGHT, target = mode),
                reply = "Flashlight $mode, boss."
            )
        }

        // 7. Brightness
        if (lower.contains("brightness") || lower.contains("screen brighter") || lower.contains("dim screen")) {
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.BRIGHTNESS, target = lower),
                reply = "Adjusting screen brightness."
            )
        }

        // 8. Ringer Mode (Silent / Vibrate / Normal)
        if (lower.contains("silent mode") || lower.contains("vibrate mode") || lower.contains("ring mode") ||
            lower == "silent" || lower == "vibrate" || lower == "do not disturb"
        ) {
            val mode = when {
                lower.contains("vibrate") -> "vibrate"
                lower.contains("ring") || lower.contains("normal") -> "normal"
                else -> "silent"
            }
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.RINGER_MODE, target = mode),
                reply = "Setting phone to $mode mode."
            )
        }

        // 9. Volume
        if (lower.contains("volume") || lower == "mute" || lower == "unmute") {
            val mode = when {
                lower.contains("max") || lower.contains("full") -> "max"
                lower.contains("up") || lower.contains("increase") || lower.contains("raise") -> "up"
                lower.contains("down") || lower.contains("decrease") || lower.contains("lower") -> "down"
                lower.contains("unmute") -> "unmute"
                lower.contains("mute") -> "mute"
                else -> "show"
            }
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.VOLUME, target = mode),
                reply = "Adjusted volume."
            )
        }

        // 10. Media playback
        if (lower in setOf(
                "pause", "pause music", "play music", "resume music", "play",
                "next song", "next track", "skip song", "skip track", "previous song", "previous track", "stop music"
            )
        ) {
            val mode = when {
                lower.contains("next") || lower.contains("skip") -> "next"
                lower.contains("prev") -> "previous"
                lower.contains("pause") -> "pause"
                lower.contains("stop") -> "stop"
                else -> "play"
            }
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.MEDIA, target = mode),
                reply = "Media $mode, boss."
            )
        }

        // 11. Timer & Alarm
        val timerMatch = Regex("^set (?:a )?timer(?: for)?\\s+(\\d+)\\s*(second|seconds|sec|minute|minutes|min|hour|hours)?")
            .find(lower)
        if (timerMatch != null) {
            val amount = timerMatch.groupValues[1].toIntOrNull() ?: 1
            val unit = timerMatch.groupValues[2]
            val seconds = when {
                unit.startsWith("hour") -> amount * 3600
                unit.startsWith("min") -> amount * 60
                else -> amount
            }
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.SET_TIMER, target = seconds.toString(), text = "Jarvis Timer"),
                reply = "Setting timer, boss."
            )
        }

        val alarmMatch = Regex("^(?:set (?:an )?alarm|wake me up)(?: for| at)?\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?")
            .find(lower)
        if (alarmMatch != null) {
            var hour = alarmMatch.groupValues[1].toIntOrNull() ?: 7
            val min = alarmMatch.groupValues[2].toIntOrNull() ?: 0
            val amPm = alarmMatch.groupValues[3]
            if (amPm == "pm" && hour < 12) hour += 12
            if (amPm == "am" && hour == 12) hour = 0
            val hhmm = String.format("%02d:%02d", hour.coerceIn(0, 23), min.coerceIn(0, 59))
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.SET_ALARM, target = hhmm, text = "Jarvis Alarm"),
                reply = "Setting alarm for $hhmm."
            )
        }

        // 12. Memory Notes ("remember ...", "what did I remember")
        val rememberMatch = Regex("^(?:remember|save note|note down)(?: that)?\\s+(.+)$").find(lower)
        if (rememberMatch != null) {
            val content = rememberMatch.groupValues[1].trim()
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.REMEMBER_NOTE, text = content),
                reply = "I've saved that, boss."
            )
        }
        if (lower.contains("what did i") && lower.contains("remember") ||
            lower in setOf("recall notes", "my notes", "read my notes", "what did i save")
        ) {
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.RECALL_NOTES),
                reply = "Checking your saved notes."
            )
        }

        // 13. Device Status (Time, Date, Battery)
        if (lower.contains("what time") || lower == "time" ||
            lower.contains("what date") || lower.contains("what day") ||
            lower.contains("battery")
        ) {
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.DEVICE_STATUS, target = lower),
                reply = "Checking status."
            )
        }

        // 14. System Settings shortcuts
        if (lower.contains("wifi settings") || lower.contains("wi-fi settings") || lower == "open wifi") {
            return singlePlan(JarvisPlannedAction(JarvisActionType.OPEN_SETTINGS, target = "wifi"), "Opening Wi-Fi settings.")
        }
        if (lower.contains("bluetooth settings") || lower == "open bluetooth") {
            return singlePlan(JarvisPlannedAction(JarvisActionType.OPEN_SETTINGS, target = "bluetooth"), "Opening Bluetooth settings.")
        }

        // 15. Global Accessibility Actions & Screen Reading
        when (lower) {
            "go home", "home", "home screen" ->
                return singlePlan(JarvisPlannedAction(JarvisActionType.HOME), "Going home.")
            "go back", "back" ->
                return singlePlan(JarvisPlannedAction(JarvisActionType.BACK), "Going back.")
            "recent apps", "recents", "switch apps", "show recent apps" ->
                return singlePlan(JarvisPlannedAction(JarvisActionType.RECENT_APPS), "Opening recent apps.")
            "open notifications", "show notifications", "notifications" ->
                return singlePlan(JarvisPlannedAction(JarvisActionType.OPEN_NOTIFICATIONS), "Opening notifications.")
            "open quick settings", "quick settings" ->
                return singlePlan(JarvisPlannedAction(JarvisActionType.OPEN_QUICK_SETTINGS), "Opening quick settings.")
            "take screenshot", "take a screenshot", "screenshot" ->
                return singlePlan(JarvisPlannedAction(JarvisActionType.TAKE_SCREENSHOT), "Taking screenshot.")
            "lock screen", "lock phone", "turn off screen" ->
                return singlePlan(JarvisPlannedAction(JarvisActionType.LOCK_SCREEN), "Locking screen.")
            "read screen", "what is on my screen", "what's on my screen", "describe screen" ->
                return singlePlan(JarvisPlannedAction(JarvisActionType.READ_SCREEN), "Reading screen.")
            "scroll down", "swipe down" ->
                return singlePlan(JarvisPlannedAction(JarvisActionType.SCROLL, target = "down"), "Scrolling down.")
            "scroll up", "swipe up" ->
                return singlePlan(JarvisPlannedAction(JarvisActionType.SCROLL, target = "up"), "Scrolling up.")
            "scroll left", "swipe left" ->
                return singlePlan(JarvisPlannedAction(JarvisActionType.SCROLL, target = "left"), "Scrolling left.")
            "scroll right", "swipe right" ->
                return singlePlan(JarvisPlannedAction(JarvisActionType.SCROLL, target = "right"), "Scrolling right.")
        }

        // 16. Open App ("open youtube", "launch whatsapp", "start settings", or direct app name)
        val openMatch = Regex("^(?:open|launch|start|run)\\s+(.+)$").find(lower)
        val candidateApp = openMatch?.groupValues?.get(1)?.trim() ?: lower
        val mappedApp = appAliases[candidateApp] ?: candidateApp
        val pkgMatch = appRepo.findBestPackage(mappedApp)
        if (pkgMatch != null && (openMatch != null || candidateApp.split(" ").size <= 2)) {
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.OPEN_APP, target = pkgMatch.first),
                reply = "Opening ${pkgMatch.second}, boss."
            )
        }
        if (openMatch != null && mappedApp == "settings") {
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.OPEN_SETTINGS, target = "main"),
                reply = "Opening Settings, boss."
            )
        }

        // 17. Long-click / Click / Type directly on visible Accessibility nodes offline
        val longClickMatch = Regex("^(?:long press|hold|long click)\\s+(.+)$").find(lower)
        if (longClickMatch != null && snapshot != null && snapshot.elements.isNotEmpty()) {
            val targetLabel = longClickMatch.groupValues[1].trim()
            val node = snapshot.elements.firstOrNull { it.label.equals(targetLabel, ignoreCase = true) }
                ?: snapshot.elements.firstOrNull { it.label.contains(targetLabel, ignoreCase = true) }
            if (node != null) {
                return singlePlan(
                    action = JarvisPlannedAction(JarvisActionType.LONG_CLICK, target = "#${node.id}"),
                    reply = "Long pressing ${node.label}."
                )
            }
        }

        val clickMatch = Regex("^(?:click|tap|press|select)\\s+(.+)$").find(lower)
        if (clickMatch != null && snapshot != null && snapshot.elements.isNotEmpty()) {
            val targetLabel = clickMatch.groupValues[1].trim()
            val node = snapshot.elements.firstOrNull { it.label.equals(targetLabel, ignoreCase = true) }
                ?: snapshot.elements.firstOrNull { it.label.contains(targetLabel, ignoreCase = true) }
            if (node != null) {
                return singlePlan(
                    action = JarvisPlannedAction(JarvisActionType.CLICK, target = "#${node.id}"),
                    reply = "Tapping ${node.label}."
                )
            }
        }

        val typeMatch = Regex("^(?:type|write|enter)\\s+(.+)$").find(lower)
        if (typeMatch != null) {
            val textToType = cmd.substring(cmd.indexOf(' ') + 1).trim()
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.TYPE, target = "", text = textToType),
                reply = "Typing \"$textToType\"."
            )
        }

        return null
    }

    private fun singlePlan(action: JarvisPlannedAction, reply: String): JarvisLlmPlan {
        val raw = """{"actions":[{"action":"${action.action.wireName}","target":"${action.target}","text":"${action.text}"}],"reply":"$reply","done":true}"""
        return JarvisLlmPlan(
            actions = listOf(action),
            spokenReply = reply,
            done = true,
            rawJson = raw,
            sourceEngine = "Offline Small Engine"
        )
    }
}
