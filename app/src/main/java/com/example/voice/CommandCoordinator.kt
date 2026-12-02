package com.example.voice

import android.graphics.Bitmap
import android.util.Log
import com.example.accessibility.JarvisAccessibilityService
import com.example.ai.ActionExecutionResult
import com.example.ai.JarvisActionType
import com.example.ai.JarvisLlmPlan
import com.example.ai.JarvisLlmPlanner
import com.example.ai.JarvisPlannedAction
import com.example.ai.LocalLlmEngine
import com.example.ai.OfflineCommandEngine
import com.example.ai.ScreenSnapshot
import com.example.ai.SmartScreenAnalyser
import com.example.ai.TaskStepEntry
import com.example.data.local.CommandLogEntity
import com.example.data.prefs.ApiKeyVault
import com.example.data.prefs.JarvisPreferencesRepository
import com.example.data.prefs.JarvisSettings
import com.example.data.prefs.KeyTier
import com.example.data.repo.AppPackageRepository
import com.example.data.repo.CommandHistoryRepository
import com.example.data.repo.ContactMatch
import com.example.data.repo.ContactRepository
import com.example.data.repo.ContactResolution
import com.example.device.DeviceActionExecutor
import com.example.state.EnginePhase
import com.example.state.JarvisStateBus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val TAG = "CommandCoordinator"

class CommandCoordinator(
    private val stateBus: JarvisStateBus,
    private val ttsManager: JarvisTtsManager,
    private val speechListener: SpeechCommandListener,
    private val offlineEngine: OfflineCommandEngine,
    private val localLlmEngine: LocalLlmEngine,
    private val llmPlanner: JarvisLlmPlanner,
    private val deviceExecutor: DeviceActionExecutor,
    private val appRepo: AppPackageRepository,
    private val contactRepo: ContactRepository,
    private val historyRepo: CommandHistoryRepository,
    private val prefsRepo: JarvisPreferencesRepository,
    private val apiKeyVault: ApiKeyVault
) {
    private val coordinatorScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val pipelineMutex = Mutex()
    private var wakeEngineRef: WakeWordEngine? = null
    private var activeTaskJob: Job? = null

    fun attachWakeEngine(engine: WakeWordEngine?) {
        wakeEngineRef = engine
    }

    fun stopCurrentTask() {
        val job = activeTaskJob
        if (job != null && job.isActive) {
            job.cancel()
        }
        activeTaskJob = null
        ttsManager.stopSpeaking()
        stateBus.update {
            it.copy(
                isTaskRunning = false,
                phase = if (it.serviceRunning) EnginePhase.WAKE_LISTENING else EnginePhase.STANDBY,
                statusDetail = "Stopped by user",
                micAudioLevel = 0f
            )
        }
    }

    private fun isStopVoiceCommand(text: String): Boolean {
        val l = text.lowercase().trim()
        return l in setOf("stop", "jarvis stop", "cancel", "abort", "stop task", "never mind")
    }

    suspend fun handleWakeAndListen(trailingCommand: String = "") {
        // Allow speaking "stop" right after "Hey Jarvis" to cancel a running task
        if (isStopVoiceCommand(trailingCommand)) {
            stopCurrentTask()
            return
        }

        val job = coordinatorScope.launch {
            pipelineMutex.withLock {
                val settings = prefsRepo.settings.first()
                wakeEngineRef?.setPausedForCommand(true)
                try {
                    stateBus.setPhase(EnginePhase.GREETING, "I hear you, boss")
                    WakeChimePlayer.playChime()
                    if (settings.speakResponses) {
                        ttsManager.speakAndAwait("I hear you, boss", speechRate = settings.ttsRate)
                    }

                    if (trailingCommand.isNotBlank()) {
                        executeCommandInternal(trailingCommand, settings)
                        return@withLock
                    }

                    stateBus.setPhase(EnginePhase.LISTENING_COMMAND, "Listening for command...")
                    val speechResult = speechListener.listenOnce(
                        preferOffline = settings.preferOfflineSpeech,
                        timeoutMs = 10_000L,
                        onRmsLevel = { stateBus.setAudioLevel(it) }
                    )

                    val transcript = speechResult.getOrNull()
                    if (transcript.isNullOrBlank()) {
                        val err = speechResult.exceptionOrNull()?.message ?: "Didn't hear a command."
                        stateBus.setPhase(EnginePhase.ERROR, err)
                        if (settings.speakResponses) {
                            ttsManager.speakAndAwait(err, settings.ttsRate)
                        }
                        delay(1200L)
                        restoreIdlePhase(settings)
                        return@withLock
                    }

                    if (isStopVoiceCommand(transcript)) {
                        stopCurrentTask()
                        return@withLock
                    }

                    executeCommandInternal(transcript, settings)
                } finally {
                    wakeEngineRef?.setPausedForCommand(false)
                }
            }
        }
        activeTaskJob = job
        job.join()
    }

    suspend fun handleManualVoiceCommand() {
        val job = coordinatorScope.launch {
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
                        timeoutMs = 10_000L,
                        onRmsLevel = { stateBus.setAudioLevel(it) }
                    )

                    val transcript = speechResult.getOrNull()
                    if (transcript.isNullOrBlank()) {
                        val err = speechResult.exceptionOrNull()?.message ?: "No speech detected."
                        stateBus.setPhase(EnginePhase.ERROR, err)
                        delay(1400L)
                        restoreIdlePhase(settings)
                        return@withLock
                    }

                    if (isStopVoiceCommand(transcript)) {
                        stopCurrentTask()
                        return@withLock
                    }

                    executeCommandInternal(transcript, settings)
                } finally {
                    wakeEngineRef?.setPausedForCommand(false)
                }
            }
        }
        activeTaskJob = job
        job.join()
    }

    suspend fun handleTextCommand(commandText: String) {
        val cleaned = commandText.trim()
        if (cleaned.isEmpty()) return
        if (isStopVoiceCommand(cleaned)) {
            stopCurrentTask()
            return
        }
        val job = coordinatorScope.launch {
            pipelineMutex.withLock {
                val settings = prefsRepo.settings.first()
                executeCommandInternal(cleaned, settings)
            }
        }
        activeTaskJob = job
        job.join()
    }

    private suspend fun executeCommandInternal(command: String, settings: JarvisSettings) {
        val startTime = System.currentTimeMillis()
        try {
            appRepo.ensureIndexed()
        } catch (e: Exception) {
            Log.w(TAG, "ensureIndexed warning", e)
        }

        // Migrate any legacy single key into EncryptedSharedPreferences vault automatically
        apiKeyVault.migrateLegacyKeyIfNeeded(
            legacyKey = settings.customGeminiApiKey,
            legacyProvider = settings.aiProvider,
            legacyModel = settings.customModelId,
            legacyBaseUrl = settings.customBaseUrl
        )

        stateBus.update {
            it.copy(
                isTaskRunning = true,
                lastCommand = command,
                lastExecutions = emptyList(),
                taskSteps = emptyList(),
                lastError = null,
                lastSentPromptJson = "",
                lastRawJson = "",
                lastFilteredNodeTree = "",
                screenAnalysisLayer = ""
            )
        }

        val allResults = mutableListOf<ActionExecutionResult>()
        val stepEntries = mutableListOf<TaskStepEntry>()
        val rawPlans = mutableListOf<String>()
        val sentPrompts = mutableListOf<String>()
        var lastNodeTreeSnapshot = ""
        var finalReply = ""
        var usedScreenshot = false
        var lastLayerLabel = ""
        var activePkg = "none"
        var failureMessage: String? = null
        var engineUsed = ""

        val maxSteps = settings.maxStepsPerCommand.coerceIn(1, 15)

        try {
            for (step in 0 until maxSteps) {
                if (!currentCoroutineContext().isActive) break

                stateBus.setPhase(
                    EnginePhase.THINKING,
                    if (step == 0) "Observing screen & thinking..." else "Thinking (step ${step + 1}/$maxSteps)..."
                )

                val accessibility = JarvisAccessibilityService.instance
                val analysis = SmartScreenAnalyser.analyseScreen(accessibility)
                val snapshot = analysis.snapshot
                activePkg = snapshot.packageName
                lastNodeTreeSnapshot = snapshot.toCompactPrompt()
                lastLayerLabel = analysis.layerLabel
                if (analysis.layerUsed == 3 && analysis.visionFallbackBitmap != null) {
                    usedScreenshot = true
                }

                // Hybrid Routing:
                // 1) Cheapest Layer: Simple commands run locally through deterministic rules first (0ms, 0 cost)
                val rulePlan: JarvisLlmPlan? = if (step == 0 && (settings.offlineFirstMode || settings.offlineOnlyMode)) {
                    offlineEngine.tryParseOffline(command, snapshot)
                } else {
                    null
                }

                var sentJsonForStep = "Rule Engine (Offline)"
                var rawJsonForStep = ""

                val plan: JarvisLlmPlan = try {
                    if (rulePlan != null) {
                        rawJsonForStep = rulePlan.rawJson
                        rulePlan
                    } else if (settings.offlineOnlyMode) {
                        // Try on-device LiteRT-LM model when 100% offline mode is ON
                        val localPath = localLlmEngine.resolveBestInstalledModelPath(settings.localLlmModelPath)
                        if (localPath != null && settings.useLocalLlmFallback) {
                            val localRes = localLlmEngine.planCommand(
                                modelPath = localPath,
                                command = command,
                                screenPrompt = lastNodeTreeSnapshot,
                                installedAppsHint = appRepo.getTopAppHints(25)
                            )
                            localRes.getOrElse { err ->
                                failureMessage = err.localizedMessage ?: "Offline model failed"
                                null
                            }?.also {
                                sentJsonForStep = "Local LiteRT-LM Prompt:\n$command\n$lastNodeTreeSnapshot"
                                rawJsonForStep = it.rawJson
                            } ?: break
                        } else {
                            failureMessage = "Offline rules didn't match \"$command\" and no local .litertlm model is downloaded yet."
                            break
                        }
                    } else {
                        // 2) Free-First Cloud Routing (FREE priority -> UNKNOWN -> PAID if explicitly allowed)
                        val liveSettings = prefsRepo.settings.first()
                        val routing = apiKeyVault.getFreeFirstRoutingOrder(
                            allowPaidApis = liveSettings.allowPaidApis,
                            dailyCallCap = liveSettings.dailyCallCap,
                            dailyPaidCallCap = liveSettings.dailyPaidCallCap
                        )

                        val firstKeyIsPaid = routing.eligibleKeys.firstOrNull()?.tier == KeyTier.PAID
                        var paidApproved = true
                        if (firstKeyIsPaid && !liveSettings.paidWarningConfirmed) {
                            paidApproved = askVoiceConfirmation(
                                "This key may be billed. Only a paid API key is currently available. Should I continue?",
                                liveSettings
                            )
                            if (paidApproved) {
                                prefsRepo.setPaidWarningConfirmed(true)
                            }
                        }

                        if (!paidApproved || (routing.eligibleKeys.isEmpty() && routing.blockedReason != null)) {
                            val reason = if (!paidApproved) {
                                "Paid API usage declined by user."
                            } else {
                                routing.blockedReason ?: "No eligible API keys."
                            }
                            if (routing.allFreeOnCooldown && liveSettings.speakResponses) {
                                ttsManager.speakAndAwait(
                                    "All free API keys are on cooldown. Switching to local model.",
                                    liveSettings.ttsRate
                                )
                            } else if (liveSettings.speakResponses && reason.contains("cooldown", true)) {
                                ttsManager.speakAndAwait(reason, liveSettings.ttsRate)
                            }

                            val localPath = if (liveSettings.useLocalLlmFallback) {
                                localLlmEngine.resolveBestInstalledModelPath(liveSettings.localLlmModelPath)
                            } else {
                                null
                            }
                            if (localPath != null) {
                                stateBus.setPhase(EnginePhase.THINKING, "$reason Using local model...")
                                val localRes = localLlmEngine.planCommand(
                                    modelPath = localPath,
                                    command = command,
                                    screenPrompt = lastNodeTreeSnapshot,
                                    installedAppsHint = appRepo.getTopAppHints(25)
                                )
                                localRes.getOrElse { err ->
                                    failureMessage = "$reason Local model fallback error: ${err.localizedMessage}"
                                    null
                                }?.also {
                                    sentJsonForStep = "$reason -> Local LiteRT-LM"
                                    rawJsonForStep = it.rawJson
                                } ?: break
                            } else {
                                failureMessage = "$reason Add/enable a free key or install a local model."
                                break
                            }
                        } else {
                            // Low confidence triggers stronger model escalation (e.g. previous step failed or empty OCR/tree)
                            val lowConfidence = allResults.any { !it.success } ||
                                (step >= 1 && snapshot.elements.size < 2)

                            val cloudRes = llmPlanner.planWithMultiKeyFallback(
                                command = command,
                                screenPrompt = lastNodeTreeSnapshot,
                                installedAppsHint = appRepo.getTopAppHints(limit = 40),
                                stepIndex = step,
                                previousActionsSummary = allResults.joinToString("; ") {
                                    "${it.action.action.wireName}(${it.action.target}) -> ${it.detail}"
                                },
                                keysInOrder = routing.eligibleKeys,
                                fallbackScreenshot = analysis.visionFallbackBitmap,
                                preferStrongerModel = lowConfidence,
                                onKeyModelAutoUpdated = { keyId, models, newModel, caps ->
                                    apiKeyVault.updateModelsForKey(keyId, models, newModel, caps)
                                },
                                onKeyCapabilitiesDetected = { keyId, modelId, caps ->
                                    apiKeyVault.updateModelCapabilities(keyId, modelId, caps)
                                },
                                onKeyHttpFailure = { keyId, isRateLimit, retryAfterMs, isBilling, errorMsg ->
                                    when {
                                        isBilling -> apiKeyVault.markNeedsBilling(keyId, errorMsg)
                                        isRateLimit -> apiKeyVault.markCooldown(keyId, retryAfterMs ?: 60_000L, errorMsg)
                                        else -> apiKeyVault.recordKeyError(keyId, errorMsg)
                                    }
                                }
                            )

                            if (cloudRes.isSuccess) {
                                val trace = cloudRes.getOrThrow()
                                trace.keyEntryIdUsed?.let { usedId ->
                                    apiKeyVault.incrementUsageToday(usedId)
                                }
                                sentJsonForStep = trace.sentPromptJson
                                rawJsonForStep = trace.rawReceivedJson
                                trace.plan
                            } else {
                                // Check whether all free keys are now on cooldown after retries/failures
                                val postRouting = apiKeyVault.getFreeFirstRoutingOrder(
                                    allowPaidApis = liveSettings.allowPaidApis,
                                    dailyCallCap = liveSettings.dailyCallCap,
                                    dailyPaidCallCap = liveSettings.dailyPaidCallCap
                                )
                                val cloudErr = cloudRes.exceptionOrNull()?.localizedMessage ?: "Cloud API failed"
                                val localPath = if (liveSettings.useLocalLlmFallback) {
                                    localLlmEngine.resolveBestInstalledModelPath(liveSettings.localLlmModelPath)
                                } else {
                                    null
                                }
                                if (postRouting.allFreeOnCooldown && liveSettings.speakResponses) {
                                    ttsManager.speakAndAwait(
                                        if (localPath != null) {
                                            "All free API keys are on cooldown. Falling back to local model."
                                        } else {
                                            "All free API keys are on cooldown."
                                        },
                                        liveSettings.ttsRate
                                    )
                                }
                                if (localPath != null) {
                                    stateBus.setPhase(EnginePhase.THINKING, "Cloud failed, using local mini LLM...")
                                    val localRes = localLlmEngine.planCommand(
                                        modelPath = localPath,
                                        command = command,
                                        screenPrompt = lastNodeTreeSnapshot,
                                        installedAppsHint = appRepo.getTopAppHints(25)
                                    )
                                    localRes.getOrElse {
                                        failureMessage = cloudErr
                                        null
                                    }?.also {
                                        sentJsonForStep = "Cloud Fallback ($cloudErr) -> Local LiteRT-LM"
                                        rawJsonForStep = it.rawJson
                                    } ?: break
                                } else {
                                    failureMessage = cloudErr
                                    break
                                }
                            }
                        }
                    }
                } finally {
                    analysis.recycleBitmapIfUnused()
                }

                engineUsed = plan.sourceEngine
                sentPrompts.add("Step ${step + 1}:\n$sentJsonForStep")
                rawPlans.add("Step ${step + 1}:\n$rawJsonForStep")
                finalReply = plan.spokenReply

                stateBus.update {
                    it.copy(
                        lastSentPromptJson = sentPrompts.joinToString("\n\n"),
                        lastRawJson = rawPlans.joinToString("\n\n"),
                        lastFilteredNodeTree = lastNodeTreeSnapshot,
                        lastEngineUsed = engineUsed,
                        usedScreenshotFallback = usedScreenshot,
                        screenAnalysisLayer = lastLayerLabel
                    )
                }

                if (plan.actions.isNotEmpty()) {
                    stateBus.setPhase(
                        EnginePhase.EXECUTING,
                        "Executing ${plan.actions.size} action(s)..."
                    )
                    for (plannedAction in plan.actions) {
                        if (!currentCoroutineContext().isActive) break

                        val result = executePlannedActionSafely(
                            plannedAction = plannedAction,
                            snapshot = snapshot,
                            settings = settings,
                            rawCommand = command
                        )
                        allResults.add(result)
                        stepEntries.add(
                            TaskStepEntry(
                                stepNumber = step + 1,
                                engine = engineUsed,
                                summary = "${plannedAction.action.wireName}: ${result.detail}",
                                succeeded = result.success
                            )
                        )
                        stateBus.update {
                            it.copy(
                                lastExecutions = allResults.toList(),
                                taskSteps = stepEntries.toList()
                            )
                        }

                        if (!result.success) {
                            // If user explicitly declined confirmation or app is blocked, stop the loop cleanly
                            if (result.detail.contains("Cancelled by user", true) ||
                                result.detail.contains("App Access Manager", true)
                            ) {
                                failureMessage = result.detail
                                break
                            }
                        }
                        delay(280L)
                    }
                }

                if (failureMessage != null || plan.done || plan.actions.isEmpty()) {
                    break
                }
                delay(520L)
            }
        } catch (ce: CancellationException) {
            failureMessage = "Task stopped by user."
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Execution pipeline error", e)
            failureMessage = e.localizedMessage ?: "Unexpected execution error"
        } finally {
            stateBus.update { it.copy(isTaskRunning = false) }
        }

        val durationMs = System.currentTimeMillis() - startTime
        val failedAction = allResults.firstOrNull { !it.success }
        val finalError = failureMessage ?: failedAction?.detail
        val succeeded = finalError == null

        if (finalError != null) {
            stateBus.update {
                it.copy(
                    isTaskRunning = false,
                    phase = EnginePhase.ERROR,
                    statusDetail = finalError,
                    lastError = finalError,
                    lastSpokenReply = finalError,
                    lastEngineUsed = engineUsed,
                    usedScreenshotFallback = usedScreenshot
                )
            }
            if (settings.speakResponses) {
                ttsManager.speakAndAwait(finalError, settings.ttsRate)
            }
        } else {
            val infoDetail = allResults.lastOrNull()?.takeIf {
                it.action.action.wireName in setOf("device_status", "recall_notes", "read_screen")
            }?.detail
            val spokenDone = if (!infoDetail.isNullOrBlank()) {
                "$infoDetail. Done boss."
            } else if (allResults.isEmpty() && finalReply.isNotBlank()) {
                "$finalReply. Done boss."
            } else {
                "Done boss."
            }

            stateBus.update {
                it.copy(
                    isTaskRunning = false,
                    lastSpokenReply = spokenDone,
                    lastError = null,
                    lastEngineUsed = engineUsed,
                    lastExecutions = allResults.toList(),
                    taskSteps = stepEntries.toList(),
                    usedScreenshotFallback = usedScreenshot,
                    statusDetail = spokenDone
                )
            }
            if (settings.speakResponses) {
                ttsManager.speakAndAwait(spokenDone, settings.ttsRate)
            }
            restoreIdlePhase(settings)
        }

        historyRepo.record(
            CommandLogEntity(
                commandText = command,
                activePackage = activePkg,
                filteredNodeTree = lastNodeTreeSnapshot,
                sentPromptJson = sentPrompts.joinToString("\n\n"),
                actionsJson = rawPlans.joinToString("\n\n"),
                stepResultsText = stepEntries.joinToString("\n") {
                    "Step ${it.stepNumber} [${it.engine}]: ${if (it.succeeded) "OK" else "FAIL"} - ${it.summary}"
                },
                engineUsed = engineUsed,
                spokenReply = finalError ?: stateBus.state.value.lastSpokenReply,
                succeeded = succeeded,
                durationMs = durationMs,
                usedScreenshot = usedScreenshot,
                errorMessage = finalError
            )
        )
    }

    private suspend fun executePlannedActionSafely(
        plannedAction: JarvisPlannedAction,
        snapshot: ScreenSnapshot,
        settings: JarvisSettings,
        rawCommand: String
    ): ActionExecutionResult {
        var resolvedContact: ContactMatch? = null

        // Contact alias & ambiguous name voice disambiguation for calls & messages
        if (plannedAction.action in setOf(
                JarvisActionType.CALL,
                JarvisActionType.SEND_SMS,
                JarvisActionType.SEND_WHATSAPP
            ) && plannedAction.target.isNotBlank()
        ) {
            when (val res = contactRepo.resolveContact(plannedAction.target)) {
                is ContactResolution.Exact -> {
                    resolvedContact = res.match
                }
                is ContactResolution.Ambiguous -> {
                    val chosen = askVoiceDisambiguation(
                        query = plannedAction.target,
                        candidates = res.candidates,
                        settings = settings
                    ) ?: return ActionExecutionResult(
                        plannedAction,
                        false,
                        "Multiple contacts matched \"${plannedAction.target}\", and none was selected."
                    )
                    resolvedContact = chosen
                }
                ContactResolution.NotFound -> {
                    return ActionExecutionResult(
                        plannedAction,
                        false,
                        "No contact or alias found for \"${plannedAction.target}\"."
                    )
                }
            }
        }

        // Safety confirmation check ("Should I send this?") before calls, messages, purchases, deletes
        val isContactTrusted = resolvedContact?.isTrusted == true
        val isAppTrusted = appRepo.isPackageTrusted(snapshot.packageName)
        val trustedBypass = settings.skipConfirmForTrusted && (isContactTrusted || isAppTrusted)

        if (settings.confirmSensitiveActions && !trustedBypass) {
            val confirmPrompt = buildConfirmationPrompt(plannedAction, resolvedContact, snapshot, rawCommand)
            if (confirmPrompt != null) {
                val approved = askVoiceConfirmation(confirmPrompt, settings)
                if (!approved) {
                    return ActionExecutionResult(
                        plannedAction,
                        false,
                        "Cancelled by user during confirmation."
                    )
                }
            }
        }

        val accessibility = JarvisAccessibilityService.instance
        return when {
            deviceExecutor.canHandleDirectly(plannedAction.action) ->
                deviceExecutor.execute(plannedAction, resolvedContact)

            accessibility != null ->
                accessibility.executeAction(plannedAction, snapshot, appRepo)

            else -> ActionExecutionResult(
                plannedAction,
                false,
                "Enable Jarvis Accessibility Service to execute ${plannedAction.action.wireName}"
            )
        }
    }

    private suspend fun askVoiceDisambiguation(
        query: String,
        candidates: List<ContactMatch>,
        settings: JarvisSettings
    ): ContactMatch? {
        val options = candidates.take(3).mapIndexed { idx, c -> "${idx + 1}. ${c.displayName}" }.joinToString(", ")
        val prompt = "I found multiple contacts for $query: $options. Which one?"
        stateBus.setPhase(EnginePhase.CONFIRMING, prompt)
        ttsManager.speakAndAwait(prompt, settings.ttsRate)

        val reply = speechListener.listenOnce(
            preferOffline = settings.preferOfflineSpeech,
            timeoutMs = 8000L,
            onRmsLevel = { stateBus.setAudioLevel(it) }
        ).getOrNull()?.lowercase()?.trim().orEmpty()

        if (reply.isEmpty() || isStopVoiceCommand(reply)) return null
        if (reply.contains("first") || reply == "1" || reply.contains("one")) return candidates.getOrNull(0)
        if (reply.contains("second") || reply == "2" || reply.contains("two")) return candidates.getOrNull(1)
        if (reply.contains("third") || reply == "3" || reply.contains("three")) return candidates.getOrNull(2)

        return candidates.firstOrNull { c ->
            c.displayName.lowercase().contains(reply) || reply.contains(c.displayName.lowercase())
        }
    }

    private fun buildConfirmationPrompt(
        action: JarvisPlannedAction,
        contact: ContactMatch?,
        snapshot: ScreenSnapshot,
        rawCommand: String
    ): String? {
        val who = contact?.displayName ?: action.target.ifBlank { "them" }
        return when (action.action) {
            JarvisActionType.SEND_SMS, JarvisActionType.SEND_WHATSAPP ->
                "Should I send this message to $who?"
            JarvisActionType.CALL ->
                "Should I call $who?"
            JarvisActionType.CLICK, JarvisActionType.LONG_CLICK -> {
                val label = snapshot.elements.firstOrNull {
                    "#${it.id}" == action.target.trim() || it.label.equals(action.target.trim(), true)
                }?.label ?: action.target
                val combined = "$label $rawCommand".lowercase()
                val sensitiveRegex = Regex("\\b(buy|purchase|pay|checkout|place order|confirm order|delete|remove|uninstall|erase)\\b")
                if (sensitiveRegex.containsMatchIn(combined)) {
                    "Should I proceed with \"$label\"?"
                } else {
                    null
                }
            }
            else -> null
        }
    }

    private suspend fun askVoiceConfirmation(prompt: String, settings: JarvisSettings): Boolean {
        stateBus.setPhase(EnginePhase.CONFIRMING, prompt)
        ttsManager.speakAndAwait(prompt, settings.ttsRate)
        val reply = speechListener.listenOnce(
            preferOffline = settings.preferOfflineSpeech,
            timeoutMs = 7000L,
            onRmsLevel = { stateBus.setAudioLevel(it) }
        ).getOrNull()?.lowercase()?.trim().orEmpty()

        return Regex("\\b(yes|yeah|yep|sure|ok|okay|send|call|confirm|do it|go ahead|proceed)\\b")
            .containsMatchIn(reply)
    }

    private fun restoreIdlePhase(settings: JarvisSettings) {
        val running = stateBus.state.value.serviceRunning
        stateBus.setPhase(
            if (running) EnginePhase.WAKE_LISTENING else EnginePhase.STANDBY,
            if (running) "${settings.listeningMode.title} Mode • Listening for \"Hey Jarvis\"" else "Wake engine paused"
        )
    }
}
