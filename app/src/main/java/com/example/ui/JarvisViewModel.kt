package com.example.ui

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.JarvisApplication
import com.example.accessibility.JarvisAccessibilityService
import com.example.data.local.AppPackageEntity
import com.example.data.local.CommandLogEntity
import com.example.data.prefs.AiProvider
import com.example.data.prefs.JarvisSettings
import com.example.data.prefs.ListeningMode
import com.example.service.JarvisForegroundService
import com.example.state.JarvisLiveState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SystemReadiness(
    val hasMicPermission: Boolean = false,
    val hasNotificationPermission: Boolean = true,
    val hasPhonePermissions: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val canWriteSettings: Boolean = false,
    val hasDndPolicyAccess: Boolean = false
)

class JarvisViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as JarvisApplication

    val liveState: StateFlow<JarvisLiveState> = app.stateBus.state

    val settings: StateFlow<JarvisSettings> = app.prefsRepo.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), JarvisSettings())

    val cachedApps: StateFlow<List<AppPackageEntity>> = app.appPackageRepo.cachedApps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val commandLogs: StateFlow<List<CommandLogEntity>> = app.historyRepo.recentLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val _readiness = MutableStateFlow(SystemReadiness())
    val readiness: StateFlow<SystemReadiness> = _readiness.asStateFlow()

    private val _indexBanner = MutableStateFlow<String?>(null)
    val indexBanner: StateFlow<String?> = _indexBanner.asStateFlow()

    private val _apiKeyStatus = MutableStateFlow<Pair<Boolean, String>?>(null)
    val apiKeyStatus: StateFlow<Pair<Boolean, String>?> = _apiKeyStatus.asStateFlow()

    private val _isVerifyingKey = MutableStateFlow(false)
    val isVerifyingKey: StateFlow<Boolean> = _isVerifyingKey.asStateFlow()

    init {
        viewModelScope.launch {
            app.appPackageRepo.ensureIndexed()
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
        val writeSettings = Settings.System.canWrite(ctx)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val dndAccess = nm?.isNotificationPolicyAccessGranted == true

        app.stateBus.setAccessibilityConnected(a11y)
        _readiness.value = SystemReadiness(
            hasMicPermission = mic,
            hasNotificationPermission = notif,
            hasPhonePermissions = callOk && contactsOk,
            accessibilityEnabled = a11y,
            canWriteSettings = writeSettings,
            hasDndPolicyAccess = dndAccess
        )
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
            _indexBanner.value = "Indexed $count launchable apps into local cache."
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

    fun saveAndVerifyApiKey(
        provider: AiProvider,
        apiKey: String,
        modelId: String,
        baseUrl: String
    ) {
        val trimmedKey = apiKey.trim()
        val trimmedModel = modelId.trim()
        val trimmedBaseUrl = baseUrl.trim()
        viewModelScope.launch {
            val resolvedProvider = if (trimmedKey.isNotEmpty() && provider == AiProvider.AUTO) {
                app.llmPlanner.resolveProvider(provider, trimmedKey, trimmedBaseUrl)
            } else {
                provider
            }
            app.prefsRepo.setAiConfig(
                provider = resolvedProvider,
                apiKey = trimmedKey,
                modelId = trimmedModel,
                baseUrl = trimmedBaseUrl
            )
            if (trimmedKey.isEmpty()) {
                _apiKeyStatus.value = true to "Cleared custom API key. Using Firebase AI Logic + Offline Engine."
                return@launch
            }
            _isVerifyingKey.value = true
            _apiKeyStatus.value = null
            val res = app.llmPlanner.verifyApiKey(
                provider = resolvedProvider,
                apiKey = trimmedKey,
                modelId = trimmedModel,
                customBaseUrl = trimmedBaseUrl
            )
            _isVerifyingKey.value = false
            _apiKeyStatus.value = res.fold(
                onSuccess = { msg -> true to msg },
                onFailure = { err -> false to (err.localizedMessage ?: "Verification failed") }
            )
        }
    }

    fun clearCustomApiKey() {
        viewModelScope.launch {
            app.prefsRepo.setAiConfig(
                provider = AiProvider.AUTO,
                apiKey = "",
                modelId = "",
                baseUrl = ""
            )
            _apiKeyStatus.value = true to "Custom API key removed."
        }
    }

    fun updateListeningMode(mode: ListeningMode) {
        viewModelScope.launch {
            app.prefsRepo.setListeningMode(mode)
        }
    }

    fun updateAiProvider(provider: AiProvider) {
        viewModelScope.launch {
            app.prefsRepo.setAiProvider(provider)
        }
    }

    fun updateCustomModelId(modelId: String) {
        viewModelScope.launch { app.prefsRepo.setCustomModelId(modelId) }
    }

    fun updateCustomBaseUrl(baseUrl: String) {
        viewModelScope.launch { app.prefsRepo.setCustomBaseUrl(baseUrl) }
    }

    fun updateOfflineFirstMode(enabled: Boolean) {
        viewModelScope.launch { app.prefsRepo.setOfflineFirstMode(enabled) }
    }

    fun updateOfflineOnlyMode(enabled: Boolean) {
        viewModelScope.launch { app.prefsRepo.setOfflineOnlyMode(enabled) }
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
        viewModelScope.launch { app.prefsRepo.setMaxSteps(steps.coerceIn(1, 8)) }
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
