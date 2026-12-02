package com.example.ai

import android.graphics.Rect

enum class JarvisActionType(val wireName: String) {
    CLICK("click"),
    LONG_CLICK("long_click"),
    TYPE("type"),
    SCROLL("scroll"),
    BACK("back"),
    HOME("home"),
    RECENT_APPS("recent_apps"),
    OPEN_NOTIFICATIONS("open_notifications"),
    OPEN_QUICK_SETTINGS("open_quick_settings"),
    TAKE_SCREENSHOT("take_screenshot"),
    LOCK_SCREEN("lock_screen"),
    READ_SCREEN("read_screen"),
    OPEN_APP("open_app"),
    WAIT("wait"),
    CALL("call"),
    SEND_SMS("send_sms"),
    SEND_WHATSAPP("send_whatsapp"),
    SEARCH_WEB("search_web"),
    NAVIGATE_MAPS("navigate_maps"),
    OPEN_CAMERA("open_camera"),
    FLASHLIGHT("flashlight"),
    VOLUME("volume"),
    BRIGHTNESS("brightness"),
    RINGER_MODE("ringer_mode"),
    MEDIA("media"),
    SET_ALARM("set_alarm"),
    SET_TIMER("set_timer"),
    OPEN_SETTINGS("open_settings"),
    REMEMBER_NOTE("remember_note"),
    RECALL_NOTES("recall_notes"),
    DEVICE_STATUS("device_status");

    companion object {
        fun fromWire(value: String): JarvisActionType {
            return entries.firstOrNull { it.wireName.equals(value.trim(), ignoreCase = true) }
                ?: WAIT
        }

        fun isKnownWire(value: String): Boolean {
            return entries.any { it.wireName.equals(value.trim(), ignoreCase = true) }
        }
    }
}

data class JarvisPlannedAction(
    val action: JarvisActionType,
    val target: String = "",
    val text: String = ""
)

data class JarvisLlmPlan(
    val actions: List<JarvisPlannedAction>,
    val spokenReply: String,
    val done: Boolean,
    val rawJson: String,
    val sourceEngine: String = "Gemini"
)

data class ActionExecutionResult(
    val action: JarvisPlannedAction,
    val success: Boolean,
    val detail: String
)

data class TaskStepEntry(
    val stepNumber: Int,
    val engine: String,
    val summary: String,
    val succeeded: Boolean,
    val timestamp: Long = System.currentTimeMillis()
)

data class CompactUiNode(
    val id: Int,
    val classShort: String,
    val label: String,
    val bounds: Rect,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checked: Boolean? = null,
    val viewId: String? = null
) {
    fun toCompactLine(): String {
        val flags = buildList {
            if (clickable) add("click")
            if (editable) add("edit")
            if (scrollable) add("scroll")
            if (checked != null) add(if (checked) "checked" else "unchecked")
        }.joinToString(",")
        val safeLabel = label.replace("\n", " ").take(64)
        return "[#$id] $classShort \"$safeLabel\" (${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}) [$flags]"
    }
}

data class ScreenSnapshot(
    val packageName: String,
    val elements: List<CompactUiNode>,
    val capturedAtMillis: Long = System.currentTimeMillis(),
    val blockedByAppAccess: Boolean = false
) {
    val isTreeEmpty: Boolean get() = elements.isEmpty()

    fun toCompactPrompt(): String {
        if (blockedByAppAccess) {
            return "Active package: $packageName\nScreen data: BLOCKED BY APP ACCESS MANAGER (do not interact or read sensitive app)"
        }
        if (elements.isEmpty()) {
            return "Active package: $packageName\nInteractive elements: NONE (node tree empty)"
        }
        return buildString {
            appendLine("Active package: $packageName")
            appendLine("Interactive elements (${elements.size}):")
            elements.forEach { node ->
                appendLine(node.toCompactLine())
            }
        }
    }
}
