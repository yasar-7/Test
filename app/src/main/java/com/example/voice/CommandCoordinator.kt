package com.example.voice

import android.graphics.Bitmap
import com.example.accessibility.JarvisAccessibilityService
import com.example.ai.ActionExecutionResult
import com.example.ai.JarvisLlmPlan
import com.example.ai.JarvisLlmPlanner
import com.example.ai.OfflineCommandEngine
import com.example.ai.ScreenSnapshot
import com.example.data.local.CommandLogEntity
import com.example.data.prefs.JarvisPreferencesRepository
import com.example.data.prefs.JarvisSettings
import com.example.data.repo.AppPackageRepository
import com.example.data.repo.CommandHistoryRepository
import com.example.device.DeviceActionExecutor
import com.example.state.EnginePhase
import com.example.state.JarvisStateBus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class CommandCoordinator(
    private val stateBus: JarvisStateBus,
    private val ttsManager: JarvisTtsManager,
    private val speechListener: SpeechCommandListener,
    private val offlineEngine: OfflineCommandEngine,
    private val llmPlanner: JarvisLlmPlanner,
    private val deviceExecutor: DeviceActionExecutor,
    private val appRepo: AppPackageRepository,
    private val historyRepo: CommandHistoryRepository,
    private val prefsRepo: JarvisPreferencesRepository
) {
    private val pipelineMutex = Mutex()
    private var wakeEngineRef: WakeWordEngine? = null

    fun attachWakeEngine(engine: WakeWordEngine?) {
        wakeEngineRef = engine
    }

    suspend fun handleWakeAndListen(trailingCommand: String = "") {
        pipelineMutex.withLock {
            val settings = prefsRepo.settings.first()
            wakeEngineRef?.setPausedForCommand(true)
            try {
                stateBus.setPhase(EnginePhase.GREETING, "I hear you, boss")
                WakeChimePlayer.playChime()
                if (settings.speakResponses) {
                    ttsManager.speakAndAwait("I hear you, boss", speechRate = settings.ttsRate)
                }

                // If user already spoke the command after "Hey Jarvis", run it right away!
                if (trailingCommand.isNotBlank()) {
                    executeCommandInternal(trailingCommand, settings)
                    return
                }

                stateBus.setPhase(EnginePhase.LISTENING_COMMAND, "Listening for command...")
                val speechResult = speechListener.listenOnce(
                    preferOffline = settings.preferOfflineSpeech,
                    timeoutMs = 9500L,
                    onRmsLevel = { stateBus.setAudioLevel(it) }
                )

                val transcript = speechResult.getOrNull()
                if (transcript.isNullOrBlank()) {
                    val err = speechResult.exceptionOrNull()?.message ?: "Didn't hear a command."
                    stateBus.setPhase(EnginePhase.ERROR, err)
                    if (settings.speakResponses) {
                        ttsManager.speakAndAwait("I didn't catch that, boss.", settings.ttsRate)
                    }
                    delay(1200L)
                    restoreIdlePhase(settings)
                    return
                }

                executeCommandInternal(transcript, settings)
            } finally {
                wakeEngineRef?.setPausedForCommand(false)
            }
        }
    }

    suspend fun handleManualVoiceCommand() {
        pipelineMutex.withLock {
            val settings = prefsRepo.settings.first()
            wakeEngineRef?.setPausedForCommand(true)
            try {
                stateBus.setPhase(EnginePhase.GREETING, "I hear you, boss")
                WakeChimePlayer.playChime()
                if (settings.speakResponses) {
                    ttsManager.speakAndAwait("I hear you, boss", speechRate = settings.ttsRate)
                }

                stateBus.setPhase(EnginePhase.LISTENING_COMMAND, "Listening for command...")
                val speechResult = speechListener.listenOnce(
                    preferOffline = settings.preferOfflineSpeech,
                    timeoutMs = 9500L,
                    onRmsLevel = { stateBus.setAudioLevel(it) }
                )

                val transcript = speechResult.getOrNull()
                if (transcript.isNullOrBlank()) {
                    val err = speechResult.exceptionOrNull()?.message ?: "No speech detected."
                    stateBus.setPhase(EnginePhase.ERROR, err)
                    delay(1500L)
                    restoreIdlePhase(settings)
                    return
                }

                executeCommandInternal(transcript, settings)
            } finally {
                wakeEngineRef?.setPausedForCommand(false)
            }
        }
    }

    suspend fun handleTextCommand(commandText: String) {
        val cleaned = commandText.trim()
        if (cleaned.isEmpty()) return
        pipelineMutex.withLock {
            val settings = prefsRepo.settings.first()
            executeCommandInternal(cleaned, settings)
        }
    }

    private suspend fun executeCommandInternal(command: String, settings: JarvisSettings) {
        val startTime = System.currentTimeMillis()
        appRepo.ensureIndexed()

        stateBus.update {
            it.copy(
                lastCommand = command,
                lastExecutions = emptyList(),
                lastError = null
            )
        }

        val allResults = mutableListOf<ActionExecutionResult>()
        val rawPlans = mutableListOf<String>()
        var finalReply = ""
        var usedScreenshot = false
        var activePkg = "none"
        var failureMessage: String? = null
        var engineUsed = ""

        val maxSteps = settings.maxStepsPerCommand.coerceIn(1, 8)
        for (step in 0 until maxSteps) {
            stateBus.setPhase(
                EnginePhase.THINKING,
                if (step == 0) "Understanding command..." else "Planning step ${step + 1}..."
            )

            val accessibility = JarvisAccessibilityService.instance
            val snapshot = accessibility?.captureCompactScreen()
                ?: ScreenSnapshot(packageName = "accessibility_disabled", elements = emptyList())
            activePkg = snapshot.packageName

            val offlinePlan: JarvisLlmPlan? = if (step == 0 && (settings.offlineFirstMode || settings.offlineOnlyMode)) {
                offlineEngine.tryParseOffline(command, snapshot)
            } else {
                null
            }

            val plan: JarvisLlmPlan = if (offlinePlan != null) {
                offlinePlan
            } else if (settings.offlineOnlyMode) {
                failureMessage = "Offline mode couldn't match \"$command\". Try \"Open YouTube\", \"Call Mom\", \"Flashlight on\", \"Volume up\", or switch off 100% Offline Mode."
                break
            } else {
                var fallbackBitmap: Bitmap? = null
                if (accessibility != null && snapshot.isTreeEmpty) {
                    fallbackBitmap = accessibility.captureFallbackScreenshotIfEmpty()
                    if (fallbackBitmap != null) {
                        usedScreenshot = true
                    }
                }

                val planResult = try {
                    llmPlanner.planNextStep(
                        command = command,
                        screenPrompt = snapshot.toCompactPrompt(),
                        installedAppsHint = appRepo.getTopAppHints(limit = 50),
                        stepIndex = step,
                        previousActionsSummary = allResults.joinToString("; ") {
                            "${it.action.action.wireName}(${it.action.target}) -> ${it.detail}"
                        },
                        provider = settings.aiProvider,
                        customApiKey = settings.customGeminiApiKey,
                        customModelId = settings.customModelId,
                        customBaseUrl = settings.customBaseUrl,
                        fallbackScreenshot = fallbackBitmap
                    )
                } finally {
                    fallbackBitmap?.recycle()
                }

                planResult.getOrElse { error ->
                    failureMessage = error.localizedMessage ?: "Planning failed."
                    null
                } ?: break
            }

            engineUsed = plan.sourceEngine
            rawPlans.add(plan.rawJson)
            finalReply = plan.spokenReply

            if (plan.actions.isNotEmpty()) {
                stateBus.setPhase(
                    EnginePhase.EXECUTING,
                    "Running ${plan.actions.size} action(s)..."
                )
                for (plannedAction in plan.actions) {
                    val result = when {
                        deviceExecutor.canHandleDirectly(plannedAction.action) ->
                            deviceExecutor.execute(plannedAction)

                        accessibility != null ->
                            accessibility.executeAction(plannedAction, snapshot, appRepo)

                        else -> ActionExecutionResult(
                            plannedAction,
                            false,
                            "Enable Jarvis Accessibility Service to execute ${plannedAction.action.wireName}"
                        )
                    }
                    allResults.add(result)
                    stateBus.update { it.copy(lastExecutions = allResults.toList()) }
                    delay(260L)
                }
            }

            if (plan.done || plan.actions.isEmpty()) {
                break
            }
            delay(500L)
        }

        val durationMs = System.currentTimeMillis() - startTime
        val succeeded = failureMessage == null && allResults.all { it.success }

        if (failureMessage != null) {
            stateBus.update {
                it.copy(
                    phase = EnginePhase.ERROR,
                    statusDetail = failureMessage,
                    lastError = failureMessage,
                    lastEngineUsed = engineUsed,
                    usedScreenshotFallback = usedScreenshot
                )
            }
            if (settings.speakResponses) {
                ttsManager.speakAndAwait(failureMessage, settings.ttsRate)
            }
        } else {
            val statusMsg = allResults.firstOrNull { !it.success }?.detail
                ?: allResults.lastOrNull()?.takeIf {
                    it.action.action.wireName in setOf("device_status", "recall_notes", "read_screen")
                }?.detail
                ?: finalReply.ifBlank { "Done, boss." }

            stateBus.update {
                it.copy(
                    lastSpokenReply = statusMsg,
                    lastRawJson = rawPlans.lastOrNull().orEmpty(),
                    lastEngineUsed = engineUsed,
                    lastExecutions = allResults.toList(),
                    usedScreenshotFallback = usedScreenshot,
                    statusDetail = statusMsg
                )
            }
            if (settings.speakResponses) {
                ttsManager.speakAndAwait(statusMsg, settings.ttsRate)
            }
            restoreIdlePhase(settings)
        }

        historyRepo.record(
            CommandLogEntity(
                commandText = command,
                activePackage = activePkg,
                actionsJson = rawPlans.lastOrNull().orEmpty(),
                spokenReply = failureMessage ?: finalReply,
                succeeded = succeeded,
                durationMs = durationMs,
                usedScreenshot = usedScreenshot,
                errorMessage = failureMessage
            )
        )
    }

    private fun restoreIdlePhase(settings: JarvisSettings) {
        val running = stateBus.state.value.serviceRunning
        stateBus.setPhase(
            if (running) EnginePhase.WAKE_LISTENING else EnginePhase.STANDBY,
            if (running) "${settings.listeningMode.title} Mode • Listening for \"Hey Jarvis\"" else "Wake engine paused"
        )
    }
}
