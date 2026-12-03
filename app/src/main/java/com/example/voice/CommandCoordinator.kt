package com.example.voice

import android.util.Log
import com.example.accessibility.JarvisAccessibilityService
import com.example.ai.ActionExecutionResult
import com.example.ai.BargeInCommand
import com.example.ai.ChoiceReply
import com.example.ai.CloudRequestPriority
import com.example.ai.DisambiguationKind
import com.example.ai.DisambiguationOption
import com.example.ai.JarvisActionType
import com.example.ai.JarvisLlmPlan
import com.example.ai.JarvisLlmPlanner
import com.example.ai.JarvisPlannedAction
import com.example.ai.LlmLayerManager
import com.example.ai.LocalLlmEngine
import com.example.ai.OfflineCommandEngine
import com.example.ai.PendingDisambiguationState
import com.example.ai.ScreenSnapshot
import com.example.ai.SmartScreenAnalyser
import com.example.ai.TanglishNormalizer
import com.example.ai.TaskStepEntry
import com.example.ai.TemplateCommandPlanner
import com.example.data.local.CommandLogEntity
import com.example.data.prefs.ApiKeyVault
import com.example.data.prefs.JarvisPreferencesRepository
import com.example.data.prefs.JarvisSettings
import com.example.data.prefs.KeyTier
import com.example.data.repo.AppPackageRepository
import com.example.data.repo.AppUiKnowledgeRepository
import com.example.data.repo.ChoiceMemoryRepository
import com.example.data.repo.CommandHistoryRepository
import com.example.data.repo.ContactMatch
import com.example.data.repo.ContactRepository
import com.example.data.repo.ContactResolution
import com.example.device.DeviceActionExecutor
import com.example.state.EnginePhase
import com.example.state.JarvisStateBus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "CommandCoordinator"

class CommandCoordinator(
    private val stateBus: JarvisStateBus,
    private val ttsManager: JarvisTtsManager,
    private val speechListener: SpeechCommandListener,
    private val offlineEngine: OfflineCommandEngine,
    private val templatePlanner: TemplateCommandPlanner,
    private val localLlmEngine: LocalLlmEngine,
    private val llmLayerManager: LlmLayerManager,
    private val llmPlanner: JarvisLlmPlanner,
    private val deviceExecutor: DeviceActionExecutor,
    private val appRepo: AppPackageRepository,
    private val appUiKnowledgeRepo: AppUiKnowledgeRepository,
    private val contactRepo: ContactRepository,
    private val choiceMemoryRepo: ChoiceMemoryRepository,
    private val historyRepo: CommandHistoryRepository,
    private val prefsRepo: JarvisPreferencesRepository,
    private val apiKeyVault: ApiKeyVault
) {
    private val coordinatorScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val pipelineMutex = Mutex()
    private var wakeEngineRef: WakeWordEngine? = null
    private var activeTaskJob: Job? = null
    private var watchdogJob: Job? = null

    @Volatile
    private var lastActivityTimestampMs: Long = System.currentTimeMillis()
    @Volatile
    private var pendingUiChoiceDeferred: CompletableDeferred<Int?>? = null
    @Volatile
    private var pauseGateDeferred: CompletableDeferred<Unit>? = null

    fun attachWakeEngine(engine: WakeWordEngine?) {
        wakeEngineRef = engine
    }

    private fun touchWatchdog(phase: EnginePhase) {
        lastActivityTimestampMs = System.currentTimeMillis()
        if (phase == EnginePhase.IDLE_WAKEWORD || phase == EnginePhase.STANDBY) {
            watchdogJob?.cancel()
            watchdogJob = null
            return
        }
        if (watchdogJob?.isActive != true) {
            watchdogJob = coordinatorScope.launch {
                while (isActive) {
                    delay(4000L)
                    val curPhase = stateBus.state.value.phase
                    if (curPhase == EnginePhase.IDLE_WAKEWORD || curPhase == EnginePhase.STANDBY || curPhase == EnginePhase.ERROR) {
                        break
                    }
                    // Watchdog triggers if idle for 20s in a transient state without activity
                    if (System.currentTimeMillis() - lastActivityTimestampMs > 20_000L && !stateBus.state.value.isPaused) {
                        Log.w(TAG, "20s watchdog reset from stuck phase $curPhase -> IDLE_WAKEWORD")
                        stopCurrentTask("Reset to idle after 20s timeout")
                        break
                    }
                }
            }
        }
    }

    fun selectDisambiguationOptionFromUi(zeroBasedIndex: Int) {
        pendingUiChoiceDeferred?.complete(zeroBasedIndex)
    }

    fun cancelDisambiguationFromUi() {
        pendingUiChoiceDeferred?.complete(null)
    }

    fun pauseExecution() {
        if (pauseGateDeferred == null) {
            pauseGateDeferred = CompletableDeferred()
        }
        stateBus.update { it.copy(isPaused = true, statusDetail = "Paused by user") }
    }

    fun resumeExecution() {
        pauseGateDeferred?.complete(Unit)
        pauseGateDeferred = null
        stateBus.update { it.copy(isPaused = false, statusDetail = "Resuming...") }
    }

    fun stopCurrentTask(reason: String = "Stopped by user") {
        pendingUiChoiceDeferred?.complete(null)
        pauseGateDeferred?.complete(Unit)
        pauseGateDeferred = null
        val job = activeTaskJob
        if (job != null && job.isActive) {
            job.cancel()
        }
        activeTaskJob = null
        watchdogJob?.cancel()
        watchdogJob = null
        ttsManager.stopSpeaking()
        wakeEngineRef?.setPausedForCommand(false)
        stateBus.update {
            it.copy(
                isTaskRunning = false,
                isPaused = false,
                pendingDisambiguation = null,
                phase = if (it.serviceRunning) EnginePhase.IDLE_WAKEWORD else EnginePhase.STANDBY,
                statusDetail = reason,
                micAudioLevel = 0f
            )
        }
    }

    suspend fun handleWakeAndListen(trailingCommand: String = "") {
        when (TanglishNormalizer.parseBargeInCommand(trailingCommand)) {
            BargeInCommand.STOP, BargeInCommand.CANCEL -> {
                stopCurrentTask()
                return
            }
            BargeInCommand.PAUSE -> {
                pauseExecution()
                return
            }
            BargeInCommand.CONTINUE -> {
                resumeExecution()
                return
            }
            BargeInCommand.REPEAT -> {
                val last = ttsManager.lastSpokenText
                if (last.isNotBlank()) ttsManager.speakAndAwait(last)
                return
            }
            else -> {}
        }

        val job = coordinatorScope.launch {
            pipelineMutex.withLock {
                val settings = prefsRepo.settings.first()
                stateBus.setPhase(EnginePhase.WAKE_DETECTED, "Wake phrase detected")
                touchWatchdog(EnginePhase.WAKE_DETECTED)
                wakeEngineRef?.stopAndReleaseSynchronously()

                try {
                    stateBus.setPhase(EnginePhase.SPEAKING_ACK, "I hear you boss")
                    touchWatchdog(EnginePhase.SPEAKING_ACK)
                    WakeChimePlayer.playChime()
                    if (settings.speakResponses) {
                        // Strict Main-thread onDone completion before SpeechRecognizer starts
                        ttsManager.speakAndAwait("I hear you boss", speechRate = settings.ttsRate)
                    }

                    if (trailingCommand.isNotBlank()) {
                        runCommandLoopWithContinuousFollowup(trailingCommand, settings, allowContinuous = true)
                        return@withLock
                    }

                    val transcript = listenCommandWithOneRetry(settings) ?: return@withLock
                    runCommandLoopWithContinuousFollowup(transcript, settings, allowContinuous = true)
                } finally {
                    wakeEngineRef?.setPausedForCommand(false)
                    touchWatchdog(EnginePhase.IDLE_WAKEWORD)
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
                wakeEngineRef?.stopAndReleaseSynchronously()
                try {
                    stateBus.setPhase(EnginePhase.SPEAKING_ACK, "I hear you boss")
                    touchWatchdog(EnginePhase.SPEAKING_ACK)
                    WakeChimePlayer.playChime()
                    if (settings.speakResponses) {
                        ttsManager.speakAndAwait("I hear you boss", speechRate = settings.ttsRate)
                    }

                    val transcript = listenCommandWithOneRetry(settings) ?: return@withLock
                    runCommandLoopWithContinuousFollowup(transcript, settings, allowContinuous = true)
                } finally {
                    wakeEngineRef?.setPausedForCommand(false)
                    touchWatchdog(EnginePhase.IDLE_WAKEWORD)
                }
            }
        }
        activeTaskJob = job
        job.join()
    }

    suspend fun handleTextCommand(commandText: String) {
        val cleaned = commandText.trim()
        if (cleaned.isEmpty()) return
        when (TanglishNormalizer.parseBargeInCommand(cleaned)) {
            BargeInCommand.STOP, BargeInCommand.CANCEL -> {
                stopCurrentTask()
                return
            }
            BargeInCommand.PAUSE -> {
                pauseExecution()
                return
            }
            BargeInCommand.CONTINUE -> {
                resumeExecution()
                return
            }
            else -> {}
        }

        val job = coordinatorScope.launch {
            pipelineMutex.withLock {
                val settings = prefsRepo.settings.first()
                try {
                    runCommandLoopWithContinuousFollowup(cleaned, settings, allowContinuous = false)
                } finally {
                    touchWatchdog(EnginePhase.IDLE_WAKEWORD)
                }
            }
        }
        activeTaskJob = job
        job.join()
    }

    /**
     * Triggered automatically by SmartCloudQueue when the earliest exhausted key resets.
     */
    suspend fun handleQueuedRetryCommand(commandText: String) {
        val clean = commandText.trim()
        if (clean.isEmpty()) return
        if (pipelineMutex.isLocked) {
            Log.d(TAG, "Pipeline busy during scheduled retry; will run as text command safely.")
        }
        handleTextCommand(clean)
    }

    private suspend fun listenCommandWithOneRetry(settings: JarvisSettings): String? {
        for (attempt in 1..2) {
            stateBus.setPhase(EnginePhase.LISTENING, if (attempt == 1) "Listening (8s)..." else "Listening again (8s)...")
            touchWatchdog(EnginePhase.LISTENING)
            val speechResult = speechListener.listenOnce(
                preferOffline = settings.preferOfflineSpeech,
                languageMode = settings.voiceLanguageMode,
                timeoutMs = 8_000L,
                onRmsLevel = { stateBus.setAudioLevel(it) }
            )
            val heard = speechResult.getOrNull()?.trim().orEmpty()
            if (heard.isNotEmpty()) {
                when (TanglishNormalizer.parseBargeInCommand(heard)) {
                    BargeInCommand.STOP, BargeInCommand.CANCEL -> {
                        stopCurrentTask()
                        return null
                    }
                    else -> return heard
                }
            }
            if (attempt == 1) {
                if (settings.speakResponses) {
                    stateBus.setPhase(EnginePhase.SPEAKING_ACK, "I did not catch that, boss")
                    ttsManager.speakAndAwait("I did not catch that, boss", settings.ttsRate)
                }
            } else {
                val err = speechResult.exceptionOrNull()?.message ?: "Didn't catch a command."
                stateBus.setPhase(EnginePhase.ERROR, err)
                if (settings.speakResponses) {
                    ttsManager.speakAndAwait(err, settings.ttsRate)
                }
                delay(900L)
                restoreIdlePhase(settings)
                return null
            }
        }
        return null
    }

    private suspend fun runCommandLoopWithContinuousFollowup(
        initialCommand: String,
        settings: JarvisSettings,
        allowContinuous: Boolean
    ) {
        var nextCmd: String? = initialCommand
        var turns = 0
        while (!nextCmd.isNullOrBlank() && turns < 4 && currentCoroutineContext().isActive) {
            val succeeded = executeCommandInternal(nextCmd, settings)
            turns++
            if (!allowContinuous || !succeeded || !currentCoroutineContext().isActive) break

            // 8-second continuous follow-up listening window ("Next boss?")
            stateBus.setPhase(EnginePhase.CONTINUOUS_LISTEN, "Next boss? Listening 8s...")
            touchWatchdog(EnginePhase.CONTINUOUS_LISTEN)
            if (settings.speakResponses) {
                ttsManager.speakAndAwait("Next boss?", settings.ttsRate)
            }
            val followup = speechListener.listenOnce(
                preferOffline = settings.preferOfflineSpeech,
                languageMode = settings.voiceLanguageMode,
                timeoutMs = 8_000L,
                onRmsLevel = { stateBus.setAudioLevel(it) }
            ).getOrNull()?.trim().orEmpty()

            if (followup.isEmpty() || TanglishNormalizer.parseBargeInCommand(followup) in setOf(BargeInCommand.STOP, BargeInCommand.CANCEL)) {
                break
            }
            nextCmd = followup
        }
        restoreIdlePhase(settings)
    }

    private suspend fun executeCommandInternal(command: String, settings: JarvisSettings): Boolean {
        val startTime = System.currentTimeMillis()
        val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        val timeline = mutableListOf<String>()
        fun logTimeline(stage: String, detail: String, durMs: Long = 0L) {
            val stamp = timeFmt.format(Date())
            val suffix = if (durMs > 0L) " (${durMs}ms)" else ""
            timeline.add("[$stamp] $stage: $detail$suffix")
        }

        // Wait until LLM layer has finished loading EncryptedSharedPreferences & DataStore
        llmLayerManager.ensureInitialized()
        try {
            appRepo.ensureIndexed()
        } catch (e: Exception) {
            Log.w(TAG, "ensureIndexed warning", e)
        }

        // Handle explicit barge-in commands even if typed/spoken directly
        when (TanglishNormalizer.parseBargeInCommand(command)) {
            BargeInCommand.STOP, BargeInCommand.CANCEL -> {
                stopCurrentTask()
                return true
            }
            BargeInCommand.GO_BACK -> {
                JarvisAccessibilityService.instance?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                if (settings.speakResponses) ttsManager.speakAndAwait("Going back, boss.", settings.ttsRate)
                return true
            }
            BargeInCommand.REPEAT -> {
                val prev = ttsManager.lastSpokenText.ifBlank { "Nothing repeated yet, boss." }
                if (settings.speakResponses) ttsManager.speakAndAwait(prev, settings.ttsRate)
                return true
            }
            else -> {}
        }

        stateBus.setPhase(EnginePhase.NORMALIZING, "Understanding Tanglish / Tamil...")
        touchWatchdog(EnginePhase.NORMALIZING)
        val normResult = TanglishNormalizer.normalize(command)
        logTimeline("NORMALIZING", "lang=${normResult.detectedLanguage} norm=\"${normResult.normalizedText}\"")

        stateBus.update {
            it.copy(
                isTaskRunning = true,
                lastCommand = command,
                normalizedCommandPreview = normResult.normalizedText,
                detectedLanguage = normResult.detectedLanguage,
                lastExecutions = emptyList(),
                taskSteps = emptyList(),
                pendingDisambiguation = null,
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
        val candidatesSummaryList = mutableListOf<String>()
        val userChoicesList = mutableListOf<String>()

        var lastNodeTreeSnapshot = ""
        var finalReply = ""
        var usedScreenshot = false
        var lastLayerLabel = ""
        var activePkg = "none"
        var failureMessage: String? = null
        var spokenLimitOfflineAlready = false
        var engineUsed = ""
        var keyUsedLabel = "On-device"
        var modelUsed = "Rule / Local"
        var workingCommand = command
        var workingNormalized = normResult.normalizedText

        var clarificationRound = 0

        try {
            while (clarificationRound <= 1) {
                if (!currentCoroutineContext().isActive) break
                awaitIfPaused()

                stateBus.setPhase(EnginePhase.PLANNING, "Analyzing screen & routing tiers...")
                touchWatchdog(EnginePhase.PLANNING)

                val accessibility = JarvisAccessibilityService.instance
                val analysis = SmartScreenAnalyser.analyseScreen(accessibility)
                val snapshot = analysis.snapshot
                activePkg = snapshot.packageName
                // Ultra-short clickable-only prompt tree (prevents token bloat)
                lastNodeTreeSnapshot = snapshot.toCompactPrompt(clickableOnly = true)
                lastLayerLabel = analysis.layerLabel
                if (analysis.layerUsed == 3 && analysis.visionFallbackBitmap != null) {
                    usedScreenshot = true
                }
                logTimeline("SCREEN", "$lastLayerLabel (pkg=$activePkg, nodes=${snapshot.elements.size})", analysis.analysisDurationMs)

                stateBus.updateLiveAnalysis(
                    SmartScreenAnalyser.buildLiveTelemetry(
                        analysis = analysis,
                        queryTarget = workingNormalized,
                        keyUsedLabel = keyUsedLabel,
                        modelUsed = modelUsed
                    )
                )

                // Tier 0: Offline Rule Engine (0 cloud calls)
                val tier0Plan: JarvisLlmPlan? = if (settings.offlineFirstMode || settings.offlineOnlyMode) {
                    offlineEngine.tryParseOffline(workingCommand, snapshot)
                } else {
                    null
                }

                // Tier 1: Deterministic Tanglish/English Template Planner (0 cloud calls)
                val tier1Plan: JarvisLlmPlan? = if (tier0Plan == null) {
                    templatePlanner.tryPlan(workingCommand, normResult, activePkg)
                } else {
                    null
                }

                // 10-minute Plan Cache lookup (0 cloud calls)
                val cachedPlan: JarvisLlmPlan? = if (tier0Plan == null && tier1Plan == null) {
                    templatePlanner.getCachedPlan(workingNormalized, activePkg)
                } else {
                    null
                }

                var sentJsonForStep = "Zero-Cloud Tier"
                var rawJsonForStep = ""
                val liveSettings = prefsRepo.settings.first()

                val plan: JarvisLlmPlan = try {
                    when {
                        tier0Plan != null -> {
                            rawJsonForStep = tier0Plan.rawJson
                            keyUsedLabel = "Tier 0 Rules"
                            modelUsed = "Offline Rule Engine"
                            logTimeline("PLAN", "Tier 0 Rules (${tier0Plan.actions.size} steps, 0 cloud)")
                            tier0Plan
                        }

                        tier1Plan != null -> {
                            rawJsonForStep = tier1Plan.rawJson
                            keyUsedLabel = "Tier 1 Template"
                            modelUsed = "Template + AppUiKnowledge"
                            logTimeline("PLAN", "Tier 1 Template (${tier1Plan.actions.size} steps, 0 cloud)")
                            tier1Plan
                        }

                        cachedPlan != null -> {
                            rawJsonForStep = cachedPlan.rawJson
                            keyUsedLabel = "10m Plan Cache"
                            modelUsed = "Cached Plan"
                            logTimeline("PLAN", "10-min Plan Cache hit (${cachedPlan.actions.size} steps, 0 cloud)")
                            cachedPlan
                        }

                        liveSettings.offlineOnlyMode -> {
                            runLocalFallbackPlan(
                                command = workingNormalized,
                                screenPrompt = lastNodeTreeSnapshot,
                                reasonPrefix = "Offline-only mode"
                            )?.also {
                                sentJsonForStep = "Local LiteRT-LM Prompt"
                                rawJsonForStep = it.rawJson
                                keyUsedLabel = "Tier 2 LiteRT-LM"
                                modelUsed = liveSettings.localLlmPresetId
                                logTimeline("PLAN", "Tier 2 LiteRT-LM (${it.actions.size} steps)")
                            } ?: run {
                                failureMessage = "Offline-only mode is ON and command needs AI; no local model installed."
                                break
                            }
                        }

                        else -> {
                            val online = llmLayerManager.awaitNetworkOrReturnStatus(1200L)
                            stateBus.setNetworkOnline(online)

                            // Round-robin key pool with 80% early-skip & 24h zero-quota lockout
                            val poolSelection = llmLayerManager.selectPoolForUserCommand(advanceCursor = true)

                            val firstKeyIsPaid = poolSelection.orderedKeys.firstOrNull()?.tier == KeyTier.PAID
                            var paidApproved = true
                            if (online && firstKeyIsPaid && !liveSettings.paidWarningConfirmed) {
                                paidApproved = askVoiceConfirmation(
                                    "This key may be billed. Continue with paid key?",
                                    liveSettings,
                                    normResult.detectedLanguage
                                )
                                if (paidApproved) prefsRepo.setPaidWarningConfirmed(true)
                            }

                            if (!online || !paidApproved || poolSelection.orderedKeys.isEmpty()) {
                                val reason = when {
                                    !online -> "Device is offline"
                                    !paidApproved -> "Paid API declined"
                                    else -> poolSelection.blockedReason ?: "Cloud pool budget reached"
                                }
                                val localPlan = if (liveSettings.useLocalLlmFallback) {
                                    runLocalFallbackPlan(workingNormalized, lastNodeTreeSnapshot, reason)
                                } else null

                                if (localPlan != null) {
                                    sentJsonForStep = "$reason -> Tier 2 LiteRT-LM"
                                    rawJsonForStep = localPlan.rawJson
                                    keyUsedLabel = "Tier 2 LiteRT-LM"
                                    modelUsed = liveSettings.localLlmPresetId
                                    logTimeline("PLAN", "$reason -> Tier 2 local succeeded")
                                    localPlan
                                } else {
                                    if (online && poolSelection.orderedKeys.isEmpty()) {
                                        val queued = llmLayerManager.cloudQueue.enqueueRetryWhenReset(
                                            workingCommand,
                                            poolSelection.earliestResetMs
                                        )
                                        spokenLimitOfflineAlready = true
                                        if (liveSettings.speakResponses) {
                                            ttsManager.speakAndAwait(
                                                "Cloud limit reached boss, using offline mode",
                                                liveSettings.ttsRate,
                                                normResult.detectedLanguage
                                            )
                                        }
                                        val waitSec = ((queued.nextRetryAtMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(1L)
                                        failureMessage = "Cloud limit reached boss — using offline mode. Auto-retry queued in ${waitSec}s."
                                    } else {
                                        failureMessage = "$reason. Add more free keys or download the offline model."
                                    }
                                    break
                                }
                            } else {
                                // Strict Rule: Single planning call per command via Semaphore(2) queue, NO screenshots unless Layers 1+2 empty!
                                val attachScreenshot = if (snapshot.elements.isEmpty()) analysis.visionFallbackBitmap else null
                                val planStart = System.currentTimeMillis()
                                val cloudRes = llmLayerManager.cloudQueue.execute(
                                    priority = CloudRequestPriority.USER_COMMAND,
                                    poolIsNearBudget = false
                                ) {
                                    llmPlanner.runPlanningWithFallback(
                                        command = workingCommand,
                                        normalizedCommand = workingNormalized,
                                        detectedLanguage = normResult.detectedLanguage,
                                        screenPrompt = lastNodeTreeSnapshot,
                                        installedAppsHint = appRepo.getTopAppHints(24),
                                        stepIndex = 0,
                                        previousActionsSummary = "",
                                        keysInOrder = poolSelection.orderedKeys,
                                        fallbackScreenshot = attachScreenshot,
                                        preferStrongerModel = false,
                                        preferRaceMode = false,
                                        timeoutSeconds = if (attachScreenshot != null) 120L else 15L,
                                        isModelLockedNoFreeQuota = { keyId, modelId ->
                                            llmLayerManager.quotaEngine.isModelLockedNoFreeQuota(keyId, modelId)
                                        },
                                        onKeyZeroFreeQuota = { keyId, modelId, provider, _ ->
                                            llmLayerManager.quotaEngine.recordZeroFreeQuotaLockout(keyId, modelId, provider)
                                        },
                                        onKeyModelAutoUpdated = { keyId, models, newModel, caps ->
                                            apiKeyVault.updateModelsForKey(keyId, models, newModel, caps)
                                        },
                                        onKeyCapabilitiesDetected = { keyId, modelId, caps ->
                                            apiKeyVault.updateModelCapabilities(keyId, modelId, caps)
                                        },
                                        onKeySuccess = { keyId, usedMod, latencyMs, tokIn, tokOut ->
                                            apiKeyVault.recordSuccess(keyId, latencyMs)
                                            apiKeyVault.incrementUsageToday(keyId)
                                            apiKeyVault.keys.value.firstOrNull { it.id == keyId }?.let { entry ->
                                                llmLayerManager.quotaEngine.recordCloudAttempt(
                                                    entry = entry,
                                                    modelId = usedMod,
                                                    tokensIn = tokIn,
                                                    tokensOut = tokOut,
                                                    status = "200 OK",
                                                    latencyMs = latencyMs,
                                                    defaultMaxRpm = liveSettings.defaultFreeRpmLimit,
                                                    defaultMaxRpd = liveSettings.defaultFreeRpdLimit,
                                                    defaultMaxTpm = liveSettings.defaultFreeTpmLimit,
                                                    cutoffRatio = liveSettings.quotaCutoffRatio
                                                )
                                            }
                                        },
                                        onKeyHttpFailure = { keyId, usedMod, isRateLimit, retryAfterMs, isBilling, isInvalid, isZeroQuota, errorMsg ->
                                            val labelStatus = when {
                                                isZeroQuota -> "limit:0 (24h lock)"
                                                isInvalid -> "401/403 Invalid"
                                                isBilling -> "402 Billing"
                                                isRateLimit -> "429 Rate Limit"
                                                else -> "HTTP Error"
                                            }
                                            apiKeyVault.keys.value.firstOrNull { it.id == keyId }?.let { entry ->
                                                llmLayerManager.quotaEngine.recordCloudAttempt(
                                                    entry = entry,
                                                    modelId = usedMod,
                                                    tokensIn = 0,
                                                    tokensOut = 0,
                                                    status = labelStatus,
                                                    latencyMs = 0L,
                                                    defaultMaxRpm = liveSettings.defaultFreeRpmLimit,
                                                    defaultMaxRpd = liveSettings.defaultFreeRpdLimit,
                                                    defaultMaxTpm = liveSettings.defaultFreeTpmLimit,
                                                    cutoffRatio = liveSettings.quotaCutoffRatio
                                                )
                                            }
                                            when {
                                                isInvalid -> apiKeyVault.markInvalid(keyId, errorMsg)
                                                isBilling -> apiKeyVault.markNeedsBilling(keyId, errorMsg)
                                                isRateLimit -> apiKeyVault.markCooldown(keyId, retryAfterMs ?: 60_000L, errorMsg)
                                                !isZeroQuota -> apiKeyVault.recordFailure(keyId, errorMsg)
                                            }
                                        }
                                    )
                                }
                                val planMs = System.currentTimeMillis() - planStart

                                if (cloudRes.isSuccess) {
                                    val trace = cloudRes.getOrThrow()
                                    sentJsonForStep = trace.sentPromptJson
                                    rawJsonForStep = trace.rawReceivedJson
                                    keyUsedLabel = trace.keyLabelUsed ?: trace.plan.sourceEngine
                                    modelUsed = trace.usedModelId ?: ""
                                    logTimeline("PLAN", "Tier 3 $keyUsedLabel [$modelUsed] -> ${trace.plan.actions.size} steps", planMs)
                                    // Cache plan for 10 minutes so repeated invocation needs 0 cloud calls
                                    templatePlanner.cachePlan(workingNormalized, activePkg, trace.plan)
                                    trace.plan
                                } else {
                                    val cloudErr = cloudRes.exceptionOrNull()?.localizedMessage ?: "Cloud APIs failed"
                                    logTimeline("PLAN_ERR", cloudErr, planMs)
                                    val localPlan = if (liveSettings.useLocalLlmFallback) {
                                        runLocalFallbackPlan(workingNormalized, lastNodeTreeSnapshot, "Cloud failed")
                                    } else null

                                    if (localPlan != null) {
                                        sentJsonForStep = "Cloud failed ($cloudErr) -> Tier 2 LiteRT-LM"
                                        rawJsonForStep = localPlan.rawJson
                                        keyUsedLabel = "Local Fallback"
                                        modelUsed = liveSettings.localLlmPresetId
                                        localPlan
                                    } else {
                                        val isQuotaErr = cloudErr.contains("limit", true) ||
                                            cloudErr.contains("429", true) ||
                                            cloudErr.contains("quota", true)
                                        if (isQuotaErr) {
                                            val resetMs = llmLayerManager.quotaEngine.computeEarliestResetMs(apiKeyVault.keys.value)
                                            llmLayerManager.cloudQueue.enqueueRetryWhenReset(workingCommand, resetMs)
                                            spokenLimitOfflineAlready = true
                                            if (liveSettings.speakResponses) {
                                                ttsManager.speakAndAwait(
                                                    "Cloud limit reached boss, using offline mode",
                                                    liveSettings.ttsRate,
                                                    normResult.detectedLanguage
                                                )
                                            }
                                        }
                                        failureMessage = cloudErr
                                        break
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    analysis.recycleBitmapIfUnused()
                }

                // Allow 1 clarifying follow-up if planner returned a question with 0 actions
                if (plan.clarifyingQuestion.isNotBlank() && plan.actions.isEmpty() && clarificationRound == 0) {
                    val clarification = askClarificationVoice(plan.clarifyingQuestion, liveSettings, normResult.detectedLanguage)
                    if (!clarification.isNullOrBlank()) {
                        workingCommand = "$workingCommand ($clarification)"
                        workingNormalized = TanglishNormalizer.normalize(workingCommand).normalizedText
                        clarificationRound++
                        continue
                    } else {
                        failureMessage = "Cancelled while waiting for clarification."
                        break
                    }
                }

                engineUsed = plan.sourceEngine
                sentPrompts.add("Plan:\n$sentJsonForStep")
                rawPlans.add("Plan:\n$rawJsonForStep")
                finalReply = plan.spokenReply

                stateBus.update {
                    it.copy(
                        lastSentPromptJson = sentPrompts.joinToString("\n\n"),
                        lastRawJson = rawPlans.joinToString("\n\n"),
                        lastFilteredNodeTree = lastNodeTreeSnapshot,
                        lastEngineUsed = engineUsed,
                        lastKeyUsed = keyUsedLabel,
                        lastModelUsed = modelUsed,
                        usedScreenshotFallback = usedScreenshot,
                        screenAnalysisLayer = lastLayerLabel
                    )
                }

                if (plan.actions.size > 1 && finalReply.isNotBlank() && settings.speakResponses) {
                    ttsManager.speakAndAwait(finalReply, settings.ttsRate, normResult.detectedLanguage)
                }

                if (plan.actions.isNotEmpty()) {
                    stateBus.setPhase(
                        EnginePhase.EXECUTING,
                        "Executing ${plan.actions.size} step(s)..."
                    )
                    touchWatchdog(EnginePhase.EXECUTING)

                    for ((idx, plannedAction) in plan.actions.withIndex()) {
                        if (!currentCoroutineContext().isActive) break
                        awaitIfPaused()

                        val actionStart = System.currentTimeMillis()
                        val freshSnap = if (allResults.isNotEmpty() && JarvisAccessibilityService.instance != null &&
                            plannedAction.action !in setOf(JarvisActionType.WAIT, JarvisActionType.SPEAK)
                        ) {
                            SmartScreenAnalyser.analyseScreen(JarvisAccessibilityService.instance).let {
                                val snapCopy = it.snapshot
                                it.recycleBitmapIfUnused()
                                snapCopy
                            }
                        } else {
                            snapshot
                        }

                        val result = executePlannedActionWithSmartVerification(
                            plannedAction = plannedAction,
                            snapshot = freshSnap,
                            settings = liveSettings,
                            rawCommand = workingCommand,
                            detectedLang = normResult.detectedLanguage,
                            keyUsedLabel = keyUsedLabel,
                            modelUsed = modelUsed,
                            candidatesLogOut = candidatesSummaryList,
                            userChoiceLogOut = userChoicesList
                        )
                        val actionMs = System.currentTimeMillis() - actionStart
                        allResults.add(result)
                        logTimeline(
                            "ACT",
                            "${plannedAction.action.wireName}(${plannedAction.target}) -> ${if (result.success) "OK" else "FAIL"}: ${result.detail}",
                            actionMs
                        )
                        stepEntries.add(
                            TaskStepEntry(
                                stepNumber = idx + 1,
                                engine = engineUsed,
                                summary = "${plannedAction.action.wireName}: ${result.detail}",
                                succeeded = result.success,
                                layer = lastLayerLabel,
                                durationMs = actionMs
                            )
                        )
                        stateBus.update {
                            it.copy(
                                lastExecutions = allResults.toList(),
                                taskSteps = stepEntries.toList()
                            )
                        }

                        if (!result.success) {
                            if (result.detail.contains("Cancelled", true) ||
                                result.detail.contains("App Access Manager", true)
                            ) {
                                failureMessage = result.detail
                            }
                            break
                        }
                        delay(260L)
                    }
                }

                // Strictly ONE planning pass per command — NEVER re-call cloud on subsequent steps!
                break
            }
        } catch (ce: CancellationException) {
            failureMessage = "Task stopped by user."
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Execution pipeline error", e)
            failureMessage = e.localizedMessage ?: "Unexpected execution error"
        } finally {
            stateBus.update { it.copy(isTaskRunning = false, pendingDisambiguation = null) }
        }

        val durationMs = System.currentTimeMillis() - startTime
        val failedAction = allResults.lastOrNull()?.takeIf { !it.success }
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
                    lastKeyUsed = keyUsedLabel,
                    lastModelUsed = modelUsed,
                    usedScreenshotFallback = usedScreenshot
                )
            }
            if (settings.speakResponses && !spokenLimitOfflineAlready) {
                stateBus.setPhase(EnginePhase.SPEAKING_RESULT, finalError)
                ttsManager.speakAndAwait(finalError, settings.ttsRate, normResult.detectedLanguage)
            }
        } else {
            val infoDetail = allResults.lastOrNull()?.takeIf {
                it.action.action in setOf(JarvisActionType.DEVICE_STATUS, JarvisActionType.RECALL_NOTES, JarvisActionType.READ_SCREEN, JarvisActionType.SPEAK)
            }?.detail
            val spokenDone = when {
                !infoDetail.isNullOrBlank() -> "$infoDetail. Done boss."
                allResults.isEmpty() && finalReply.isNotBlank() -> "$finalReply. Done boss."
                finalReply.isNotBlank() && finalReply.length <= 45 -> if (finalReply.contains("done", true)) finalReply else "Done boss."
                else -> "Done boss."
            }

            stateBus.update {
                it.copy(
                    isTaskRunning = false,
                    lastSpokenReply = spokenDone,
                    lastError = null,
                    lastEngineUsed = engineUsed,
                    lastKeyUsed = keyUsedLabel,
                    lastModelUsed = modelUsed,
                    lastExecutions = allResults.toList(),
                    taskSteps = stepEntries.toList(),
                    usedScreenshotFallback = usedScreenshot,
                    statusDetail = spokenDone
                )
            }
            if (settings.speakResponses) {
                stateBus.setPhase(EnginePhase.SPEAKING_RESULT, spokenDone)
                ttsManager.speakAndAwait(spokenDone, settings.ttsRate, normResult.detectedLanguage)
            }
        }

        historyRepo.record(
            CommandLogEntity(
                commandText = command,
                rawRecognizedText = command,
                detectedLanguage = normResult.detectedLanguage,
                normalizedText = normResult.normalizedText,
                activePackage = activePkg,
                filteredNodeTree = lastNodeTreeSnapshot,
                sentPromptJson = sentPrompts.joinToString("\n\n"),
                planJson = rawPlans.joinToString("\n\n"),
                actionsJson = rawPlans.joinToString("\n\n"),
                stepResultsText = stepEntries.joinToString("\n") {
                    "Step ${it.stepNumber} [${it.engine}]: ${if (it.succeeded) "OK" else "FAIL"} - ${it.summary}"
                },
                stepTimelineText = timeline.joinToString("\n"),
                engineUsed = engineUsed,
                keyUsedLabel = keyUsedLabel,
                modelUsed = modelUsed,
                candidatesSummary = candidatesSummaryList.joinToString(" | "),
                userChoice = userChoicesList.joinToString(" | "),
                spokenReply = finalError ?: stateBus.state.value.lastSpokenReply,
                succeeded = succeeded,
                durationMs = durationMs,
                usedScreenshot = usedScreenshot,
                errorMessage = finalError
            )
        )
        return succeeded
    }

    private suspend fun runLocalFallbackPlan(
        command: String,
        screenPrompt: String,
        reasonPrefix: String
    ): JarvisLlmPlan? {
        val localPath = localLlmEngine.resolveBestInstalledModelPath(prefsRepo.settings.first().localLlmModelPath)
            ?: return null
        stateBus.setPhase(EnginePhase.PLANNING, "$reasonPrefix • Using LiteRT-LM...")
        return localLlmEngine.planCommand(
            modelPath = localPath,
            command = command,
            screenPrompt = screenPrompt,
            installedAppsHint = appRepo.getTopAppHints(25)
        ).getOrNull()
    }

    private suspend fun awaitIfPaused() {
        val gate = pauseGateDeferred ?: return
        gate.await()
    }

    private suspend fun executePlannedActionWithSmartVerification(
        plannedAction: JarvisPlannedAction,
        snapshot: ScreenSnapshot,
        settings: JarvisSettings,
        rawCommand: String,
        detectedLang: String,
        keyUsedLabel: String,
        modelUsed: String,
        candidatesLogOut: MutableList<String>,
        userChoiceLogOut: MutableList<String>
    ): ActionExecutionResult {
        if (plannedAction.action == JarvisActionType.SPEAK) {
            val msg = plannedAction.text.ifBlank { plannedAction.target }
            if (msg.isNotBlank() && settings.speakResponses) {
                ttsManager.speakAndAwait(msg, settings.ttsRate, detectedLang)
            }
            return ActionExecutionResult(plannedAction, true, msg)
        }

        // 1) App Disambiguation when opening ambiguous apps
        if (plannedAction.action == JarvisActionType.OPEN_APP) {
            val appQuery = plannedAction.target.ifBlank { plannedAction.text }.trim()
            val appCands = appRepo.findCandidatePackages(appQuery, limit = 5)
            if (appCands.size > 1) {
                val remembered = choiceMemoryRepo.findRememberedChoice(appQuery, "app")
                val top = appCands[0]
                val second = appCands[1]
                val strongLead = settings.skipAskStrongMatch &&
                    top.confidence > 0.85f &&
                    (top.confidence - second.confidence) >= 0.14f

                val picked = when {
                    remembered != null -> {
                        appCands.firstOrNull { it.label.equals(remembered.chosenLabel, true) } ?: top
                    }
                    strongLead -> top
                    else -> {
                        val options = appCands.mapIndexed { idx, a ->
                            DisambiguationOption(idx + 1, a.label, a.packageName, payload = a.packageName)
                        }
                        candidatesLogOut.add("App[$appQuery]: ${options.joinToString { "${it.index}.${it.label}" }}")
                        val chosenOpt = askNumberedChoice(
                            kind = DisambiguationKind.APP,
                            query = appQuery,
                            options = options,
                            settings = settings,
                            lang = detectedLang
                        ) ?: return ActionExecutionResult(plannedAction, false, "Cancelled app selection.")
                        userChoiceLogOut.add(chosenOpt.label)
                        choiceMemoryRepo.rememberChoice(appQuery, "app", chosenOpt.label, chosenOpt.detail)
                        appCands.first { it.packageName == chosenOpt.payload }
                    }
                }
                val prevPkg = snapshot.packageName
                val (ok, msg) = appRepo.launchExactPackage(picked.packageName, picked.label)
                if (ok) {
                    JarvisAccessibilityService.instance?.awaitWindowChange(picked.packageName, prevPkg, 3000L)
                }
                return ActionExecutionResult(plannedAction, ok, msg)
            }
        }

        // 2) Contact resolution + voice disambiguation for calls & SMS
        var resolvedContact: ContactMatch? = null
        if (plannedAction.action in setOf(JarvisActionType.CALL, JarvisActionType.SEND_SMS) &&
            plannedAction.target.isNotBlank()
        ) {
            when (val res = contactRepo.resolveContact(plannedAction.target)) {
                is ContactResolution.Exact -> resolvedContact = res.match
                is ContactResolution.Ambiguous -> {
                    val cands = res.candidates
                    val remembered = choiceMemoryRepo.findRememberedChoice(plannedAction.target, "contact")
                    val top = cands[0]
                    val second = cands.getOrNull(1)
                    val strongLead = settings.skipAskStrongMatch &&
                        top.confidence > 0.85f &&
                        (second == null || (top.confidence - second.confidence) >= 0.14f)

                    resolvedContact = when {
                        remembered != null -> cands.firstOrNull { it.displayName.equals(remembered.chosenLabel, true) }
                        strongLead -> top
                        else -> null
                    }

                    if (resolvedContact == null) {
                        val options = cands.take(5).mapIndexed { idx, c ->
                            DisambiguationOption(idx + 1, c.displayName, c.phoneNumber, payload = c.phoneNumber)
                        }
                        candidatesLogOut.add("Contact[${plannedAction.target}]: ${options.joinToString { "${it.index}.${it.label}" }}")
                        val chosenOpt = askNumberedChoice(
                            kind = DisambiguationKind.CONTACT,
                            query = plannedAction.target,
                            options = options,
                            settings = settings,
                            lang = detectedLang
                        ) ?: return ActionExecutionResult(
                            plannedAction,
                            false,
                            "Cancelled selecting contact for \"${plannedAction.target}\"."
                        )
                        userChoiceLogOut.add(chosenOpt.label)
                        choiceMemoryRepo.rememberChoice(plannedAction.target, "contact", chosenOpt.label, chosenOpt.detail)
                        resolvedContact = cands.firstOrNull { it.phoneNumber == chosenOpt.payload }
                    }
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

        // 3) Safety confirmation check ("Should I send this?" / "Anuppattuma boss?")
        val isContactTrusted = resolvedContact?.isTrusted == true
        val isAppTrusted = appRepo.isPackageTrusted(snapshot.packageName)
        val trustedBypass = settings.skipConfirmForTrusted && (isContactTrusted || isAppTrusted)

        if (settings.confirmSensitiveActions && !trustedBypass) {
            val confirmPrompt = buildConfirmationPrompt(plannedAction, resolvedContact, snapshot, rawCommand, detectedLang)
            if (confirmPrompt != null) {
                val approved = askVoiceConfirmation(confirmPrompt, settings, detectedLang)
                if (!approved) {
                    return ActionExecutionResult(plannedAction, false, "Cancelled by user during confirmation.")
                }
            }
        }

        // 4) Smart Screen Analyser fuzzy tap (strictly 0 cloud calls) + post-click hash verification + AppUiKnowledge save
        val accessibility = JarvisAccessibilityService.instance
        if (accessibility != null && plannedAction.action in setOf(JarvisActionType.TAP_TEXT, JarvisActionType.CLICK)) {
            val targetStr = plannedAction.target.ifBlank { plannedAction.text }
            val match = SmartScreenAnalyser.findTarget(targetStr, snapshot)
            if (match != null) {
                stateBus.updateLiveAnalysis(
                    SmartScreenAnalyser.buildLiveTelemetry(
                        analysis = com.example.ai.ScreenAnalysisResult(snapshot, if (snapshot.ocrFallbackUsed) 2 else 1, "Screen Match"),
                        queryTarget = targetStr,
                        match = match,
                        keyUsedLabel = keyUsedLabel,
                        modelUsed = modelUsed
                    )
                )

                var chosenCandidates = match.candidates
                if (match.candidates.size >= 2 &&
                    !(settings.skipAskStrongMatch && match.confidence > 0.85f && (match.candidates[0].confidence - match.candidates[1].confidence) >= 0.14f)
                ) {
                    val options = match.candidates.take(5).mapIndexed { idx, c ->
                        DisambiguationOption(idx + 1, c.label, "${c.source} (${c.x},${c.y})", c.x, c.y)
                    }
                    candidatesLogOut.add("UI[$targetStr]: ${options.joinToString { "${it.index}.${it.label}" }}")
                    val chosen = askNumberedChoice(
                        kind = DisambiguationKind.SCREEN_ELEMENT,
                        query = targetStr,
                        options = options,
                        settings = settings,
                        lang = detectedLang
                    ) ?: return ActionExecutionResult(plannedAction, false, "Cancelled element selection.")
                    userChoiceLogOut.add(chosen.label)
                    chosenCandidates = listOf(match.candidates[chosen.index - 1])
                }

                // Post-click screen hash verification locally (0 cloud calls)
                val hashBefore = snapshot.treeHash
                for (cand in chosenCandidates.take(3)) {
                    val tapped = accessibility.tapAtCoordinates(cand.x, cand.y)
                    if (!tapped) continue
                    delay(420L)
                    val afterSnap = accessibility.captureCompactScreen()
                    if (afterSnap.treeHash != hashBefore || afterSnap.packageName != snapshot.packageName) {
                        appUiKnowledgeRepo.recordCoordinateHit(
                            packageName = snapshot.packageName,
                            featureKey = "tap_${targetStr.lowercase(Locale.US).take(24)}",
                            targetLabel = cand.label,
                            viewId = cand.viewId.orEmpty(),
                            centerX = cand.x,
                            centerY = cand.y,
                            layoutHint = cand.source
                        )
                        return ActionExecutionResult(
                            plannedAction,
                            true,
                            "Tapped \"${cand.label}\" (${(cand.confidence * 100).toInt()}%) -> screen updated"
                        )
                    }
                }
            }
        }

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

    private suspend fun askNumberedChoice(
        kind: DisambiguationKind,
        query: String,
        options: List<DisambiguationOption>,
        settings: JarvisSettings,
        lang: String
    ): DisambiguationOption? {
        var pageOffset = 0
        while (pageOffset < options.size) {
            val slice = options.drop(pageOffset).take(3)
            val labelsSpeech = slice.mapIndexed { i, opt ->
                val ord = when (i) {
                    0 -> "First"
                    1 -> "Second"
                    else -> "Third"
                }
                val suffix = if (opt.detail.isNotBlank() && kind == DisambiguationKind.CONTACT) " (${opt.detail.takeLast(4)})" else ""
                "$ord: ${opt.label}$suffix"
            }.joinToString(". ")

            val spokenPrompt = if (lang == "ta" || lang == "tanglish") {
                "Boss, $query-ku ${options.size} match irukku. $labelsSpeech. Edhu venum?"
            } else {
                "Boss, I found ${options.size} matches for $query. $labelsSpeech. Which one?"
            }

            stateBus.update {
                it.copy(
                    phase = EnginePhase.ASKING_CHOICE,
                    statusDetail = spokenPrompt,
                    pendingDisambiguation = PendingDisambiguationState(
                        kind = kind,
                        queryText = query,
                        prompt = spokenPrompt,
                        options = slice
                    )
                )
            }
            touchWatchdog(EnginePhase.ASKING_CHOICE)

            if (settings.speakResponses) {
                ttsManager.speakAndAwait(spokenPrompt, settings.ttsRate, lang)
            }

            val uiDeferred = CompletableDeferred<Int?>()
            pendingUiChoiceDeferred = uiDeferred

            stateBus.setPhase(EnginePhase.LISTENING_CHOICE, "Say First / 1..${slice.size} / Cancel...")
            touchWatchdog(EnginePhase.LISTENING_CHOICE)

            // Wait for either voice reply or direct UI tap
            val voiceJob = coordinatorScope.launch {
                val res = speechListener.listenOnce(
                    preferOffline = settings.preferOfflineSpeech,
                    languageMode = settings.voiceLanguageMode,
                    timeoutMs = 8_000L,
                    onRmsLevel = { stateBus.setAudioLevel(it) }
                ).getOrNull()?.trim().orEmpty()

                if (!uiDeferred.isCompleted) {
                    if (res.isEmpty()) {
                        uiDeferred.complete(-99)
                    } else {
                        when (val parsed = TanglishNormalizer.parseChoiceUtterance(res, slice.map { it.label })) {
                            is ChoiceReply.Cancel -> uiDeferred.complete(null)
                            is ChoiceReply.PickIndex -> uiDeferred.complete(parsed.zeroBasedIndex)
                            is ChoiceReply.PickLast -> uiDeferred.complete(slice.lastIndex)
                            is ChoiceReply.NextPage -> uiDeferred.complete(-2)
                            is ChoiceReply.PrevPage -> uiDeferred.complete(-3)
                            is ChoiceReply.Repeat -> uiDeferred.complete(-4)
                            is ChoiceReply.TextMatch -> {
                                val foundIdx = slice.indexOfFirst {
                                    it.label.contains(parsed.query, true) || parsed.query.contains(it.label, true)
                                }
                                uiDeferred.complete(if (foundIdx >= 0) foundIdx else 0)
                            }
                        }
                    }
                }
            }

            val resultCode = uiDeferred.await()
            voiceJob.cancel()
            pendingUiChoiceDeferred = null
            stateBus.update { it.copy(pendingDisambiguation = null) }

            when (resultCode) {
                null -> return null
                -2 -> {
                    if (pageOffset + 3 < options.size) pageOffset += 3
                }
                -3 -> {
                    pageOffset = (pageOffset - 3).coerceAtLeast(0)
                }
                -4 -> { /* repeat current page */ }
                -99 -> return null
                else -> {
                    return slice.getOrNull(resultCode)
                }
            }
        }
        return null
    }

    private suspend fun askClarificationVoice(
        question: String,
        settings: JarvisSettings,
        lang: String
    ): String? {
        stateBus.setPhase(EnginePhase.ASKING_CHOICE, question)
        touchWatchdog(EnginePhase.ASKING_CHOICE)
        if (settings.speakResponses) {
            ttsManager.speakAndAwait(question, settings.ttsRate, lang)
        }
        stateBus.setPhase(EnginePhase.LISTENING_CHOICE, "Listening for clarification...")
        touchWatchdog(EnginePhase.LISTENING_CHOICE)
        val heard = speechListener.listenOnce(
            preferOffline = settings.preferOfflineSpeech,
            languageMode = settings.voiceLanguageMode,
            timeoutMs = 8_000L,
            onRmsLevel = { stateBus.setAudioLevel(it) }
        ).getOrNull()?.trim()
        if (heard.isNullOrBlank()) return null
        if (TanglishNormalizer.parseBargeInCommand(heard) in setOf(BargeInCommand.STOP, BargeInCommand.CANCEL)) {
            return null
        }
        return heard
    }

    private fun buildConfirmationPrompt(
        action: JarvisPlannedAction,
        contact: ContactMatch?,
        snapshot: ScreenSnapshot,
        rawCommand: String,
        lang: String
    ): String? {
        val who = contact?.displayName ?: action.target.ifBlank { "them" }
        val isTa = (lang == "ta" || lang == "tanglish")
        return when (action.action) {
            JarvisActionType.SEND_SMS ->
                if (isTa) "$who-ku indha message anuppattuma boss?" else "Should I send this message to $who?"
            JarvisActionType.CALL ->
                if (isTa) "$who-ku call pannattuma boss?" else "Should I call $who?"
            JarvisActionType.CONFIRM ->
                if (isTa) "Idha send pannattuma boss?" else "Should I send this?"
            JarvisActionType.CLICK, JarvisActionType.TAP_TEXT, JarvisActionType.LONG_CLICK -> {
                val label = snapshot.elements.firstOrNull {
                    "#${it.id}" == action.target.trim() || it.label.equals(action.target.trim(), true)
                }?.label ?: action.target
                val combined = "$label $rawCommand".lowercase()
                val sensitiveRegex = Regex("\\b(send|post|buy|purchase|pay|checkout|place order|confirm order|delete|remove|uninstall|erase)\\b")
                if (sensitiveRegex.containsMatchIn(combined)) {
                    if (isTa) "\"$label\" anuppattuma / proceed pannattuma boss?" else "Should I proceed with \"$label\"?"
                } else {
                    null
                }
            }
            else -> null
        }
    }

    private suspend fun askVoiceConfirmation(prompt: String, settings: JarvisSettings, lang: String): Boolean {
        stateBus.setPhase(EnginePhase.ASKING_CHOICE, prompt)
        touchWatchdog(EnginePhase.ASKING_CHOICE)
        if (settings.speakResponses) {
            ttsManager.speakAndAwait(prompt, settings.ttsRate, lang)
        }
        stateBus.setPhase(EnginePhase.LISTENING_CHOICE, "Say Yes/Aama or No/Vendam...")
        touchWatchdog(EnginePhase.LISTENING_CHOICE)
        val reply = speechListener.listenOnce(
            preferOffline = settings.preferOfflineSpeech,
            languageMode = settings.voiceLanguageMode,
            timeoutMs = 7_000L,
            onRmsLevel = { stateBus.setAudioLevel(it) }
        ).getOrNull()?.trim().orEmpty()

        return TanglishNormalizer.parseConfirmation(reply) == true
    }

    private fun restoreIdlePhase(settings: JarvisSettings) {
        val running = stateBus.state.value.serviceRunning
        stateBus.update {
            it.copy(
                phase = if (running) EnginePhase.IDLE_WAKEWORD else EnginePhase.STANDBY,
                statusDetail = if (running) "${settings.listeningMode.title} Mode • Listening for \"Hey Jarvis\"" else "Wake engine paused",
                pendingDisambiguation = null,
                micAudioLevel = 0f
            )
        }
    }
}
