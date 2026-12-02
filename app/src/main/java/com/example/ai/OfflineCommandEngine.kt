package com.example.ai

import com.example.data.repo.AppPackageRepository

/**
 * Ultra-fast, zero-network offline intent engine ("small local LLM" router)
 * for instant execution of calls, app launches, flashlight, volume, media,
 * alarms/timers, navigation, and screen node matching without cloud latency.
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
        "mail" to "gmail",
        "browser" to "chrome",
        "play store" to "google play store",
        "maps" to "maps",
        "gallery" to "photos"
    )

    suspend fun tryParseOffline(
        rawCommand: String,
        snapshot: ScreenSnapshot?
    ): JarvisLlmPlan? {
        val cmd = rawCommand.trim()
        if (cmd.isEmpty()) return null
        val lower = cmd.lowercase()
            .replace(Regex("^(hey jarvis|jarvis|please|can you|could you)\\s+"), "")
            .trim()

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

        // 2. SMS: "text mom hello there" / "send sms to alex running late"
        val smsMatch = Regex("^(?:text|sms|send message to|message)\\s+([a-zA-Z0-9+]+)\\s+(.+)$")
            .find(lower)
        if (smsMatch != null) {
            val target = smsMatch.groupValues[1].trim()
            val body = smsMatch.groupValues[2].trim()
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.SEND_SMS, target = target, text = body),
                reply = "Preparing message to $target."
            )
        }

        // 3. YouTube / Web Search: "search youtube for ...", "google ..."
        val ytSearch = Regex("^(?:search youtube for|youtube search|play on youtube)\\s+(.+)$")
            .find(lower)
        if (ytSearch != null) {
            val q = ytSearch.groupValues[1].trim()
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.SEARCH_WEB, target = "youtube", text = q),
                reply = "Searching YouTube for $q."
            )
        }
        val webSearch = Regex("^(?:search google for|google|search web for|search)\\s+(.+)$")
            .find(lower)
        if (webSearch != null) {
            val q = webSearch.groupValues[1].trim()
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.SEARCH_WEB, target = "google", text = q),
                reply = "Searching for $q."
            )
        }

        // 4. Flashlight / Torch
        if (lower.contains("flashlight") || lower.contains("torch")) {
            val mode = when {
                lower.contains("off") -> "off"
                lower.contains("on") -> "on"
                else -> "toggle"
            }
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.FLASHLIGHT, target = mode),
                reply = if (mode == "off") "Flashlight off, boss." else "Flashlight $mode, boss."
            )
        }

        // 5. Volume
        if (lower.contains("volume") || lower == "mute" || lower == "unmute") {
            val mode = when {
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

        // 6. Media playback
        if (lower in setOf("pause", "pause music", "play music", "resume music", "next song", "next track", "skip song", "previous song", "previous track")) {
            val mode = when {
                lower.contains("next") || lower.contains("skip") -> "next"
                lower.contains("prev") -> "previous"
                lower.contains("pause") -> "pause"
                else -> "play"
            }
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.MEDIA, target = mode),
                reply = "Media $mode, boss."
            )
        }

        // 7. Timer & Alarm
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
                reply = "Setting a timer, boss."
            )
        }

        val alarmMatch = Regex("^set (?:an )?alarm(?: for)?\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?")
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

        // 8. System Settings shortcuts
        if (lower.contains("wifi settings") || lower.contains("wi-fi settings") || lower == "open wifi") {
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.OPEN_SETTINGS, target = "wifi"),
                reply = "Opening Wi-Fi settings."
            )
        }
        if (lower.contains("bluetooth settings") || lower == "open bluetooth") {
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.OPEN_SETTINGS, target = "bluetooth"),
                reply = "Opening Bluetooth settings."
            )
        }

        // 9. Global navigation & scrolling
        when (lower) {
            "go home", "home", "home screen" ->
                return singlePlan(JarvisPlannedAction(JarvisActionType.HOME), "Going home.")
            "go back", "back" ->
                return singlePlan(JarvisPlannedAction(JarvisActionType.BACK), "Going back.")
            "scroll down", "swipe down" ->
                return singlePlan(JarvisPlannedAction(JarvisActionType.SCROLL, target = "down"), "Scrolling down.")
            "scroll up", "swipe up" ->
                return singlePlan(JarvisPlannedAction(JarvisActionType.SCROLL, target = "up"), "Scrolling up.")
            "scroll left", "swipe left" ->
                return singlePlan(JarvisPlannedAction(JarvisActionType.SCROLL, target = "left"), "Scrolling left.")
            "scroll right", "swipe right" ->
                return singlePlan(JarvisPlannedAction(JarvisActionType.SCROLL, target = "right"), "Scrolling right.")
        }

        // 10. Open App ("open youtube", "launch whatsapp", "start settings", or direct app name)
        val openMatch = Regex("^(?:open|launch|start|run)\\s+(.+)$").find(lower)
        if (openMatch != null) {
            val requested = openMatch.groupValues[1].trim()
            val mapped = appAliases[requested] ?: requested
            val pkgMatch = appRepo.findBestPackage(mapped)
            if (pkgMatch != null) {
                return singlePlan(
                    action = JarvisPlannedAction(JarvisActionType.OPEN_APP, target = pkgMatch.first),
                    reply = "Opening ${pkgMatch.second}, boss."
                )
            }
            if (mapped == "settings") {
                return singlePlan(
                    action = JarvisPlannedAction(JarvisActionType.OPEN_SETTINGS, target = "main"),
                    reply = "Opening Settings, boss."
                )
            }
        }

        // 11. Click / Type directly on visible Accessibility nodes offline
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
