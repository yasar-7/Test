package com.example

import android.graphics.Rect
import com.example.ai.BargeInCommand
import com.example.ai.ChoiceReply
import com.example.ai.CompactUiNode
import com.example.ai.JarvisActionType
import com.example.ai.JarvisLlmPlan
import com.example.ai.JarvisLlmPlanner
import com.example.ai.JarvisPlannedAction
import com.example.ai.LimitProofQuotaEngine
import com.example.ai.ScreenSnapshot
import com.example.ai.TanglishNormalizer
import com.example.ai.TemplateCommandPlanner
import com.example.data.prefs.AiProvider
import com.example.data.prefs.ApiKeyEntry
import com.example.data.prefs.ApiKeyVault
import com.example.data.prefs.KeyHealthStatus
import com.example.data.prefs.KeyTier
import com.example.data.repo.AppPackageRepository
import com.example.voice.WakePhraseMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisActionModelsTest {
    @Test
    fun actionTypeWireMapping_resolvesAllUniversalActionsWithoutAppHardcoding() {
        assertEquals(JarvisActionType.OPEN_APP, JarvisActionType.fromWire("open_app"))
        assertEquals(JarvisActionType.OPEN_APP, JarvisActionType.fromWire("launch_app"))
        assertEquals(JarvisActionType.SEARCH, JarvisActionType.fromWire("search"))
        assertEquals(JarvisActionType.TAP_TEXT, JarvisActionType.fromWire("tap_text"))
        assertEquals(JarvisActionType.TAP_TEXT, JarvisActionType.fromWire("tap"))
        assertEquals(JarvisActionType.CLICK, JarvisActionType.fromWire("click"))
        assertEquals(JarvisActionType.LONG_CLICK, JarvisActionType.fromWire("long_click"))
        assertEquals(JarvisActionType.TYPE, JarvisActionType.fromWire("TYPE"))
        assertEquals(JarvisActionType.SCROLL, JarvisActionType.fromWire("scroll"))
        assertEquals(JarvisActionType.SELECT_RESULT, JarvisActionType.fromWire("select_result"))
        assertEquals(JarvisActionType.CONFIRM, JarvisActionType.fromWire("confirm"))
        assertEquals(JarvisActionType.BACK, JarvisActionType.fromWire("back"))
        assertEquals(JarvisActionType.HOME, JarvisActionType.fromWire("home"))
        assertEquals(JarvisActionType.RECENT_APPS, JarvisActionType.fromWire("recent_apps"))
        assertEquals(JarvisActionType.OPEN_NOTIFICATIONS, JarvisActionType.fromWire("open_notifications"))
        assertEquals(JarvisActionType.OPEN_QUICK_SETTINGS, JarvisActionType.fromWire("open_quick_settings"))
        assertEquals(JarvisActionType.TAKE_SCREENSHOT, JarvisActionType.fromWire("take_screenshot"))
        assertEquals(JarvisActionType.LOCK_SCREEN, JarvisActionType.fromWire("lock_screen"))
        assertEquals(JarvisActionType.READ_SCREEN, JarvisActionType.fromWire("read_screen"))
        assertEquals(JarvisActionType.WAIT, JarvisActionType.fromWire("wait"))
        assertEquals(JarvisActionType.WAIT_FOR, JarvisActionType.fromWire("wait_for"))
        assertEquals(JarvisActionType.SPEAK, JarvisActionType.fromWire("speak"))
        assertEquals(JarvisActionType.CALL, JarvisActionType.fromWire("call"))
        assertEquals(JarvisActionType.SEND_SMS, JarvisActionType.fromWire("send_sms"))
        assertEquals(JarvisActionType.SEARCH_WEB, JarvisActionType.fromWire("search_web"))
        assertEquals(JarvisActionType.NAVIGATE_MAPS, JarvisActionType.fromWire("navigate_maps"))
        assertEquals(JarvisActionType.OPEN_CAMERA, JarvisActionType.fromWire("open_camera"))
        assertEquals(JarvisActionType.FLASHLIGHT, JarvisActionType.fromWire("flashlight"))
        assertEquals(JarvisActionType.VOLUME, JarvisActionType.fromWire("volume"))
        assertEquals(JarvisActionType.BRIGHTNESS, JarvisActionType.fromWire("brightness"))
        assertEquals(JarvisActionType.RINGER_MODE, JarvisActionType.fromWire("ringer_mode"))
        assertEquals(JarvisActionType.MEDIA, JarvisActionType.fromWire("media"))
        assertEquals(JarvisActionType.SET_ALARM, JarvisActionType.fromWire("set_alarm"))
        assertEquals(JarvisActionType.SET_TIMER, JarvisActionType.fromWire("set_timer"))
        assertEquals(JarvisActionType.OPEN_SETTINGS, JarvisActionType.fromWire("open_settings"))
        assertEquals(JarvisActionType.REMEMBER_NOTE, JarvisActionType.fromWire("remember_note"))
        assertEquals(JarvisActionType.RECALL_NOTES, JarvisActionType.fromWire("recall_notes"))
        assertEquals(JarvisActionType.DEVICE_STATUS, JarvisActionType.fromWire("device_status"))
        assertFalse(JarvisActionType.isKnownWire("send_whatsapp"))
    }

    @Test
    fun tanglishBuiltIn7TestCases_allPassAndDetectCompoundCorrectly() {
        val outcomes = TanglishNormalizer.runBuiltInTestSuite()
        assertEquals(7, outcomes.size)
        outcomes.forEach { outcome ->
            assertTrue("Expected pass for '${outcome.input}': ${outcome.detail}", outcome.passed)
        }
    }

    @Test
    fun tanglishBargeInConfirmationAndChoice_parsesEnglishTamilAndTanglish() {
        assertEquals(BargeInCommand.STOP, TanglishNormalizer.parseBargeInCommand("Nillu"))
        assertEquals(BargeInCommand.CANCEL, TanglishNormalizer.parseBargeInCommand("Vendam"))
        assertEquals(BargeInCommand.GO_BACK, TanglishNormalizer.parseBargeInCommand("thirumbi po"))
        assertEquals(true, TanglishNormalizer.parseConfirmation("Aama boss"))
        assertEquals(false, TanglishNormalizer.parseConfirmation("Vendam"))
        assertEquals(ChoiceReply.PickIndex(1), TanglishNormalizer.parseChoiceUtterance("rendu", listOf("First", "Second")))
        assertEquals(ChoiceReply.PickLast, TanglishNormalizer.parseChoiceUtterance("kadaisi", listOf("A", "B")))
    }

    @Test
    fun wakePhraseMatcher_matchesPhoneticVariantsAndInlineCommands() {
        val direct = WakePhraseMatcher.match(listOf("Hey Jarvis"))
        assertTrue(direct.matched)
        assertEquals("", direct.trailingCommand)

        val phonetic = WakePhraseMatcher.match(listOf("some noise", "hey javis open youtube"))
        assertTrue(phonetic.matched)
        assertEquals("open youtube", phonetic.trailingCommand)

        val bareWake = WakePhraseMatcher.match(listOf("jarvis, turn on flashlight"))
        assertTrue(bareWake.matched)
        assertEquals("turn on flashlight", bareWake.trailingCommand)

        val nonWake = WakePhraseMatcher.match(listOf("open the weather app"))
        assertFalse(nonWake.matched)
    }

    @Test
    fun apiKeyVault_prefixDetectionAndConflictGuard_neverDefaultsUnknownToOpenAi() {
        assertEquals(AiProvider.GEMINI, ApiKeyVault.matchPrefixPreset("AIzaSyTest123"))
        assertEquals(AiProvider.GEMINI, ApiKeyVault.matchPrefixPreset("AQ.AbCdEfGh123"))
        assertEquals(AiProvider.OPENROUTER, ApiKeyVault.matchPrefixPreset("sk-or-v1-abc"))
        assertEquals(AiProvider.GROQ, ApiKeyVault.matchPrefixPreset("gsk_test123"))
        assertEquals(AiProvider.CEREBRAS, ApiKeyVault.matchPrefixPreset("csk-test123"))
        assertEquals(AiProvider.NVIDIA_NIM, ApiKeyVault.matchPrefixPreset("nvapi-test123"))
        assertEquals(AiProvider.HUGGING_FACE, ApiKeyVault.matchPrefixPreset("hf_test123"))
        assertEquals(AiProvider.GITHUB_MODELS, ApiKeyVault.matchPrefixPreset("ghp_test123"))
        assertEquals(AiProvider.GITHUB_MODELS, ApiKeyVault.matchPrefixPreset("github_pat_test123"))
        assertEquals(AiProvider.ANTHROPIC, ApiKeyVault.matchPrefixPreset("sk-ant-api03-test"))
        assertEquals(AiProvider.OPENAI, ApiKeyVault.matchPrefixPreset("sk-proj-test123"))

        assertNull(ApiKeyVault.matchPrefixPreset("mistral-unknown-key-999"))
        val planner = JarvisLlmPlanner()
        assertEquals(AiProvider.AUTO, planner.resolveProvider(AiProvider.AUTO, "unknown-vendor-key-123", ""))

        assertEquals(AiProvider.OPENROUTER, ApiKeyVault.detectConflictingPrefixProvider("sk-or-v1-abc", AiProvider.OPENAI))
        assertEquals(AiProvider.GEMINI, ApiKeyVault.detectConflictingPrefixProvider("AIzaSyTest", AiProvider.GROQ))
        assertNull(ApiKeyVault.detectConflictingPrefixProvider("gsk_test123", AiProvider.GROQ))
    }

    @Test
    fun apiKeyHealth_reflectsInvalidBillingCooldownAndScore() {
        val healthy = ApiKeyEntry(label = "Free", provider = AiProvider.GROQ, successCount = 9, failureCount = 1, avgLatencyMs = 800L)
        assertEquals(KeyHealthStatus.HEALTHY, healthy.healthStatus())
        assertTrue(healthy.healthScore() >= 85)

        val invalid = healthy.copy(invalidKey = true)
        assertEquals(KeyHealthStatus.INVALID, invalid.healthStatus())
        assertEquals(0, invalid.healthScore())

        val billing = healthy.copy(needsBilling = true)
        assertEquals(KeyHealthStatus.NEEDS_BILLING, billing.healthStatus())
        assertEquals(0, billing.healthScore())
    }

    @Test
    fun freePresetsAndTiers_paidDefaultsToOpenAiAndAnthropicOnly() {
        assertEquals(KeyTier.PAID, AiProvider.OPENAI.defaultTier)
        assertEquals(KeyTier.PAID, AiProvider.ANTHROPIC.defaultTier)
        val freeProbeOrder = AiProvider.freePresetProbeOrder()
        assertFalse(freeProbeOrder.contains(AiProvider.OPENAI))
        assertFalse(freeProbeOrder.contains(AiProvider.ANTHROPIC))
        assertEquals(8, freeProbeOrder.size)
        assertTrue(freeProbeOrder.all { it.defaultTier == KeyTier.FREE })
    }

    @Test
    fun llmPlanner_sortsFastAndFreeModelsFirst_andEscalatesStronger() {
        val planner = JarvisLlmPlanner()
        val sortedGemini = planner.sortModelsBestFastFirst(
            AiProvider.GEMINI,
            listOf("gemini-3.5-pro", "gemini-3.5-flash", "gemini-3.5-flash-lite")
        )
        assertEquals("gemini-3.5-flash-lite", sortedGemini.first())
        assertTrue(sortedGemini.none { it.contains("gemini-2.") })

        val openRouterModels = listOf(
            "openai/gpt-4o",
            "meta-llama/llama-3.1-70b-instruct:free",
            "google/gemini-3.5-flash-lite:free"
        )
        val sortedOr = planner.sortModelsBestFastFirst(AiProvider.OPENROUTER, openRouterModels)
        assertEquals("google/gemini-3.5-flash-lite:free", sortedOr.first())

        val stronger = planner.pickStrongerModel(AiProvider.GEMINI, sortedGemini, "gemini-3.5-flash-lite")
        assertEquals("gemini-3.5-pro", stronger)
    }

    @Test
    fun appPackageRepository_autoDetectsBankingAndUpiApps() {
        assertTrue(AppPackageRepository.isSensitiveFinanceOrBankingApp("com.phonepe.app", "PhonePe"))
        assertTrue(AppPackageRepository.isSensitiveFinanceOrBankingApp("com.sbi.lotusintouch", "YONO SBI"))
        assertTrue(AppPackageRepository.isSensitiveFinanceOrBankingApp("com.google.android.apps.nbu.paisa.user", "GPay"))
        assertFalse(AppPackageRepository.isSensitiveFinanceOrBankingApp("com.google.android.youtube", "YouTube"))
    }

    @Test
    fun screenSnapshot_emptyAndOcrNodeFormatting() {
        val empty = ScreenSnapshot(packageName = "com.test", elements = emptyList())
        assertTrue(empty.isTreeEmpty)
        assertTrue(empty.toCompactPrompt().contains("NONE"))

        val ocrNode = CompactUiNode(
            id = 4,
            classShort = "OCR",
            label = "Confirm",
            bounds = Rect(120, 800, 360, 880),
            clickable = true,
            editable = false,
            scrollable = false,
            source = "ocr"
        )
        val compactLine = ocrNode.toCompactLine()
        assertTrue(compactLine.contains("[#4] OCR \"Confirm\""))
        assertTrue(compactLine.contains("ocr"))
    }

    @Test
    fun limitProof_tier0AndTier1_coverAtLeast90PercentWithZeroCloudCalls() {
        val commands = listOf(
            // Single-rule Tier 0 candidates
            "open youtube",
            "call mom",
            "turn on flashlight",
            "go back",
            "volume up",
            // Tier 1 multi-step & Tanglish template commands
            "Instagram-la cricket search pannu",
            "YouTube-la Leo trailer play pannu",
            "WhatsApp-la Amma-ku hi anuppu",
            "open settings and tap Battery",
            "open first result",
            "then open that",
            "scroll down"
        )
        val locallyHandled = commands.count { raw ->
            val norm = TanglishNormalizer.normalize(raw)
            val isTier0Candidate = !norm.isCompound && norm.isSingleSimpleRuleCandidate
            val tier1 = TemplateCommandPlanner.tryPlanPure(raw, norm, "com.instagram.android")
            isTier0Candidate || tier1 != null
        }
        assertTrue("Expected >= 11/12 (90%+) local handling, got $locallyHandled", locallyHandled >= 11)
    }

    @Test
    fun templatePlanner_planCache_expiresAfter10Minutes() {
        val planner = TemplateCommandPlanner()
        val samplePlan = JarvisLlmPlan(
            actions = listOf(JarvisPlannedAction(JarvisActionType.OPEN_APP, target = "YouTube")),
            spokenReply = "Opening YouTube.",
            done = true,
            rawJson = "{}"
        )
        val t0 = 1_700_000_000_000L
        planner.cachePlan("open youtube and search music", "com.android.launcher", samplePlan, nowMs = t0)
        assertNotNull(planner.getCachedPlan("open youtube and search music", "com.android.launcher", nowMs = t0 + 60_000L))
        assertNull(
            planner.getCachedPlan(
                "open youtube and search music",
                "com.android.launcher",
                nowMs = t0 + TemplateCommandPlanner.PLAN_CACHE_TTL_MS + 1L
            )
        )
    }

    @Test
    fun quotaEngine_enforces80PercentCutoffAndRoundRobinAnd24hZeroQuotaLock() {
        val engine = LimitProofQuotaEngine(backingPrefs = null)
        assertEquals(4, LimitProofQuotaEngine.computeCutoff(5, 0.80f))
        assertEquals(80, LimitProofQuotaEngine.computeCutoff(100, 0.80f))

        val k1 = ApiKeyEntry(id = "k1", label = "Gemini #1", provider = AiProvider.GEMINI, apiKey = "AIza1", tier = KeyTier.FREE, priority = 1, selectedModel = "gemini-3.5-flash-lite")
        val k2 = ApiKeyEntry(id = "k2", label = "Groq #1", provider = AiProvider.GROQ, apiKey = "gsk_1", tier = KeyTier.FREE, priority = 1, selectedModel = "llama-3.1-8b-instant")
        val k3 = ApiKeyEntry(id = "k3", label = "Cerebras #1", provider = AiProvider.CEREBRAS, apiKey = "csk-1", tier = KeyTier.FREE, priority = 1, selectedModel = "llama3.1-8b")
        val pool = listOf(k1, k2, k3)

        val now = 1_700_000_000_000L
        val s1 = engine.selectRoundRobinPool(pool, allowPaidApis = false, dailyGlobalCallCap = 500, dailyPaidCallCap = 20, advanceCursor = true, nowMs = now)
        val s2 = engine.selectRoundRobinPool(pool, allowPaidApis = false, dailyGlobalCallCap = 500, dailyPaidCallCap = 20, advanceCursor = true, nowMs = now)
        assertFalse(s1.orderedKeys.first().id == s2.orderedKeys.first().id)

        // Record 4 calls on k1 (5 RPM -> 80% cutoff is 4) -> must skip BEFORE hitting 5 / 429
        repeat(4) { i ->
            engine.recordCloudAttempt(k1, "gemini-3.5-flash-lite", 100, 50, "OK", 200L, defaultMaxRpm = 5, defaultMaxRpd = 100, nowMs = now + i * 1000L)
        }
        val afterCutoff = engine.selectRoundRobinPool(pool, allowPaidApis = false, dailyGlobalCallCap = 500, dailyPaidCallCap = 20, defaultMaxRpm = 5, defaultMaxRpd = 100, nowMs = now + 5000L)
        assertFalse(afterCutoff.orderedKeys.any { it.id == "k1" })
        assertTrue(afterCutoff.orderedKeys.any { it.id == "k2" })

        // "limit: 0" 24h lock
        engine.recordZeroFreeQuotaLockout("k2", "llama-3.1-8b-instant", AiProvider.GROQ, nowMs = now)
        assertTrue(engine.isModelLockedNoFreeQuota("k2", "llama-3.1-8b-instant", nowMs = now + 60_000L))
        assertFalse(engine.isModelLockedNoFreeQuota("k2", "llama-3.1-8b-instant", nowMs = now + LimitProofQuotaEngine.TWENTY_FOUR_HOURS_MS + 1L))

        // Reset counters clears everything + ledger
        engine.resetAllCounters()
        assertTrue(engine.ledger.value.isEmpty())
        assertFalse(engine.isModelLockedNoFreeQuota("k2", "llama-3.1-8b-instant", nowMs = now + 60_000L))
    }

    @Test
    fun quotaEngine_pacificMidnightIstAndScoreReportAndFreeModelFilter() {
        val resetInfo = LimitProofQuotaEngine.computeDailyResetInfo(AiProvider.GEMINI)
        assertTrue(resetInfo.istClockText.contains("IST"))
        assertTrue(resetInfo.istClockText.contains("Midnight PT"))

        val twoKeys = listOf(
            ApiKeyEntry(id = "k1", label = "G1", provider = AiProvider.GEMINI, apiKey = "AIza1", tier = KeyTier.FREE),
            ApiKeyEntry(id = "k2", label = "G2", provider = AiProvider.GROQ, apiKey = "gsk_2", tier = KeyTier.FREE)
        )
        val lowScore = LimitProofQuotaEngine.calculateLimitProofScore(twoKeys, localModelInstalled = false)
        assertTrue(lowScore.showLowKeysWarning)
        assertEquals("Add more free keys for a limit-proof setup.", lowScore.warningMessage)
        assertTrue(lowScore.score in 1..99)

        val fourKeys = twoKeys + listOf(
            ApiKeyEntry(id = "k3", label = "C3", provider = AiProvider.CEREBRAS, apiKey = "csk-3", tier = KeyTier.FREE),
            ApiKeyEntry(id = "k4", label = "O4", provider = AiProvider.OPENROUTER, apiKey = "sk-or-4", tier = KeyTier.FREE)
        )
        val maxScore = LimitProofQuotaEngine.calculateLimitProofScore(fourKeys, localModelInstalled = true)
        assertFalse(maxScore.showLowKeysWarning)
        assertEquals(99, maxScore.score) // 44 + 30 + 25 = 99 (45 + 30 + 25 max)

        val planner = JarvisLlmPlanner()
        assertTrue(planner.isAllowedFreeTextModel(AiProvider.GEMINI, "gemini-3.5-flash-lite"))
        assertTrue(planner.isAllowedFreeTextModel(AiProvider.GEMINI, "gemini-3.5-flash"))
        assertFalse(planner.isAllowedFreeTextModel(AiProvider.GEMINI, "gemini-3.5-pro"))
        assertFalse(planner.isAllowedFreeTextModel(AiProvider.GEMINI, "imagen-3.0-generate"))
        assertFalse(planner.isAllowedFreeTextModel(AiProvider.GEMINI, "gemini-2.5-flash-preview-tts"))
        assertTrue(planner.isZeroFreeQuotaError("Quota exceeded for metric free_tier, limit: 0"))
    }
}
