package com.example.ui

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.JarvisApplication
import com.example.accessibility.JarvisAccessibilityService
import com.example.ai.EndpointErrorReport
import com.example.ai.KeyDetectionOutcome
import com.example.ai.LocalLlmStatus
import com.example.ai.LocalModelPreset
import com.example.ai.ProviderProbeResult
import com.example.data.local.AppPackageEntity
import com.example.data.local.CommandLogEntity
import com.example.data.local.ContactAliasEntity
import com.example.data.prefs.AiProvider
import com.example.data.prefs.ApiKeyEntry
import com.example.data.prefs.ApiKeyVault
import com.example.data.prefs.AuthStyle
import com.example.data.prefs.JarvisSettings
import com.example.data.prefs.KeyTier
import com.example.data.prefs.ListeningMode
import com.example.service.JarvisForegroundService
import com.example.state.JarvisLiveState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SystemReadiness(
    val hasMicPermission: Boolean = false,
    val hasNotificationPermission: Boolean = true,
    val hasPhonePermissions: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val hasOverlayPermission: Boolean = false,
    val isBatteryOptimizationIgnored: Boolean = false,
    val canWriteSettings: Boolean = false,
    val hasDndPolicyAccess: Boolean = false
) {
    val coreOnboardingComplete: Boolean
        get() = hasMicPermission &&
            hasNotificationPermission &&
            accessibilityEnabled &&
            hasOverlayPermission &&
            isBatteryOptimizationIgnored
}

class JarvisViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as JarvisApplication

    val liveState: StateFlow<JarvisLiveState> = app.stateBus.state

    val settings: StateFlow<JarvisSettings> = app.prefsRepo.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), JarvisSettings())

    val cachedApps: StateFlow<List<AppPackageEntity>> = app.appPackageRepo.cachedApps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val commandLogs: StateFlow<List<CommandLogEntity>> = app.historyRepo.recentLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val contactAliases: StateFlow<List<ContactAliasEntity>> = app.contactRepo.aliases
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val apiKeys: StateFlow<List<ApiKeyEntry>> = app.apiKeyVault.keys
    val activeKeyId: StateFlow<String?> = app.apiKeyVault.activeKeyId

    val localLlmStatus: StateFlow<LocalLlmStatus> = app.localLlmEngine.status
    val localModelPresets: List<LocalModelPreset> = app.localLlmEngine.getPresets()

    private val _installedLocalModels = MutableStateFlow<List<File>>(emptyList())
    val installedLocalModels: StateFlow<List<File>> = _installedLocalModels.asStateFlow()

    private val _readiness = MutableStateFlow(SystemReadiness())
    val readiness: StateFlow<SystemReadiness> = _readiness.asStateFlow()

    private val _indexBanner = MutableStateFlow<String?>(null)
    val indexBanner: StateFlow<String?> = _indexBanner.asStateFlow()

    private val _apiKeyStatus = MutableStateFlow<Pair<Boolean, String>?>(null)
    val apiKeyStatus: StateFlow<Pair<Boolean, String>?> = _apiKeyStatus.asStateFlow()

    private val _isVerifyingKey = MutableStateFlow(false)
    val isVerifyingKey: StateFlow<Boolean> = _isVerifyingKey.asStateFlow()

    private val _probeProgress = MutableStateFlow<List<ProviderProbeResult>>(emptyList())
    val probeProgress: StateFlow<List<ProviderProbeResult>> = _probeProgress.asStateFlow()

    private val _showUnknownPrefixNotice = MutableStateFlow(false)
    val showUnknownPrefixNotice: StateFlow<Boolean> = _showUnknownPrefixNotice.asStateFlow()

    private val _manualSetupReport = MutableStateFlow<EndpointErrorReport?>(null)
    val manualSetupReport: StateFlow<EndpointErrorReport?> = _manualSetupReport.asStateFlow()

    data class PendingUnknownKeyDraft(
        val existingId: String?,
        val label: String,
        val apiKey: String,
        val tierOverride: KeyTier?,
        val preferredModel: String
    )

    private var pendingUnknownKeyDraft: PendingUnknownKeyDraft? = null

    private val _localLlmMessage = MutableStateFlow<Pair<Boolean, String>?>(null)
    val localLlmMessage: StateFlow<Pair<Boolean, String>?> = _localLlmMessage.asStateFlow()

    init {
        viewModelScope.launch {
            app.appPackageRepo.ensureIndexed()
            val s = app.prefsRepo.settings.first()
            if (s.customGeminiApiKey.isNotBlank()) {
                app.apiKeyVault.migrateLegacyKeyIfNeeded(
                    legacyKey = s.customGeminiApiKey,
                    legacyProvider = s.aiProvider,
                    legacyModel = s.customModelId,
                    legacyBaseUrl = s.customBaseUrl
                )
            }
            refreshInstalledLocalModels()
        }
        refreshReadiness()
    }

    fun refreshReadiness() {
        val ctx = app.applicationContext
        val mic = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val callOk = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
        val contactsOk = ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        val a11y = isAccessibilityEnabled(ctx) || JarvisAccessibilityService.instance != null
        val overlayOk = Settings.canDrawOverlays(ctx)
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryIgnored = pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true
        val writeSettings = Settings.System.canWrite(ctx)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val dndAccess = nm?.isNotificationPolicyAccessGranted == true

        app.stateBus.setAccessibilityConnected(a11y)
        _readiness.value = SystemReadiness(
            hasMicPermission = mic,
            hasNotificationPermission = notif,
            hasPhonePermissions = callOk && contactsOk,
            accessibilityEnabled = a11y,
            hasOverlayPermission = overlayOk,
            isBatteryOptimizationIgnored = batteryIgnored,
            canWriteSettings = writeSettings,
            hasDndPolicyAccess = dndAccess
        )
    }

    fun refreshInstalledLocalModels() {
        _installedLocalModels.value = app.localLlmEngine.listInstalledModelFiles()
    }

    fun toggleWakeService() {
        refreshReadiness()
        if (!readiness.value.hasMicPermission) return
        if (liveState.value.serviceRunning) {
            JarvisForegroundService.stop(app)
        } else {
            JarvisForegroundService.start(app)
        }
    }

    fun triggerVoiceCommand() {
        viewModelScope.launch {
            app.commandCoordinator.handleManualVoiceCommand()
        }
    }

    fun submitTextCommand(command: String) {
        viewModelScope.launch {
            app.commandCoordinator.handleTextCommand(command)
        }
    }

    fun stopCurrentTask() {
        app.commandCoordinator.stopCurrentTask()
    }

    fun captureScreenNow() {
        val service = JarvisAccessibilityService.instance
        if (service != null) {
            service.captureCompactScreen()
        } else {
            _indexBanner.value = "Enable Jarvis Accessibility Service first to inspect screen nodes."
        }
    }

    fun refreshAppIndex() {
        viewModelScope.launch {
            val count = app.appPackageRepo.refreshAppIndex()
            _indexBanner.value = "Indexed $count launchable apps (banking/UPI apps defaulted OFF)."
        }
    }

    fun setAppAllowed(packageName: String, allowed: Boolean) {
        viewModelScope.launch {
            app.appPackageRepo.setAppAllowed(packageName, allowed)
        }
    }

    fun setAppTrusted(packageName: String, trusted: Boolean) {
        viewModelScope.launch {
            app.appPackageRepo.setAppTrusted(packageName, trusted)
        }
    }

    fun upsertContactAlias(
        alias: String,
        displayName: String,
        phoneNumber: String,
        isTrusted: Boolean,
        existingId: Long = 0L
    ) {
        viewModelScope.launch {
            app.contactRepo.upsertAlias(alias, displayName, phoneNumber, isTrusted, existingId)
        }
    }

    fun setContactAliasTrusted(id: Long, trusted: Boolean) {
        viewModelScope.launch {
            app.contactRepo.setAliasTrusted(id, trusted)
        }
    }

    fun deleteContactAlias(id: Long) {
        viewModelScope.launch {
            app.contactRepo.deleteAlias(id)
        }
    }

    fun clearBanner() {
        _indexBanner.value = null
    }

    fun clearHistory() {
        viewModelScope.launch {
            app.historyRepo.clearAll()
        }
    }

    fun submitPastedKeyForDetection(
        existingId: String?,
        label: String,
        providerOverride: AiProvider,
        apiKey: String,
        baseUrlOverride: String,
        authStyleOverride: AuthStyle?,
        tierOverride: KeyTier?,
        preferredModel: String = ""
    ) {
        val trimmedKey = apiKey.trim()
        val trimmedUrl = baseUrlOverride.trim()
        if (trimmedKey.isEmpty()) {
            _apiKeyStatus.value = false to "Paste an API key first."
            return
        }

        _manualSetupReport.value = null
        _probeProgress.value = emptyList()
        _apiKeyStatus.value = null

        val prefixMatch = ApiKeyVault.matchPrefixPreset(trimmedKey)

        // Part 1 Rule 2b: Unknown prefix with no explicit override -> check one-time notice then probe FREE presets
        if (providerOverride == AiProvider.AUTO && prefixMatch == null && trimmedUrl.isBlank()) {
            if (!settings.value.unknownPrefixNoticeAccepted) {
                pendingUnknownKeyDraft = PendingUnknownKeyDraft(
                    existingId = existingId,
                    label = label,
                    apiKey = trimmedKey,
                    tierOverride = tierOverride,
                    preferredModel = preferredModel
                )
                _showUnknownPrefixNotice.value = true
                return
            }
            runUnknownPrefixProbe(existingId, label, trimmedKey, tierOverride, preferredModel)
            return
        }

        // Part 1 Rule 2a: Prefix matches a known preset OR explicit provider/custom URL selected -> test ONLY that provider
        val targetProvider = if (providerOverride != AiProvider.AUTO) {
            providerOverride
        } else {
            prefixMatch ?: AiProvider.CUSTOM
        }
        val effectiveBaseUrl = trimmedUrl.ifBlank { targetProvider.defaultBaseUrl }
        val effectiveAuth = authStyleOverride ?: targetProvider.defaultAuthStyle
        val effectiveTier = tierOverride ?: targetProvider.defaultTier

        viewModelScope.launch {
            _isVerifyingKey.value = true
            val outcome = app.llmPlanner.testSinglePresetOrCustom(
                provider = targetProvider,
                apiKey = trimmedKey,
                baseUrlOverride = effectiveBaseUrl,
                authStyle = effectiveAuth,
                preferredModel = preferredModel
            )
            _isVerifyingKey.value = false
            handleDetectionOutcome(
                outcome = outcome,
                existingId = existingId,
                label = label,
                apiKey = trimmedKey,
                tierOverride = effectiveTier
            )
        }
    }

    fun confirmUnknownPrefixProbe() {
        val draft = pendingUnknownKeyDraft ?: return
        pendingUnknownKeyDraft = null
        _showUnknownPrefixNotice.value = false
        viewModelScope.launch {
            app.prefsRepo.setUnknownPrefixNoticeAccepted(true)
            runUnknownPrefixProbe(
                existingId = draft.existingId,
                label = draft.label,
                apiKey = draft.apiKey,
                tierOverride = draft.tierOverride,
                preferredModel = draft.preferredModel
            )
        }
    }

    fun dismissUnknownPrefixNotice() {
        pendingUnknownKeyDraft = null
        _showUnknownPrefixNotice.value = false
    }

    private fun runUnknownPrefixProbe(
        existingId: String?,
        label: String,
        apiKey: String,
        tierOverride: KeyTier?,
        preferredModel: String
    ) {
        viewModelScope.launch {
            _isVerifyingKey.value = true
            val outcome = app.llmPlanner.probeUnknownKeyAcrossFreePresets(
                apiKey = apiKey,
                onProgress = { list -> _probeProgress.value = list }
            )
            _isVerifyingKey.value = false
            handleDetectionOutcome(
                outcome = outcome,
                existingId = existingId,
                label = label,
                apiKey = apiKey,
                tierOverride = tierOverride
            )
        }
    }

    fun testManualEndpoint(
        existingId: String?,
        label: String,
        apiKey: String,
        baseUrl: String,
        authStyle: AuthStyle,
        tier: KeyTier,
        optionalModel: String
    ) {
        val trimmedKey = apiKey.trim()
        val trimmedUrl = baseUrl.trim()
        if (trimmedKey.isEmpty()) {
            _apiKeyStatus.value = false to "Paste an API key first."
            return
        }
        if (trimmedUrl.isEmpty()) {
            _apiKeyStatus.value = false to "Enter a Base URL (e.g. https://api.example.com/v1)."
            return
        }
        _manualSetupReport.value = null
        _apiKeyStatus.value = null
        viewModelScope.launch {
            _isVerifyingKey.value = true
            val outcome = app.llmPlanner.testSinglePresetOrCustom(
                provider = AiProvider.CUSTOM,
                apiKey = trimmedKey,
                baseUrlOverride = trimmedUrl,
                authStyle = authStyle,
                preferredModel = optionalModel
            )
            _isVerifyingKey.value = false
            handleDetectionOutcome(
                outcome = outcome,
                existingId = existingId,
                label = label,
                apiKey = trimmedKey,
                tierOverride = tier
            )
        }
    }

    private suspend fun handleDetectionOutcome(
        outcome: KeyDetectionOutcome,
        existingId: String?,
        label: String,
        apiKey: String,
        tierOverride: KeyTier?
    ) {
        when (outcome) {
            is KeyDetectionOutcome.Verified -> {
                val res = outcome.fetchResult
                val finalTier = tierOverride ?: res.provider.defaultTier
                val entry = app.apiKeyVault.addOrUpdateKey(
                    ApiKeyEntry(
                        id = existingId ?: java.util.UUID.randomUUID().toString(),
                        label = label.trim().ifBlank { "${res.provider.label} Key" },
                        provider = res.provider,
                        apiKey = apiKey,
                        selectedModel = res.fastModel,
                        customBaseUrl = res.baseUrl,
                        authStyle = res.authStyle,
                        tier = finalTier,
                        availableModels = res.models,
                        modelCapabilities = res.capabilities,
                        enabled = true
                    ),
                    makeActive = true
                )
                app.apiKeyVault.updateModelsForKey(entry.id, res.models, res.fastModel, res.capabilities)
                app.prefsRepo.setAiConfig(res.provider, apiKey, res.fastModel, res.baseUrl)
                _probeProgress.value = outcome.probeResults
                _manualSetupReport.value = null
                val paidTag = if (finalTier == KeyTier.PAID) " (PAID tier — used only if Allow paid APIs is ON)" else ""
                _apiKeyStatus.value = true to "${res.provider.label} verified (${res.models.size} models). Selected: ${res.fastModel}$paidTag"
            }

            is KeyDetectionOutcome.SingleProviderFailed -> {
                _manualSetupReport.value = outcome.report
                val codeTxt = outcome.report.httpStatus?.let { "HTTP $it" } ?: "Network/Error"
                _apiKeyStatus.value = false to "${outcome.report.provider.label} ($codeTxt) at ${outcome.report.endpointUrl}: ${outcome.report.maskedErrorBody}"
            }

            is KeyDetectionOutcome.AllPresetsFailed -> {
                _probeProgress.value = outcome.probeResults
                _manualSetupReport.value = outcome.lastReport
                _apiKeyStatus.value = false to "All free preset providers failed. Use Manual Setup below and check the base URL in your provider's docs."
            }
        }
    }

    fun refreshModelsForKey(entry: ApiKeyEntry) {
        viewModelScope.launch {
            _isVerifyingKey.value = true
            _apiKeyStatus.value = null
            val res = app.llmPlanner.fetchAvailableModelsDetailed(
                provider = entry.provider,
                apiKey = entry.apiKey,
                customBaseUrl = entry.resolvedBaseUrl(),
                authStyle = entry.authStyle,
                preferredModel = entry.selectedModel
            )
            _isVerifyingKey.value = false
            res.fold(
                onSuccess = { fetched ->
                    app.apiKeyVault.updateModelsForKey(entry.id, fetched.models, fetched.fastModel, fetched.capabilities)
                    _apiKeyStatus.value = true to "Loaded ${fetched.models.size} working models for ${entry.label}. Active: ${fetched.fastModel}"
                },
                onFailure = { err ->
                    val realMsg = ApiKeyVault.maskKeyInText(err.localizedMessage ?: "Failed to fetch models.", entry.apiKey)
                    app.apiKeyVault.recordKeyError(entry.id, realMsg)
                    _apiKeyStatus.value = false to realMsg
                }
            )
        }
    }

    fun testSavedKey(entry: ApiKeyEntry) {
        submitPastedKeyForDetection(
            existingId = entry.id,
            label = entry.label,
            providerOverride = entry.provider,
            apiKey = entry.apiKey,
            baseUrlOverride = entry.resolvedBaseUrl(),
            authStyleOverride = entry.authStyle,
            tierOverride = entry.tier,
            preferredModel = entry.selectedModel
        )
    }

    fun selectActiveApiKey(id: String) {
        app.apiKeyVault.setActiveKey(id)
    }

    fun selectModelForKey(id: String, modelId: String) {
        app.apiKeyVault.updateSelectedModel(id, modelId)
        val entry = apiKeys.value.firstOrNull { it.id == id }
        if (entry != null && activeKeyId.value == id) {
            viewModelScope.launch {
                app.prefsRepo.setAiConfig(entry.provider, entry.apiKey, modelId, entry.customBaseUrl)
            }
        }
    }

    fun toggleKeyEnabled(id: String, enabled: Boolean) {
        app.apiKeyVault.toggleKeyEnabled(id, enabled)
    }

    fun updateKeyTier(id: String, tier: KeyTier) {
        app.apiKeyVault.updateKeyTier(id, tier)
    }

    fun moveKeyPriority(id: String, delta: Int) {
        val current = apiKeys.value.firstOrNull { it.id == id } ?: return
        app.apiKeyVault.updateKeyPriority(id, (current.priority + delta).coerceIn(1, 99))
    }

    fun clearKeyStatusFlags(id: String) {
        app.apiKeyVault.clearStatusFlags(id)
    }

    fun deleteApiKey(id: String) {
        app.apiKeyVault.deleteKey(id)
        if (app.apiKeyVault.keys.value.isEmpty()) {
            viewModelScope.launch { app.prefsRepo.clearLegacyApiKey() }
        }
        _apiKeyStatus.value = null
    }

    fun clearApiKeyStatus() {
        _apiKeyStatus.value = null
        _manualSetupReport.value = null
    }

    fun downloadLocalModelPreset(preset: LocalModelPreset) {
        viewModelScope.launch {
            _localLlmMessage.value = null
            val res = app.localLlmEngine.downloadPreset(preset)
            res.fold(
                onSuccess = { file ->
                    app.prefsRepo.setLocalLlmModel(file.absolutePath, preset.id)
                    refreshInstalledLocalModels()
                    _localLlmMessage.value = true to "Downloaded ${preset.name} (${file.length() / (1024 * 1024)} MB). Will lazy-load on demand & unload after 60s idle."
                },
                onFailure = { err ->
                    _localLlmMessage.value = false to (err.localizedMessage ?: "Download failed.")
                }
            )
        }
    }

    fun importLocalModelUri(uri: Uri) {
        viewModelScope.launch {
            _localLlmMessage.value = null
            val res = app.localLlmEngine.importModelFromUri(uri)
            res.fold(
                onSuccess = { file ->
                    app.prefsRepo.setLocalLlmModel(file.absolutePath, "custom")
                    refreshInstalledLocalModels()
                    _localLlmMessage.value = true to "Imported local model: ${file.name} (${file.length() / (1024 * 1024)} MB)."
                },
                onFailure = { err ->
                    _localLlmMessage.value = false to (err.localizedMessage ?: "Import failed.")
                }
            )
        }
    }

    fun selectLocalModelFile(file: File) {
        viewModelScope.launch {
            app.prefsRepo.setLocalLlmModel(file.absolutePath, file.name)
            _localLlmMessage.value = true to "Active local model set to ${file.name}."
        }
    }

    fun unloadLocalModelNow() {
        viewModelScope.launch {
            app.localLlmEngine.unloadNow()
            _localLlmMessage.value = true to "Local LLM unloaded from RAM."
        }
    }

    fun buildExportLogsText(): String {
        val logs = commandLogs.value.take(100)
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        return buildString {
            appendLine("=== JARVIS DEBUG REPORT (${logs.size} logs) ===")
            appendLine("Phase: ${liveState.value.phase.label} | Accessibility: ${readiness.value.accessibilityEnabled}")
            appendLine()
            logs.forEachIndexed { idx, log ->
                appendLine("---- LOG #${idx + 1} [${fmt.format(Date(log.timestamp))}] (${log.durationMs}ms) ----")
                appendLine("Command: ${log.commandText}")
                appendLine("Engine: ${log.engineUsed} | Package: ${log.activePackage} | Succeeded: ${log.succeeded}")
                if (log.errorMessage != null) appendLine("Error: ${log.errorMessage}")
                if (log.spokenReply.isNotBlank()) appendLine("Spoken Reply: ${log.spokenReply}")
                if (log.stepResultsText.isNotBlank()) {
                    appendLine("Step Results:\n${log.stepResultsText}")
                }
                if (log.filteredNodeTree.isNotBlank()) {
                    appendLine("Filtered Node Tree:\n${log.filteredNodeTree}")
                }
                if (log.sentPromptJson.isNotBlank()) {
                    appendLine("Prompt JSON Sent:\n${log.sentPromptJson}")
                }
                if (log.actionsJson.isNotBlank()) {
                    appendLine("Action JSON Received:\n${log.actionsJson}")
                }
                appendLine()
            }
        }
    }

    fun updateListeningMode(mode: ListeningMode) {
        viewModelScope.launch { app.prefsRepo.setListeningMode(mode) }
    }

    fun updateOfflineFirstMode(enabled: Boolean) {
        viewModelScope.launch { app.prefsRepo.setOfflineFirstMode(enabled) }
    }

    fun updateOfflineOnlyMode(enabled: Boolean) {
        viewModelScope.launch { app.prefsRepo.setOfflineOnlyMode(enabled) }
    }

    fun updateUseLocalLlmFallback(enabled: Boolean) {
        viewModelScope.launch { app.prefsRepo.setUseLocalLlmFallback(enabled) }
    }

    fun updateConfirmSensitiveActions(enabled: Boolean) {
        viewModelScope.launch { app.prefsRepo.setConfirmSensitiveActions(enabled) }
    }

    fun updateSkipConfirmForTrusted(enabled: Boolean) {
        viewModelScope.launch { app.prefsRepo.setSkipConfirmForTrusted(enabled) }
    }

    fun updateWakeSensitivity(value: Float) {
        viewModelScope.launch { app.prefsRepo.setWakeSensitivity(value) }
    }

    fun updatePreferOfflineSpeech(enabled: Boolean) {
        viewModelScope.launch { app.prefsRepo.setPreferOfflineSpeech(enabled) }
    }

    fun updateSpeakResponses(enabled: Boolean) {
        viewModelScope.launch { app.prefsRepo.setSpeakResponses(enabled) }
    }

    fun updateTtsRate(rate: Float) {
        viewModelScope.launch { app.prefsRepo.setTtsRate(rate) }
    }

    fun updateMaxSteps(steps: Int) {
        viewModelScope.launch { app.prefsRepo.setMaxSteps(steps.coerceIn(1, 15)) }
    }

    fun dismissOnboarding() {
        viewModelScope.launch { app.prefsRepo.setOnboardingDismissed(true) }
    }

    fun updateAllowPaidApis(allow: Boolean) {
        viewModelScope.launch { app.prefsRepo.setAllowPaidApis(allow) }
    }

    fun updateDailyCallCap(cap: Int) {
        viewModelScope.launch { app.prefsRepo.setDailyCallCap(cap) }
    }

    fun updateDailyPaidCallCap(cap: Int) {
        viewModelScope.launch { app.prefsRepo.setDailyPaidCallCap(cap) }
    }

    fun updateDailyPaidSpendLimitUsd(limitUsd: Float) {
        viewModelScope.launch { app.prefsRepo.setDailyPaidSpendLimitUsd(limitUsd) }
    }

    private fun isAccessibilityEnabled(context: Context): Boolean {
        val expectedComponent = "${context.packageName}/${JarvisAccessibilityService::class.java.name}"
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val component = splitter.next()
            if (component.equals(expectedComponent, ignoreCase = true)) {
                return true
            }
        }
        return false
    }
}
