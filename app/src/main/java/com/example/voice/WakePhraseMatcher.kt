package com.example.voice

data class WakeMatchResult(
    val matched: Boolean,
    val trailingCommand: String = ""
)

object WakePhraseMatcher {
    private val wakeRegexes = listOf(
        Regex("\\b(?:hey|hi|ok|okay|yo|hello|a|dai)\\s+(?:jarvis|jarvas|javis|jervis|garvis|jarves|charvis|service)\\b[,.!?\\s]*(.*)"),
        Regex("\\b(?:jarvis|jarvas|javis|jervis|garvis|jarves|ஜார்விஸ்)\\b[,.!?\\s]*(.*)")
    )

    fun match(hypotheses: List<String>): WakeMatchResult {
        for (raw in hypotheses) {
            val lower = raw.lowercase().trim()
            if (lower.isEmpty()) continue
            for (regex in wakeRegexes) {
                val found = regex.find(lower)
                if (found != null) {
                    val trailing = found.groupValues.getOrNull(1)?.trim().orEmpty()
                    return WakeMatchResult(matched = true, trailingCommand = trailing)
                }
            }
        }
        return WakeMatchResult(matched = false)
    }
}
