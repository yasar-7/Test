package com.example.state

import com.example.ai.ActionExecutionResult
import com.example.ai.ScreenSnapshot
import com.example.ai.TaskStepEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class EnginePhase(val label: String) {
    STANDBY("Standby"),
    WAKE_LISTENING("Listening for \"Hey Jarvis\""),
    GREETING("Speaking \"I hear you, boss\""),
    LISTENING_COMMAND("Listening for command..."),
    THINKING("Thinking..."),
    EXECUTING("Executing actions..."),
    CONFIRMING("Waiting for voice confirmation..."),
    ERROR("Attention needed")
}

data class JarvisLiveState(
    val phase: EnginePhase = EnginePhase.STANDBY,
    val serviceRunning: Boolean = false,
    val accessibilityConnected: Boolean = false,
    val isTaskRunning: Boolean = false,
    val micAudioLevel: Float = 0f,
    val lastCommand: String = "",
    val lastSpokenReply: String = "",
    val lastRawJson: String = "",
    val lastSentPromptJson: String = "",
    val lastFilteredNodeTree: String = "",
    val lastEngineUsed: String = "",
    val lastExecutions: List<ActionExecutionResult> = emptyList(),
    val taskSteps: List<TaskStepEntry> = emptyList(),
    val latestSnapshot: ScreenSnapshot? = null,
    val usedScreenshotFallback: Boolean = false,
    val screenAnalysisLayer: String = "",
    val lastError: String? = null,
    val statusDetail: String = "Wake engine paused"
)

class JarvisStateBus {
    private val _state = MutableStateFlow(JarvisLiveState())
    val state: StateFlow<JarvisLiveState> = _state.asStateFlow()

    fun update(transform: (JarvisLiveState) -> JarvisLiveState) {
        _state.update(transform)
    }

    fun setPhase(phase: EnginePhase, detail: String) {
        _state.update {
            it.copy(
                phase = phase,
                statusDetail = detail,
                lastError = if (phase == EnginePhase.ERROR) detail else it.lastError
            )
        }
    }

    fun setAudioLevel(level: Float) {
        _state.update { it.copy(micAudioLevel = level.coerceIn(0f, 1f)) }
    }

    fun setServiceRunning(running: Boolean) {
        _state.update {
            it.copy(
                serviceRunning = running,
                phase = if (running && it.phase == EnginePhase.STANDBY) EnginePhase.WAKE_LISTENING else if (!running) EnginePhase.STANDBY else it.phase,
                statusDetail = if (running) "Listening for \"Hey Jarvis\"" else "Wake engine paused",
                micAudioLevel = if (!running) 0f else it.micAudioLevel
            )
        }
    }

    fun setAccessibilityConnected(connected: Boolean) {
        _state.update { it.copy(accessibilityConnected = connected) }
    }

    fun updateSnapshot(snapshot: ScreenSnapshot) {
        _state.update {
            it.copy(
                latestSnapshot = snapshot,
                lastFilteredNodeTree = snapshot.toCompactPrompt()
            )
        }
    }
}
