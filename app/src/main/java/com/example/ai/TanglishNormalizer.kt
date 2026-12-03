package com.example.ai

import java.util.Locale

data class TanglishNormalizationResult(
    val originalText: String,
    val normalizedText: String,
    val detectedLanguage: String, // "en", "ta", "tanglish", "hi"
    val isCompound: Boolean,
    val isSingleSimpleRuleCandidate: Boolean,
    val extractedAppTarget: String = "",
    val normalizedFamilyTerms: List<String> = emptyList()
)

enum class BargeInCommand {
    STOP,
    CANCEL,
    PAUSE,
    CONTINUE,
    GO_BACK,
    REPEAT
}

sealed class ChoiceReply {
    data class PickIndex(val zeroBasedIndex: Int) : ChoiceReply()
    data object PickLast : ChoiceReply()
    data object NextPage : ChoiceReply()
    data object PrevPage : ChoiceReply()
    data object Repeat : ChoiceReply()
    data object Cancel : ChoiceReply()
    data class TextMatch(val query: String) : ChoiceReply()
}

data class TanglishTestCase(
    val input: String,
    val expectedKeywords: List<String>,
    val expectCompoundOrAppFlow: Boolean
)

data class TanglishTestOutcome(
    val input: String,
    val normalized: String,
    val detectedLanguage: String,
    val passed: Boolean,
    val detail: String
)

/**
 * Bidirectional Tamil / Tanglish -> Universal Intent Normalizer.
 * Passes BOTH original & normalized text downstream to planner/analyser cleanly.
 */
object TanglishNormalizer {

    private val tamilToRomanAppAliases = mapOf(
        "இன்ஸ்டாகிராம்" to "instagram",
        "இன்ஸ்டா" to "instagram",
        "போட்டோஸ்" to "photos",
        "கேலரி" to "photos",
        "யூடியூப்" to "youtube",
        "வாட்ஸ்அப்" to "whatsapp",
        "குரோம்" to "chrome",
        "மேப்ஸ்" to "maps",
        "செட்டிங்ஸ்" to "settings",
        "கால்குலேட்டர்" to "calculator",
        "கேமரா" to "camera",
        "போன்" to "phone",
        "மெசேஜ்" to "messages",
        "பிளே ஸ்டோர்" to "play store",
        "ஸ்பாடிஃபை" to "spotify"
    )

    private val tamilScriptPhrases = listOf(
        "அதுக்கு அப்புறம்" to "then",
        "முடிஞ்சதும்" to "then",
        "அப்புறம்" to "then",
        "உடனே" to "then",
        "திறந்து" to "open and then",
        "திற" to "open",
        "தேடு" to "search",
        "அனுப்பு" to "send",
        "எடு" to "open",
        "மூடு" to "close",
        "நில்லு" to "stop",
        "சொல்லு" to "speak",
        "பாரு" to "view",
        "போகு" to "go",
        "போ" to "go",
        "திரும்பு" to "go back",
        "பின்னாடி" to "back",
        "அப்பா" to "Dad",
        "அம்மா" to "Mom",
        "அண்ணா" to "elder brother",
        "தம்பி" to "younger brother",
        "அக்கா" to "elder sister",
        "தங்கச்சி" to "younger sister",
        "தாத்தா" to "grandfather",
        "பாட்டி" to "grandmother",
        "முதல்" to "1st",
        "ஒன்னு" to "1",
        "இரண்டு" to "2",
        "ரெண்டு" to "2",
        "மூணு" to "3",
        "நாலு" to "4",
        "அஞ்சு" to "5",
        "கடைசி" to "last",
        "அடுத்த" to "next",
        "முன்னாடி" to "previous",
        "ஆமா" to "yes",
        "சரி" to "ok",
        "வேண்டாம்" to "cancel",
        "இல்ல" to "no",
        "கால் பண்ணு" to "call",
        "கால்" to "call"
    )

    private val romanFamilyMap = linkedMapOf(
        "appa" to "Dad",
        "appaa" to "Dad",
        "amma" to "Mom",
        "ammaa" to "Mom",
        "anna" to "elder brother",
        "annaa" to "elder brother",
        "thambi" to "younger brother",
        "tambi" to "younger brother",
        "akka" to "elder sister",
        "akkaa" to "elder sister",
        "thangachi" to "younger sister",
        "tangachi" to "younger sister",
        "thatha" to "grandfather",
        "thaathaa" to "grandfather",
        "paati" to "grandmother",
        "paatti" to "grandmother",
        "pati" to "grandmother"
    )

    private val ordinalWordToNumber = mapOf(
        "mudhal" to 1, "mudal" to 1, "onnu" to 1, "first" to 1, "1st" to 1, "one" to 1, "1" to 1,
        "rendu" to 2, "irandu" to 2, "second" to 2, "2nd" to 2, "two" to 2, "2" to 2,
        "moonu" to 3, "moondru" to 3, "third" to 3, "3rd" to 3, "three" to 3, "3" to 3,
        "naalu" to 4, "nangu" to 4, "fourth" to 4, "4th" to 4, "four" to 4, "4" to 4,
        "anju" to 5, "aindhu" to 5, "fifth" to 5, "5th" to 5, "five" to 5, "5" to 5
    )

    private val fillers = setOf(
        "da", "pa", "ma", "boss", "bro", "sir", "dhaan", "than", "konjam",
        "ippo", "please", "pls", "ya", "la", "neenga"
    )

    private val connectorPhrases = listOf(
        "adhukku apram", "adukku aprom", "adhuku apram", "mudinjadhum",
        "apram", "aprom", "appuram", "apparam", "udane", "and then", "then", "panni"
    )

    private val tanglishMarkers = setOf(
        "pannu", "panu", "pannunga", "pannidu", "podu", "poduga", "thira", "theri",
        "thedu", "theduu", "theduga", "anuppu", "anupu", "edu", "eduthu", "mooditu",
        "nillu", "sollu", "paaru", "pogu", "thirumbi", "apram", "aprom", "appuram",
        "adhukku", "udane", "mudinjadhum", "appa", "amma", "anna", "thambi", "akka",
        "thangachi", "thatha", "paati", "onnu", "mudhal", "rendu", "moonu", "naalu",
        "anju", "kadaisi", "adutha", "munnadi", "aama", "seri", "vendam", "illa",
        "adha", "adhai", "panni"
    )

    fun detectLanguage(raw: String): String {
        val text = raw.trim()
        if (text.any { it in '\u0B80'..'\u0BFF' }) return "ta"
        if (text.any { it in '\u0900'..'\u097F' }) return "hi"
        val lower = text.lowercase(Locale.US)
        if (Regex("[a-z0-9]+-(la|ku|kku|oda|ah|ai|um)\\b").containsMatchIn(lower)) {
            return "tanglish"
        }
        val words = lower.split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
        if (words.any { it in tanglishMarkers }) return "tanglish"
        return "en"
    }

    fun normalize(raw: String): TanglishNormalizationResult {
        val original = raw.trim()
        if (original.isEmpty()) {
            return TanglishNormalizationResult(
                originalText = "",
                normalizedText = "",
                detectedLanguage = "en",
                isCompound = false,
                isSingleSimpleRuleCandidate = false
            )
        }

        val detectedLang = detectLanguage(original)
        var working = original

        // 1. Replace Tamil Unicode script words/apps first
        for ((ta, rom) in tamilToRomanAppAliases) {
            if (working.contains(ta)) {
                working = working.replace(ta, " $rom ")
            }
        }
        for ((ta, eng) in tamilScriptPhrases) {
            if (working.contains(ta)) {
                working = working.replace(ta, " $eng ")
            }
        }

        // 2. Replace Tamil Unicode numerals if any remain
        working = working
            .replace(Regex("[\u0B80-\u0BFF]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        // 3. Handle connectors cleanly before stripping hyphens/suffixes
        working = working
            .replace(Regex("\\badhukku apram\\b|\\badukku aprom\\b|\\badhuku apram\\b", RegexOption.IGNORE_CASE), " then ")
            .replace(Regex("\\bmudinjadhum\\b|\\bapram\\b|\\baprom\\b|\\bappuram\\b|\\bapparam\\b|\\budane\\b", RegexOption.IGNORE_CASE), " then ")
            .replace(Regex("\\bpanni\\b", RegexOption.IGNORE_CASE), " and ")

        // 4. Parse Tanglish case suffixes: "Instagram-la", "Appa-ku", "WhatsApp-la Amma-ku"
        var extractedApp = ""
        val inAppRegex = Regex("\\b([a-zA-Z0-9_]+)-(la|lae)\\b", RegexOption.IGNORE_CASE)
        working = inAppRegex.replace(working) { mr ->
            val stem = mr.groupValues[1]
            if (extractedApp.isEmpty()) extractedApp = stem
            "in $stem"
        }

        val toTargetRegex = Regex("\\b([a-zA-Z0-9_]+)-(ku|kku|ki)\\b", RegexOption.IGNORE_CASE)
        working = toTargetRegex.replace(working) { mr ->
            val stem = expandFamilyWord(mr.groupValues[1])
            "to $stem"
        }

        val withRegex = Regex("\\b([a-zA-Z0-9_]+)-(oda)\\b", RegexOption.IGNORE_CASE)
        working = withRegex.replace(working) { mr ->
            "with ${expandFamilyWord(mr.groupValues[1])}"
        }

        working = Regex("\\b([a-zA-Z0-9_]+)-(ah|aa|ai|um)\\b", RegexOption.IGNORE_CASE)
            .replace(working) { mr -> expandFamilyWord(mr.groupValues[1]) }

        // 5. Token-by-token verb / family / ordinal / filler normalization
        val tokens = working.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val normalizedFamily = mutableListOf<String>()
        val mapped = mutableListOf<String>()
        for (rawTok in tokens) {
            val clean = rawTok.trim(',', '.', '!', '?')
            val lower = clean.lowercase(Locale.US)
            if (lower in fillers && tokens.size > 1) {
                continue
            }

            // Family expansion
            val fam = romanFamilyMap[lower]
            if (fam != null) {
                normalizedFamily.add(fam)
                mapped.add(fam)
                continue
            }

            // Verbs & control words
            when (lower) {
                "pannu", "panu", "pannunga", "pannidu", "panren", "pannuunga" -> {
                    // In "call pannu" or "search pannu", the verb already precedes pannu
                    if (mapped.lastOrNull()?.lowercase(Locale.US) !in setOf("call", "search", "open", "select", "send", "close", "stop")) {
                        mapped.add("do")
                    }
                }
                "podu", "poduga" -> mapped.add("put")
                "thira", "theri", "tira", "openpanu" -> mapped.add("open")
                "thedu", "theduu", "theduga", "theadu" -> mapped.add("search")
                "anuppu", "anupu", "anupunga" -> mapped.add("send")
                "edu", "eduthu" -> mapped.add("open")
                "mooditu", "moodu" -> mapped.add("close")
                "nillu", "nilu" -> mapped.add("stop")
                "sollu", "sollunga" -> mapped.add("speak")
                "paaru", "paru", "parunga" -> mapped.add("view")
                "pogu", "po", "ponga" -> mapped.add("go")
                "thirumbi", "thirumbu" -> mapped.add("go back")
                "adha", "adhai", "adhu", "atha" -> mapped.add("that")
                "mudhal", "mudal", "onnu" -> mapped.add("first")
                "rendu", "irandu" -> mapped.add("second")
                "moonu", "moondru" -> mapped.add("third")
                "naalu", "nangu" -> mapped.add("fourth")
                "anju", "aindhu" -> mapped.add("fifth")
                "kadaisi" -> mapped.add("last")
                "adutha" -> mapped.add("next")
                "munnadi" -> mapped.add("previous")
                "aama", "aamaa", "seri" -> mapped.add("confirm")
                "vendam", "venam", "illa", "vendaa" -> mapped.add("cancel")
                else -> mapped.add(clean)
            }
        }

        // Reorder SOV simple patterns cleanly into readable normalized forms:
        // e.g., "in instagram cricket search" -> "open instagram and search cricket"
        var normalizedText = mapped.joinToString(" ").replace(Regex("\\s+"), " ").trim()
        normalizedText = reorderSovClauses(normalizedText, extractedApp)

        val lowerNorm = normalizedText.lowercase(Locale.US)
        val hasConnector = connectorPhrases.any {
            original.lowercase(Locale.US).contains(it)
        } || lowerNorm.contains(" then ") || lowerNorm.contains(" and search ") || lowerNorm.contains(" and send ")

        val hasInAppScope = extractedApp.isNotBlank() ||
            Regex("^in\\s+[a-z0-9]+\\s+.+").containsMatchIn(lowerNorm) ||
            (lowerNorm.contains("open ") && (lowerNorm.contains(" search ") || lowerNorm.contains(" send ") || lowerNorm.contains(" select ")))

        val isCompound = hasConnector || hasInAppScope

        // Only allow offline rule-engine short-circuit when NOT compound and NOT in-app navigation!
        val isSingleSimple = !isCompound && lowerNorm.isNotEmpty()

        return TanglishNormalizationResult(
            originalText = original,
            normalizedText = normalizedText.ifBlank { original },
            detectedLanguage = detectedLang,
            isCompound = isCompound,
            isSingleSimpleRuleCandidate = isSingleSimple,
            extractedAppTarget = extractedApp,
            normalizedFamilyTerms = normalizedFamily.distinct()
        )
    }

    private fun reorderSovClauses(text: String, appHint: String): String {
        val t = text.trim()
        // "to Dad call" -> "call Dad"
        Regex("^to\\s+(.+?)\\s+(call|phone|dial|ring)$", RegexOption.IGNORE_CASE).matchEntire(t)?.let {
            return "call ${it.groupValues[1]}"
        }
        // "in Instagram cricket search" -> "open Instagram then search cricket"
        Regex("^in\\s+([a-zA-Z0-9_]+)\\s+(.+?)\\s+search$", RegexOption.IGNORE_CASE).matchEntire(t)?.let {
            return "open ${it.groupValues[1]} then search ${it.groupValues[2]}"
        }
        // "in WhatsApp to Mom hi send" -> "open WhatsApp then send hi to Mom"
        Regex("^in\\s+([a-zA-Z0-9_]+)\\s+to\\s+([a-zA-Z0-9 ]+?)\\s+(.+?)\\s+send$", RegexOption.IGNORE_CASE).matchEntire(t)?.let {
            return "open ${it.groupValues[1]} then send \"${it.groupValues[3]}\" to ${it.groupValues[2]}"
        }
        // "Photos open and beach search" -> "open Photos then search beach"
        Regex("^([a-zA-Z0-9_]+)\\s+open\\s+(?:and|then)\\s+(.+?)\\s+search$", RegexOption.IGNORE_CASE).matchEntire(t)?.let {
            return "open ${it.groupValues[1]} then search ${it.groupValues[2]}"
        }
        // "first result select" -> "select 1st result"
        Regex("^(first|second|third|fourth|fifth|last)\\s+result\\s+select$", RegexOption.IGNORE_CASE).matchEntire(t)?.let {
            return "select ${it.groupValues[1]} result"
        }
        // "then that open" -> "then open that"
        Regex("^then\\s+that\\s+open$", RegexOption.IGNORE_CASE).matchEntire(t)?.let {
            return "then open that"
        }
        if (appHint.isNotBlank() && t.startsWith("in $appHint ", ignoreCase = true) && !t.contains("open ", true)) {
            return "open $appHint then ${t.substring("in $appHint ".length)}"
        }
        return t
    }

    fun expandFamilyWord(word: String): String {
        return romanFamilyMap[word.lowercase(Locale.US)] ?: word
    }

    fun expandFamilyAliasQuery(rawQuery: String): List<String> {
        val q = rawQuery.trim()
        val expanded = expandFamilyWord(q)
        return buildList {
            add(q)
            if (!expanded.equals(q, ignoreCase = true)) {
                add(expanded)
                when (expanded.lowercase(Locale.US)) {
                    "dad" -> { add("father"); add("appa") }
                    "mom" -> { add("mother"); add("amma") }
                    "elder brother" -> { add("brother"); add("anna") }
                    "younger brother" -> { add("brother"); add("thambi") }
                    "elder sister" -> { add("sister"); add("akka") }
                    "younger sister" -> { add("sister"); add("thangachi") }
                    "grandfather" -> { add("grandpa"); add("thatha") }
                    "grandmother" -> { add("grandma"); add("paati") }
                }
            }
        }.distinct()
    }

    fun parseBargeInCommand(raw: String): BargeInCommand? {
        val norm = normalize(raw).normalizedText.lowercase(Locale.US)
        val rawLower = raw.trim().lowercase(Locale.US)
        val combined = "$rawLower $norm"
        return when {
            combined.contains("stop") || Regex("\\bnillu\\b").containsMatchIn(rawLower) || rawLower.contains("நில்லு") ->
                BargeInCommand.STOP
            combined.contains("cancel") || combined.contains("vendam") || rawLower.contains("வேண்டாம்") || rawLower == "illa" ->
                BargeInCommand.CANCEL
            combined.contains("pause") -> BargeInCommand.PAUSE
            combined.contains("continue") || combined.contains("resume") -> BargeInCommand.CONTINUE
            combined.contains("go back") || combined.contains("thirumbi") || rawLower.contains("திரும்பு") ->
                BargeInCommand.GO_BACK
            combined == "repeat" || combined.contains("say again") || combined.contains("thirumba sollu") ->
                BargeInCommand.REPEAT
            else -> null
        }
    }

    fun parseConfirmation(raw: String): Boolean? {
        val norm = normalize(raw).normalizedText.lowercase(Locale.US)
        val lower = raw.trim().lowercase(Locale.US)
        val yesWords = setOf("yes", "yeah", "yep", "confirm", "send", "ok", "okay", "aama", "aamaa", "seri", "do it", "proceed")
        val noWords = setOf("no", "nope", "cancel", "stop", "vendam", "venam", "illa", "dont", "don't", "abort")
        if (noWords.any { lower.contains(it) || norm.contains(it) }) return false
        if (yesWords.any { lower.contains(it) || norm.contains(it) }) return true
        return null
    }

    fun parseChoiceUtterance(raw: String, optionLabels: List<String>): ChoiceReply {
        val clean = raw.trim().lowercase(Locale.US)
        if (clean.contains("cancel") || clean.contains("vendam") || clean.contains("venam") || clean == "no" || clean == "illa" || clean == "stop") {
            return ChoiceReply.Cancel
        }
        if (clean.contains("repeat") || clean.contains("sollu") || clean.contains("again")) {
            return ChoiceReply.Repeat
        }
        if (clean.contains("next") || clean.contains("adutha")) {
            return ChoiceReply.NextPage
        }
        if (clean.contains("previous") || clean.contains("munnadi") || clean.contains("back")) {
            return ChoiceReply.PrevPage
        }
        if (clean.contains("last") || clean.contains("kadaisi")) {
            return ChoiceReply.PickLast
        }
        val words = clean.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        for (w in words) {
            ordinalWordToNumber[w]?.let { num ->
                if (num in 1..optionLabels.size.coerceAtLeast(5)) {
                    return ChoiceReply.PickIndex(num - 1)
                }
            }
        }
        // Match against candidate label words
        optionLabels.forEachIndexed { idx, label ->
            val l = label.lowercase(Locale.US)
            if (l.isNotBlank() && (clean.contains(l) || l.contains(clean))) {
                return ChoiceReply.PickIndex(idx)
            }
        }
        return ChoiceReply.TextMatch(raw.trim())
    }

    /**
     * Lightweight phonetic key for Romanized Tanglish & fuzzy app/contact matching.
     */
    fun phoneticKey(input: String): String {
        return input.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]"), "")
            .replace("ph", "f")
            .replace("th", "t")
            .replace("dh", "d")
            .replace("sh", "s")
            .replace("zh", "l")
            .replace("aa", "a")
            .replace("ee", "i")
            .replace("oo", "u")
            .replace("uu", "u")
            .replace("c", "k")
            .replace(Regex("(.)\\1+"), "$1")
    }

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in a.indices) {
            curr[0] = i + 1
            for (j in b.indices) {
                val cost = if (a[i] == b[j]) 0 else 1
                curr[j + 1] = minOf(curr[j] + 1, prev[j + 1] + 1, prev[j] + cost)
            }
            curr.copyInto(prev)
        }
        return prev[b.length]
    }

    /**
     * Built-in 7 Tanglish validation commands required by Part 4.
     */
    val BUILT_IN_TEST_CASES = listOf(
        TanglishTestCase(
            input = "Instagram-la cricket search pannu",
            expectedKeywords = listOf("instagram", "search", "cricket"),
            expectCompoundOrAppFlow = true
        ),
        TanglishTestCase(
            input = "Appa-ku call pannu",
            expectedKeywords = listOf("call", "dad"),
            expectCompoundOrAppFlow = false
        ),
        TanglishTestCase(
            input = "Photos open panni beach thedu",
            expectedKeywords = listOf("open", "photos", "search", "beach"),
            expectCompoundOrAppFlow = true
        ),
        TanglishTestCase(
            input = "First result select pannu",
            expectedKeywords = listOf("select", "first", "result"),
            expectCompoundOrAppFlow = false
        ),
        TanglishTestCase(
            input = "Aprom adha open pannu",
            expectedKeywords = listOf("then", "open", "that"),
            expectCompoundOrAppFlow = true
        ),
        TanglishTestCase(
            input = "Nillu",
            expectedKeywords = listOf("stop"),
            expectCompoundOrAppFlow = false
        ),
        TanglishTestCase(
            input = "WhatsApp-la Amma-ku hi anuppu",
            expectedKeywords = listOf("open", "whatsapp", "send", "hi", "mom"),
            expectCompoundOrAppFlow = true
        )
    )

    fun runBuiltInTestSuite(): List<TanglishTestOutcome> {
        return BUILT_IN_TEST_CASES.map { tc ->
            val res = normalize(tc.input)
            val normLower = res.normalizedText.lowercase(Locale.US)
            val keywordsMatch = tc.expectedKeywords.all { kw -> normLower.contains(kw) }
            val flowMatch = res.isCompound == tc.expectCompoundOrAppFlow
            val passed = keywordsMatch && flowMatch
            val detail = buildString {
                append("-> \"${res.normalizedText}\" [${res.detectedLanguage}]")
                if (!keywordsMatch) append(" (missing expected keyword)")
                if (!flowMatch) append(" (compound=${res.isCompound}, expected=${tc.expectCompoundOrAppFlow})")
            }
            TanglishTestOutcome(
                input = tc.input,
                normalized = res.normalizedText,
                detectedLanguage = res.detectedLanguage,
                passed = passed,
                detail = detail
            )
        }
    }
}
