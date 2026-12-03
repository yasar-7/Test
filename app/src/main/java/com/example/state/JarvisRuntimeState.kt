package com.example.state

import com.example.ai.ActionExecutionResult
import com.example.ai.LiveAnalysisTelemetry
import com.example.ai.PendingDisambiguationState
import com.example.ai.ScreenSnapshot
import com.example.ai.TaskStepEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class EnginePhase(val label: String) {
    STANDBY("Standby"),
    IDLE_WAKEWORD("Listening for \"Hey Jarvis\""),
    WAKE_DETECTED("Wake detected"),
    SPEAKING_ACK("Speaking \"I hear you boss\""),
    LISTENING("Listening for command..."),
    NORMALIZING("Understanding Tanglish / Tamil..."),
    PLANNING("Planning steps..."),
    EXECUTING("Executing actions..."),
    ASKING_CHOICE("Asking choice..."),
    LISTENING_CHOICE("Listening for your choice..."),
    SPEAKING_RESULT("Speaking result..."),
    CONTINUOUS_LISTEN("Next boss? Listening..."),
    ERROR("Attention needed")
}

data class JarvisLiveState(
    val phase: EnginePhase = EnginePhase.STANDBY,
    val serviceRunning: Boolean = false,
    val accessibilityConnected: Boolean = false,
    val isTaskRunning: Boolean = false,
    val isPaused: Boolean = false,
    val networkOnline: Boolean = true,
    val micAudioLevel: Float = 0f,
    val lastCommand: String = "",
    val normalizedCommandPreview: String = "",
    val detectedLanguage: String = "en",
    val lastSpokenReply: String = "",
    val lastRawJson: String = "",
    val lastSentPromptJson: String = "",
    val lastFilteredNodeTree: String = "",
    val lastEngineUsed: String = "",
    val lastKeyUsed: String = "",
    val lastModelUsed: String = "",
    val lastExecutions: List<ActionExecutionResult> = emptyList(),
    val taskSteps: List<TaskStepEntry> = emptyList(),
    val latestSnapshot: ScreenSnapshot? = null,
    val liveAnalysis: LiveAnalysisTelemetry? = null,
    val pendingDisambiguation: PendingDisambiguationState? = null,
    val usedScreenshotFallback: Boolean = false,
    val screenAnalysisLayer: String = "",
    val missingTtsLocale: String? = null,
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
                phase = if (running && it.phase == EnginePhase.STANDBY) EnginePhase.IDLE_WAKEWORD else if (!running) EnginePhase.STANDBY else it.phase,
                statusDetail = if (running) "Listening for \"Hey Jarvis\"" else "Wake engine paused",
                micAudioLevel = if (!running) 0f else it.micAudioLevel
            )
        }
    }

    fun setAccessibilityConnected(connected: Boolean) {
        _state.update { it.copy(accessibilityConnected = connected) }
    }

    fun setNetworkOnline(online: Boolean) {
        _state.update { it.copy(networkOnline = online) }
    }

    fun setMissingTtsLocale(localeLabel: String?) {
        _state.update { it.copy(missingTtsLocale = localeLabel) }
    }

    fun updateSnapshot(snapshot: ScreenSnapshot) {
        _state.update {
            it.copy(
                latestSnapshot = snapshot,
                lastFilteredNodeTree = snapshot.toCompactPrompt()
            )
        }
    }

    fun updateLiveAnalysis(telemetry: LiveAnalysisTelemetry) {
        _state.update {
            it.copy(liveAnalysis = telemetry)
        }
    }
}
