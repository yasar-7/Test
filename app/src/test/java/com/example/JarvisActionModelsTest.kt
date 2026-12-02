package com.example

import android.graphics.Rect
import com.example.ai.CompactUiNode
import com.example.ai.JarvisActionType
import com.example.ai.JarvisLlmPlanner
import com.example.ai.ScreenSnapshot
import com.example.data.prefs.AiProvider
import com.example.data.repo.AppPackageRepository
import com.example.voice.WakePhraseMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun llmPlanner_autoDetectsProvidersAndSortsFastestModels() {
        val planner = JarvisLlmPlanner()
        assertEquals(AiProvider.GEMINI, planner.resolveProvider(AiProvider.AUTO, "AIzaSyTestKey123", ""))
        assertEquals(AiProvider.GROQ, planner.resolveProvider(AiProvider.AUTO, "gsk_TestKey123", ""))
        assertEquals(AiProvider.OPENROUTER, planner.resolveProvider(AiProvider.AUTO, "sk-or-v1-TestKey", ""))
        assertEquals(AiProvider.ANTHROPIC, planner.resolveProvider(AiProvider.AUTO, "sk-ant-api03-TestKey", ""))
        assertEquals(AiProvider.OPENAI, planner.resolveProvider(AiProvider.AUTO, "sk-proj-TestKey", ""))
        assertEquals(AiProvider.CUSTOM, planner.resolveProvider(AiProvider.AUTO, "custom-key", "https://my.local.llm/v1"))

        val sortedGemini = planner.sortModelsBestFastFirst(
            AiProvider.GEMINI,
            listOf("gemini-3.5-pro", "gemini-3.5-flash", "gemini-3.5-flash-lite")
        )
        assertEquals("gemini-3.5-flash-lite", sortedGemini.first())
    }

    @Test
    fun llmPlanner_filtersAndPrioritizesGemini35FlashLiteFirst() {
        val planner = JarvisLlmPlanner()
        val sorted = planner.sortModelsBestFastFirst(
            AiProvider.GEMINI,
            listOf("gemini-3.5-pro", "gemini-3.5-flash", "gemini-3.5-flash-lite")
        )
        assertEquals("gemini-3.5-flash-lite", sorted.first())
        assertTrue(sorted.none { it.contains("gemini-2.") })
    }

    @Test
    fun appPackageRepository_autoDetectsBankingAndUpiApps() {
        assertTrue(AppPackageRepository.isSensitiveFinanceOrBankingApp("com.phonepe.app", "PhonePe"))
        assertTrue(AppPackageRepository.isSensitiveFinanceOrBankingApp("com.sbi.lotusintouch", "YONO SBI"))
        assertTrue(AppPackageRepository.isSensitiveFinanceOrBankingApp("com.google.android.apps.nbu.paisa.user", "GPay"))
        assertFalse(AppPackageRepository.isSensitiveFinanceOrBankingApp("com.google.android.youtube", "YouTube"))
    }

    @Test
    fun screenSnapshot_formatsCompactPrompt() {
        val empty = ScreenSnapshot(packageName = "com.test", elements = emptyList())
        assertTrue(empty.isTreeEmpty)

        val populated = ScreenSnapshot(
            packageName = "com.android.settings",
            elements = listOf(
                CompactUiNode(
                    id = 1,
                    classShort = "Button",
                    label = "Wi-Fi",
                    bounds = Rect(10, 20, 300, 120),
                    clickable = true,
                    editable = false,
                    scrollable = false
                )
            )
        )
        assertFalse(populated.isTreeEmpty)
        val prompt = populated.toCompactPrompt()
        assertTrue(prompt.contains("[#1] Button \"Wi-Fi\""))
        assertTrue(prompt.contains("com.android.settings"))
    }
}
