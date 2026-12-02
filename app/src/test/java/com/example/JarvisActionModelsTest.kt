package com.example

import android.graphics.Rect
import com.example.ai.CompactUiNode
import com.example.ai.JarvisActionType
import com.example.ai.JarvisLlmPlanner
import com.example.ai.ScreenSnapshot
import com.example.data.prefs.AiProvider
import com.example.data.prefs.ApiKeyVault
import com.example.data.prefs.KeyTier
import com.example.data.repo.AppPackageRepository
import com.example.voice.WakePhraseMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisActionModelsTest {
    @Test
    fun actionTypeWireMapping_resolvesAllSupportedActions() {
        assertEquals(JarvisActionType.CLICK, JarvisActionType.fromWire("click"))
        assertEquals(JarvisActionType.LONG_CLICK, JarvisActionType.fromWire("long_click"))
        assertEquals(JarvisActionType.TYPE, JarvisActionType.fromWire("TYPE"))
        assertEquals(JarvisActionType.SCROLL, JarvisActionType.fromWire("scroll"))
        assertEquals(JarvisActionType.BACK, JarvisActionType.fromWire("back"))
        assertEquals(JarvisActionType.HOME, JarvisActionType.fromWire("home"))
        assertEquals(JarvisActionType.RECENT_APPS, JarvisActionType.fromWire("recent_apps"))
        assertEquals(JarvisActionType.OPEN_NOTIFICATIONS, JarvisActionType.fromWire("open_notifications"))
        assertEquals(JarvisActionType.OPEN_QUICK_SETTINGS, JarvisActionType.fromWire("open_quick_settings"))
        assertEquals(JarvisActionType.TAKE_SCREENSHOT, JarvisActionType.fromWire("take_screenshot"))
        assertEquals(JarvisActionType.LOCK_SCREEN, JarvisActionType.fromWire("lock_screen"))
        assertEquals(JarvisActionType.READ_SCREEN, JarvisActionType.fromWire("read_screen"))
        assertEquals(JarvisActionType.OPEN_APP, JarvisActionType.fromWire("open_app"))
        assertEquals(JarvisActionType.WAIT, JarvisActionType.fromWire("wait"))
        assertEquals(JarvisActionType.CALL, JarvisActionType.fromWire("call"))
        assertEquals(JarvisActionType.SEND_SMS, JarvisActionType.fromWire("send_sms"))
        assertEquals(JarvisActionType.SEND_WHATSAPP, JarvisActionType.fromWire("send_whatsapp"))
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

        // Unknown prefix (e.g. Mistral or unknown vendor) must return null, NEVER OpenAI
        assertNull(ApiKeyVault.matchPrefixPreset("mistral-unknown-key-999"))
        val planner = JarvisLlmPlanner()
        assertEquals(AiProvider.AUTO, planner.resolveProvider(AiProvider.AUTO, "unknown-vendor-key-123", ""))

        // Cross-provider conflict guard prevents sending key to a wrong preset provider
        assertEquals(AiProvider.OPENROUTER, ApiKeyVault.detectConflictingPrefixProvider("sk-or-v1-abc", AiProvider.OPENAI))
        assertEquals(AiProvider.GEMINI, ApiKeyVault.detectConflictingPrefixProvider("AIzaSyTest", AiProvider.GROQ))
        assertNull(ApiKeyVault.detectConflictingPrefixProvider("gsk_test123", AiProvider.GROQ))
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
}
