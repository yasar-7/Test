package com.example.ai

import android.graphics.Rect
import org.json.JSONArray
import org.json.JSONObject

enum class JarvisActionType(val wireName: String) {
    OPEN_APP("open_app"),
    SEARCH("search"),
    TAP_TEXT("tap_text"),
    CLICK("click"),
    LONG_CLICK("long_click"),
    TYPE("type"),
    SCROLL("scroll"),
    SELECT_RESULT("select_result"),
    CONFIRM("confirm"),
    BACK("back"),
    HOME("home"),
    RECENT_APPS("recent_apps"),
    OPEN_NOTIFICATIONS("open_notifications"),
    OPEN_QUICK_SETTINGS("open_quick_settings"),
    TAKE_SCREENSHOT("take_screenshot"),
    LOCK_SCREEN("lock_screen"),
    READ_SCREEN("read_screen"),
    WAIT("wait"),
    WAIT_FOR("wait_for"),
    SPEAK("speak"),
    CALL("call"),
    SEND_SMS("send_sms"),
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
            val cleaned = value.trim()
            return when (cleaned.lowercase()) {
                "tap" -> TAP_TEXT
                "launch_app" -> OPEN_APP
                "sleep" -> WAIT
                else -> entries.firstOrNull { it.wireName.equals(cleaned, ignoreCase = true) } ?: WAIT
            }
        }

        fun isKnownWire(value: String): Boolean {
            val cleaned = value.trim().lowercase()
            return cleaned == "tap" || cleaned == "launch_app" || cleaned == "sleep" ||
                entries.any { it.wireName.equals(cleaned, ignoreCase = true) }
        }
    }
}

data class JarvisPlannedAction(
    val action: JarvisActionType,
    val target: String = "",
    val text: String = "",
    val expectedResult: String = "",
    val fallback: String = ""
)

data class JarvisLlmPlan(
    val actions: List<JarvisPlannedAction>,
    val spokenReply: String,
    val done: Boolean,
    val rawJson: String,
    val sourceEngine: String = "Cloud LLM",
    val clarifyingQuestion: String = ""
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
    val layer: String = "",
    val durationMs: Long = 0L,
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
    val viewId: String? = null,
    val source: String = "a11y"
) {
    fun toCompactLine(): String {
        val flags = buildList {
            if (clickable) add("click")
            if (editable) add("edit")
            if (scrollable) add("scroll")
            if (checked != null) add(if (checked) "checked" else "unchecked")
            if (source == "ocr") add("ocr")
        }.joinToString(",")
        val safeLabel = label.replace("\n", " ").take(64)
        return "[#$id] $classShort \"$safeLabel\" (${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}) [$flags]"
    }
}

data class ScreenCandidate(
    val rank: Int,
    val label: String,
    val x: Int,
    val y: Int,
    val bounds: Rect,
    val confidence: Float,
    val source: String,
    val viewId: String? = null,
    val nodeId: Int? = null
)

data class TargetMatchResult(
    val action: String,
    val x: Int,
    val y: Int,
    val confidence: Float,
    val matchedNode: CompactUiNode? = null,
    val candidates: List<ScreenCandidate> = emptyList(),
    val layerUsed: String = "a11y_tree"
)

data class AnalyserBoxPreview(
    val rank: Int?,
    val label: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val source: String,
    val isChosen: Boolean,
    val clickable: Boolean,
    val editable: Boolean
)

data class LiveAnalysisTelemetry(
    val timestampMs: Long = System.currentTimeMillis(),
    val packageName: String = "",
    val queryTarget: String = "",
    val layerUsed: String = "none",
    val chosenTargetLabel: String = "",
    val chosenX: Int = 0,
    val chosenY: Int = 0,
    val confidence: Float = 0f,
    val screenWidth: Int = 1080,
    val screenHeight: Int = 2400,
    val treeHash: String = "",
    val cacheHit: Boolean = false,
    val keyUsedLabel: String = "On-device",
    val modelUsed: String = "Heuristic Matcher",
    val analysisDurationMs: Long = 0L,
    val analysisJson: String = "",
    val boxes: List<AnalyserBoxPreview> = emptyList()
)

enum class DisambiguationKind {
    CONTACT,
    APP,
    SCREEN_ELEMENT,
    CLARIFY
}

data class DisambiguationOption(
    val index: Int,
    val label: String,
    val detail: String = "",
    val x: Int = 0,
    val y: Int = 0,
    val payload: String = ""
)

data class PendingDisambiguationState(
    val kind: DisambiguationKind,
    val queryText: String,
    val prompt: String,
    val options: List<DisambiguationOption>
)

data class ScreenSnapshot(
    val packageName: String,
    val elements: List<CompactUiNode>,
    val capturedAtMillis: Long = System.currentTimeMillis(),
    val blockedByAppAccess: Boolean = false,
    val ocrFallbackUsed: Boolean = false,
    val treeHash: String = "",
    val screenWidth: Int = 1080,
    val screenHeight: Int = 2400,
    val captureDurationMs: Long = 0L
) {
    val isTreeEmpty: Boolean get() = elements.isEmpty()

    fun toCompactPrompt(clickableOnly: Boolean = true): String {
        if (blockedByAppAccess) {
            return "Active package: $packageName\nScreen data: BLOCKED BY APP ACCESS MANAGER (do not read or interact with this app)"
        }
        val filtered = if (clickableOnly) {
            val interactive = elements.filter { it.clickable || it.editable }
            interactive.ifEmpty { elements.take(20) }
        } else {
            elements
        }
        if (filtered.isEmpty()) {
            return "Active package: $packageName\nElements: NONE (accessibility & OCR both empty)"
        }
        val compactElements = JSONArray().apply {
            filtered.take(36).forEach { node ->
                put(
                    JSONObject().apply {
                        put("id", "#${node.id}")
                        put("type", node.classShort)
                        put("text", node.label.replace("\n", " ").take(64))
                        put("bounds", JSONArray(listOf(node.bounds.left, node.bounds.top, node.bounds.right, node.bounds.bottom)))
                        if (!node.viewId.isNullOrBlank()) put("viewId", node.viewId)
                        if (node.clickable) put("click", true)
                        if (node.editable) put("edit", true)
                        if (node.scrollable) put("scroll", true)
                        if (node.checked != null) put("checked", node.checked)
                        if (node.source != "a11y") put("src", node.source)
                    }
                )
            }
        }
        return JSONObject().apply {
            put("pkg", packageName)
            put("layer", if (ocrFallbackUsed) "a11y+mlkit_ocr" else "a11y_tree")
            put("count", filtered.size)
            put("elements", compactElements)
        }.toString()
    }
}
