package com.example.ai

import com.example.data.repo.AppPackageRepository

/**
 * Built-in single-action rule parser & fast-path router.
 * Rule Engine short-circuits ONLY when the entire normalized utterance is ONE simple single action.
 * Compound utterances ("Photos open panni beach thedu") or app-scoped commands ("Instagram-la cricket search pannu")
 * are passed straight to the Universal Task Planner so multi-step plans execute across ANY app.
 */
class OfflineCommandEngine(
    private val appRepo: AppPackageRepository
) {
    suspend fun tryParseOffline(
        rawCommand: String,
        snapshot: ScreenSnapshot?
    ): JarvisLlmPlan? {
        val normResult = TanglishNormalizer.normalize(rawCommand)
        if (normResult.isCompound || !normResult.isSingleSimpleRuleCandidate) {
            return null
        }

        val cleaned = normResult.normalizedText.trim()
        if (cleaned.isEmpty()) return null

        return parseSingleClause(cleaned, snapshot)
    }

    private suspend fun parseSingleClause(
        cmd: String,
        snapshot: ScreenSnapshot?
    ): JarvisLlmPlan? {
        val lower = cmd.lowercase()
            .replace(Regex("^(hey jarvis|jarvis|ok jarvis|hi jarvis|please|can you|could you|jarvis please)\\s+"), "")
            .trim()
        if (lower.isEmpty()) return null

        // If still multi-step after wake prefix removal, do NOT short-circuit!
        if (lower.contains(" then ") || lower.startsWith("in ")) {
            return null
        }

        // 1. Phone Calls: "call mom", "call Dad", "dial 9876543210"
        val callMatch = Regex("^(?:call|dial|ring|phone|make a call to|make call to)\\s+(.+)$")
            .find(lower)
        if (callMatch != null) {
            val target = callMatch.groupValues[1].trim()
            if (target.isNotEmpty()) {
                return singlePlan(
                    action = JarvisPlannedAction(JarvisActionType.CALL, target = target, expectedResult = "Dial $target"),
                    reply = "Calling $target, boss."
                )
            }
        }

        // 2. SMS: "text mom hello there", "send sms to alex running late"
        val smsMatch = Regex("^(?:text|sms|send message to|send sms to)\\s+([a-zA-Z0-9+]+)\\s+(.+)$")
            .find(lower)
        if (smsMatch != null) {
            return singlePlan(
                action = JarvisPlannedAction(
                    JarvisActionType.SEND_SMS,
                    target = smsMatch.groupValues[1].trim(),
                    text = smsMatch.groupValues[2].trim(),
                    expectedResult = "Open SMS draft"
                ),
                reply = "Preparing message to ${smsMatch.groupValues[1].trim()}."
            )
        }

        // 3. Fast-Path Web / Maps (only global queries; in-app search uses Universal Planner!)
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
        val webSearch = Regex("^(?:search google for|google|search web for)\\s+(.+)$")
            .find(lower)
        if (webSearch != null) {
            val q = webSearch.groupValues[1].trim()
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.SEARCH_WEB, target = "google", text = q),
                reply = "Searching for $q."
            )
        }

        // 4. Camera
        if (lower in setOf("take a photo", "take photo", "take picture", "take a picture", "open camera", "record a video", "record video")) {
            val mode = if (lower.contains("video")) "video" else "photo"
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.OPEN_CAMERA, target = mode),
                reply = "Opening camera, boss."
            )
        }

        // 5. Flashlight / Torch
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

        // 6. Brightness
        if (lower.contains("brightness") || lower.contains("screen brighter") || lower.contains("dim screen")) {
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.BRIGHTNESS, target = lower),
                reply = "Adjusting screen brightness."
            )
        }

        // 7. Ringer Mode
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

        // 8. Volume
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

        // 9. Media playback
        if (lower in setOf(
                "pause music", "play music", "resume music", "play",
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

        // 10. Timer & Alarm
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

        // 11. Memory Notes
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

        // 12. Device Status
        if (lower.contains("what time") || lower == "time" ||
            lower.contains("what date") || lower.contains("what day") ||
            lower.contains("battery")
        ) {
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.DEVICE_STATUS, target = lower),
                reply = "Checking status."
            )
        }

        // 13. System Settings shortcuts
        if (lower.contains("wifi settings") || lower.contains("wi-fi settings") || lower == "open wifi") {
            return singlePlan(JarvisPlannedAction(JarvisActionType.OPEN_SETTINGS, target = "wifi"), "Opening Wi-Fi settings.")
        }
        if (lower.contains("bluetooth settings") || lower == "open bluetooth") {
            return singlePlan(JarvisPlannedAction(JarvisActionType.OPEN_SETTINGS, target = "bluetooth"), "Opening Bluetooth settings.")
        }

        // 14. Global Accessibility Actions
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

        // 15. Select Nth result: "select first result", "select 2"
        val selectMatch = Regex("^(?:select|open)\\s+(first|second|third|fourth|fifth|last|1st|2nd|3rd|4th|5th|\\d)(?:\\s+result)?$").find(lower)
        if (selectMatch != null) {
            val ord = selectMatch.groupValues[1]
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.SELECT_RESULT, target = ord),
                reply = "Selecting $ord item, boss."
            )
        }

        // 16. Single "open <app>" command
        val openMatch = Regex("^(?:open|launch|start|run)\\s+(.+)$").find(lower)
        if (openMatch != null) {
            val candidateApp = openMatch.groupValues[1].trim()
            if (candidateApp == "settings") {
                return singlePlan(
                    action = JarvisPlannedAction(JarvisActionType.OPEN_SETTINGS, target = "main"),
                    reply = "Opening Settings, boss."
                )
            }
            val pkgMatch = appRepo.findBestPackage(candidateApp)
            if (pkgMatch != null) {
                return singlePlan(
                    action = JarvisPlannedAction(JarvisActionType.OPEN_APP, target = pkgMatch.first),
                    reply = "Opening ${pkgMatch.second}, boss."
                )
            }
        }

        // 17. Direct UI click/tap/type when on screen
        val clickMatch = Regex("^(?:click|tap|press|tap_text)\\s+(.+)$").find(lower)
        if (clickMatch != null && snapshot != null && snapshot.elements.isNotEmpty()) {
            val targetLabel = clickMatch.groupValues[1].trim()
            return singlePlan(
                action = JarvisPlannedAction(JarvisActionType.TAP_TEXT, target = targetLabel),
                reply = "Tapping $targetLabel."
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
            sourceEngine = "Offline Rule Fast-Path"
        )
    }
}
