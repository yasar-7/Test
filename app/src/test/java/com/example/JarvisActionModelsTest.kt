package com.example

import android.graphics.Rect
import com.example.ai.CompactUiNode
import com.example.ai.JarvisActionType
import com.example.ai.ScreenSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisActionModelsTest {
    @Test
    fun actionTypeWireMapping_resolvesAllSupportedActions() {
        assertEquals(JarvisActionType.CLICK, JarvisActionType.fromWire("click"))
        assertEquals(JarvisActionType.TYPE, JarvisActionType.fromWire("TYPE"))
        assertEquals(JarvisActionType.SCROLL, JarvisActionType.fromWire("scroll"))
        assertEquals(JarvisActionType.BACK, JarvisActionType.fromWire("back"))
        assertEquals(JarvisActionType.HOME, JarvisActionType.fromWire("home"))
        assertEquals(JarvisActionType.OPEN_APP, JarvisActionType.fromWire("open_app"))
        assertEquals(JarvisActionType.WAIT, JarvisActionType.fromWire("wait"))
        assertEquals(JarvisActionType.CALL, JarvisActionType.fromWire("call"))
        assertEquals(JarvisActionType.SEND_SMS, JarvisActionType.fromWire("send_sms"))
        assertEquals(JarvisActionType.SEARCH_WEB, JarvisActionType.fromWire("search_web"))
        assertEquals(JarvisActionType.FLASHLIGHT, JarvisActionType.fromWire("flashlight"))
        assertEquals(JarvisActionType.VOLUME, JarvisActionType.fromWire("volume"))
        assertEquals(JarvisActionType.MEDIA, JarvisActionType.fromWire("media"))
        assertEquals(JarvisActionType.SET_ALARM, JarvisActionType.fromWire("set_alarm"))
        assertEquals(JarvisActionType.SET_TIMER, JarvisActionType.fromWire("set_timer"))
        assertEquals(JarvisActionType.OPEN_SETTINGS, JarvisActionType.fromWire("open_settings"))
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
