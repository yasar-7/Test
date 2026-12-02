package com.example.ai

import android.graphics.Rect

enum class JarvisActionType(val wireName: String) {
    CLICK("click"),
    TYPE("type"),
    SCROLL("scroll"),
    BACK("back"),
    HOME("home"),
    OPEN_APP("open_app"),
    WAIT("wait"),
    CALL("call"),
    SEND_SMS("send_sms"),
    SEARCH_WEB("search_web"),
    FLASHLIGHT("flashlight"),
    VOLUME("volume"),
    MEDIA("media"),
    SET_ALARM("set_alarm"),
    SET_TIMER("set_timer"),
    OPEN_SETTINGS("open_settings");

    companion object {
        fun fromWire(value: String): JarvisActionType {
            return entries.firstOrNull { it.wireName.equals(value.trim(), ignoreCase = true) }
                ?: WAIT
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
    val capturedAtMillis: Long = System.currentTimeMillis()
) {
    val isTreeEmpty: Boolean get() = elements.isEmpty()

    fun toCompactPrompt(): String {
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
