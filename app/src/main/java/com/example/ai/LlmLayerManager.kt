package com.example.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import com.example.data.prefs.ApiKeyEntry
import com.example.data.prefs.ApiKeyVault
import com.example.data.prefs.JarvisPreferencesRepository
import com.example.data.prefs.JarvisSettings
import com.example.data.prefs.KeyHealthStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.util.concurrent.TimeUnit

private const val TAG = "LlmLayerManager"

data class KeyTestResult(
    val keyId: String,
    val keyLabel: String,
    val providerLabel: String,
    val selectedModel: String,
    val passed: Boolean,
    val statusCode: Int?,
    val latencyMs: Long,
    val detail: String
)

data class SecondOpenReport(
    val succeeded: Boolean,
    val steps: List<String>,
    val keyUsed: String = "",
    val modelUsed: String = "",
    val latencyMs: Long = 0L,
    val detail: String = ""
)

/**
 * Singleton coordinating the bulletproof LLM layer:
 * - Suspends callers on ensureInitialized() until encrypted keys, saved models & DataStore settings load
 * - Clears transient runtime state (expired cooldowns, stale temp errors) on start while keeping long-term facts
 * - Validates saved models against provider /models (24h cache) on start & resume
 * - Monitors connectivity via ConnectivityManager.NetworkCallback
 * - Shares ONE reusable OkHttpClient (10s connect / 60s read, per-call override for 15s planning / 120s heavy)
 *   with HTTP/2 + connection-pool eviction recovery
 * - Runs a 15-minute background health check while active
 */
class LlmLayerManager private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val keyVault = ApiKeyVault(appContext)
    val prefsRepo = JarvisPreferencesRepository(appContext)
    val planner = JarvisLlmPlanner(this)

    private val _isOnline = MutableStateFlow(true)
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val _latestSettings = MutableStateFlow(JarvisSettings())
    val latestSettings: StateFlow<JarvisSettings> = _latestSettings.asStateFlow()

    private val _lastHealthCheckAtMs = MutableStateFlow(0L)
    val lastHealthCheckAtMs: StateFlow<Long> = _lastHealthCheckAtMs.asStateFlow()

    private val readyGate = CompletableDeferred<Unit>()
    private var healthLoopJob: Job? = null
    private var callbackRegistered = false

    private val connectionPool = ConnectionPool(5, 3, TimeUnit.MINUTES)

    /**
     * Single shared OkHttpClient reused across all requests cleanly.
     */
    val sharedHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(connectionPool)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .protocols(listOf(Protocol.HTTP_1_1, Protocol.HTTP_2))
            .build()
    }

    /**
     * Derives a light client sharing the exact same ConnectionPool & Dispatcher with custom timeout.
     */
    fun clientWithTimeout(readTimeoutSeconds: Long, connectTimeoutSeconds: Long = 10L): OkHttpClient {
        return sharedHttpClient.newBuilder()
            .connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
            .callTimeout(readTimeoutSeconds + connectTimeoutSeconds + 2L, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Evicts idle/stale sockets immediately after connection resets, HTTP/2 stream errors, or timeouts.
     */
    fun evictStaleConnections() {
        runCatching {
            connectionPool.evictAll()
        }
    }

    init {
        registerConnectivityCallback()
        scope.launch {
            initializeInternal()
        }
    }

    private suspend fun initializeInternal() {
        try {
            keyVault.ensureLoaded()
            val settings = prefsRepo.settings.first()
            _latestSettings.value = settings

            keyVault.migrateLegacyKeyIfNeeded(
                legacyKey = settings.customGeminiApiKey,
                legacyProvider = settings.aiProvider,
                legacyModel = settings.customModelId,
                legacyBaseUrl = settings.customBaseUrl
            )
            if (settings.customGeminiApiKey.isNotBlank()) {
                prefsRepo.clearLegacyApiKey()
            }

            // Clear stale runtime flags (expired cooldowns, temporary error banners)
            keyVault.clearTransientRuntimeState(clearAllCooldowns = false)
            _isReady.value = true
            readyGate.complete(Unit)

            // Keep latest settings synchronized in memory
            scope.launch {
                prefsRepo.settings.collect { updated ->
                    _latestSettings.value = updated
                }
            }

            // Validate saved models cleanly against provider /models if 24h cache expired & online
            if (_isOnline.value) {
                validateSavedModelsIfNeeded(force = false)
            }
        } catch (e: Exception) {
            Log.e(TAG, "LlmLayerManager initialization failure", e)
            _isReady.value = true
            if (!readyGate.isCompleted) readyGate.complete(Unit)
        }
    }

    suspend fun ensureInitialized() {
        readyGate.await()
        keyVault.ensureLoaded()
    }

    suspend fun onAppResume() {
        ensureInitialized()
        keyVault.clearTransientRuntimeState(clearAllCooldowns = false)
        if (_isOnline.value) {
            validateSavedModelsIfNeeded(force = false)
        }
    }

    /**
     * Re-validates each enabled key's selected model against provider /models endpoint
     * (cached for 24h unless force=true). Auto-switches retired/missing models and persists.
     */
    suspend fun validateSavedModelsIfNeeded(force: Boolean = false) = withContext(Dispatchers.IO) {
        ensureInitialized()
        if (!_isOnline.value) return@withContext
        val now = System.currentTimeMillis()
        val entries = keyVault.keys.value.filter { it.enabled && it.apiKey.isNotBlank() }
        for (entry in entries) {
            if (!force && entry.isModelCacheFresh(now)) continue
            val fetchRes = planner.fetchAvailableModelsDetailed(
                provider = entry.provider,
                apiKey = entry.apiKey,
                customBaseUrl = entry.customBaseUrl,
                authStyle = entry.authStyle,
                preferredModel = entry.selectedModel,
                maxRetries = 1
            )
            fetchRes.onSuccess { fetched ->
                val chosenModel = if (entry.selectedModel.isNotBlank() && entry.selectedModel in fetched.models) {
                    entry.selectedModel
                } else {
                    fetched.fastModel
                }
                keyVault.updateModelsForKey(
                    id = entry.id,
                    models = fetched.models,
                    selectedModel = chosenModel,
                    capabilities = fetched.capabilities
                )
            }.onFailure { err ->
                val code = (err as? ProviderHttpException)?.statusCode
                val msg = ApiKeyVault.maskKeyInText(err.localizedMessage ?: "Validation failed", entry.apiKey)
                when (code) {
                    401, 403 -> keyVault.markInvalid(entry.id, msg)
                    402 -> keyVault.markNeedsBilling(entry.id, msg)
                    429 -> keyVault.markCooldown(
                        entry.id,
                        (err as? ProviderHttpException)?.retryAfterMs ?: 60_000L,
                        msg
                    )
                    else -> keyVault.recordKeyError(entry.id, msg)
                }
            }
        }
        _lastHealthCheckAtMs.value = System.currentTimeMillis()
    }

    fun startBackgroundHealthLoop(externalScope: CoroutineScope? = null) {
        if (healthLoopJob?.isActive == true) return
        val targetScope = externalScope ?: scope
        healthLoopJob = targetScope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(15L * 60L * 1000L)
                if (_isOnline.value) {
                    validateSavedModelsIfNeeded(force = true)
                }
            }
        }
    }

    fun stopBackgroundHealthLoop() {
        healthLoopJob?.cancel()
        healthLoopJob = null
    }

    /**
     * Tests ALL configured API keys via lightweight list-models + verification report.
     */
    suspend fun testAllKeys(): List<KeyTestResult> = withContext(Dispatchers.IO) {
        ensureInitialized()
        if (!_isOnline.value) {
            return@withContext keyVault.keys.value.map { entry ->
                KeyTestResult(
                    keyId = entry.id,
                    keyLabel = entry.label,
                    providerLabel = entry.provider.label,
                    selectedModel = entry.selectedModel,
                    passed = false,
                    statusCode = null,
                    latencyMs = 0L,
                    detail = "Device is offline — waiting for network."
                )
            }
        }

        val entries = keyVault.keys.value
        val results = mutableListOf<KeyTestResult>()
        for (entry in entries) {
            val started = System.currentTimeMillis()
            val outcome = planner.testSinglePresetOrCustom(
                provider = entry.provider,
                apiKey = entry.apiKey,
                baseUrlOverride = entry.resolvedBaseUrl(),
                authStyle = entry.authStyle,
                preferredModel = entry.selectedModel
            )
            val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            when (outcome) {
                is KeyDetectionOutcome.Verified -> {
                    val f = outcome.fetchResult
                    val keepModel = entry.selectedModel.takeIf { it in f.models } ?: f.fastModel
                    keyVault.updateModelsForKey(entry.id, f.models, keepModel, f.capabilities)
                    keyVault.recordSuccess(entry.id, latency)
                    results.add(
                        KeyTestResult(
                            keyId = entry.id,
                            keyLabel = entry.label,
                            providerLabel = f.provider.label,
                            selectedModel = keepModel,
                            passed = true,
                            statusCode = 200,
                            latencyMs = latency,
                            detail = "HTTP 200 • ${f.models.size} models • ${latency}ms"
                        )
                    )
                }
                is KeyDetectionOutcome.SingleProviderFailed -> {
                    val rep = outcome.report
                    val code = rep.httpStatus
                    when {
                        code == 401 || code == 403 -> keyVault.markInvalid(entry.id, rep.maskedErrorBody)
                        code == 402 -> keyVault.markNeedsBilling(entry.id, rep.maskedErrorBody)
                        code == 429 -> keyVault.markCooldown(entry.id, 60_000L, rep.maskedErrorBody)
                        else -> keyVault.recordFailure(entry.id, rep.maskedErrorBody)
                    }
                    results.add(
                        KeyTestResult(
                            keyId = entry.id,
                            keyLabel = entry.label,
                            providerLabel = entry.provider.label,
                            selectedModel = entry.selectedModel,
                            passed = false,
                            statusCode = code,
                            latencyMs = latency,
                            detail = "${rep.endpointUrl} -> HTTP ${code ?: 0}: ${rep.maskedErrorBody}"
                        )
                    )
                }
                is KeyDetectionOutcome.AllPresetsFailed -> {
                    results.add(
                        KeyTestResult(
                            keyId = entry.id,
                            keyLabel = entry.label,
                            providerLabel = entry.provider.label,
                            selectedModel = entry.selectedModel,
                            passed = false,
                            statusCode = outcome.lastReport.httpStatus,
                            latencyMs = latency,
                            detail = outcome.lastReport.maskedErrorBody
                        )
                    )
                }
            }
        }
        _lastHealthCheckAtMs.value = System.currentTimeMillis()
        results
    }

    /**
     * Simulates a cold second-open right inside Debug Settings:
     * 1) Clears transient runtime flags & evicts all OkHttp pooled connections
     * 2) Invalidates 24h model caches and re-validates saved models from disk/vault
     * 3) Runs a real live cloud ping with the Universal Planner pipeline
     */
    suspend fun simulateSecondOpen(): SecondOpenReport = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val steps = mutableListOf<String>()
        ensureInitialized()
        steps.add("1. Vault & preferences ready (${keyVault.keys.value.size} keys loaded)")

        evictStaleConnections()
        keyVault.clearTransientRuntimeState(clearAllCooldowns = true)
        keyVault.invalidateAllValidationCaches()
        steps.add("2. Cleared transient errors, expired cooldowns & evicted OkHttp sockets")

        if (!_isOnline.value) {
            return@withContext SecondOpenReport(
                succeeded = false,
                steps = steps + "3. Network offline — would route immediately to local fallback",
                latencyMs = System.currentTimeMillis() - started,
                detail = "Offline during second-open simulation"
            )
        }

        validateSavedModelsIfNeeded(force = true)
        steps.add("3. Re-validated saved models against provider /models endpoints")

        val settings = _latestSettings.value
        val routing = keyVault.getFreeFirstRoutingOrder(
            allowPaidApis = settings.allowPaidApis,
            dailyCallCap = settings.dailyCallCap,
            dailyPaidCallCap = settings.dailyPaidCallCap
        )
        if (routing.eligibleKeys.isEmpty()) {
            val detail = routing.blockedReason ?: "No eligible API keys configured for live ping."
            return@withContext SecondOpenReport(
                succeeded = false,
                steps = steps + "4. Stopped: $detail",
                latencyMs = System.currentTimeMillis() - started,
                detail = detail
            )
        }

        val liveRes = planner.runPlanningWithFallback(
            command = "open settings",
            normalizedCommand = "open settings",
            detectedLanguage = "en",
            screenPrompt = "{\"pkg\":\"com.example\",\"layer\":\"simulation\",\"elements\":[]}",
            installedAppsHint = "Settings, YouTube, Chrome",
            stepIndex = 0,
            previousActionsSummary = "",
            keysInOrder = routing.eligibleKeys,
            preferRaceMode = settings.raceModeEnabled
        )
        val totalMs = System.currentTimeMillis() - started
        liveRes.fold(
            onSuccess = { trace ->
                val usedKey = keyVault.keys.value.firstOrNull { it.id == trace.keyEntryIdUsed }
                usedKey?.let {
                    keyVault.recordSuccess(it.id, totalMs)
                    keyVault.incrementUsageToday(it.id)
                }
                steps.add("4. Live cloud ping succeeded via ${usedKey?.label ?: trace.plan.sourceEngine} (${trace.usedModelId ?: ""}) in ${totalMs}ms")
                SecondOpenReport(
                    succeeded = true,
                    steps = steps,
                    keyUsed = usedKey?.label ?: trace.plan.sourceEngine,
                    modelUsed = trace.usedModelId ?: "",
                    latencyMs = totalMs,
                    detail = trace.plan.rawJson
                )
            },
            onFailure = { err ->
                steps.add("4. Live cloud ping failed: ${err.localizedMessage ?: "error"}")
                SecondOpenReport(
                    succeeded = false,
                    steps = steps,
                    latencyMs = totalMs,
                    detail = err.localizedMessage ?: "Simulation call failed"
                )
            }
        )
    }

    /**
     * Suspends briefly for network availability before the first cloud call (max 1500ms wait)
     * so we don't fail immediately during cellular/Wi-Fi handoff, while returning fast offline state.
     */
    suspend fun awaitNetworkOrReturnStatus(maxWaitMs: Long = 1500L): Boolean {
        if (_isOnline.value) return true
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (System.currentTimeMillis() < deadline) {
            if (_isOnline.value) return true
            delay(150L)
        }
        return _isOnline.value
    }

    private fun registerConnectivityCallback() {
        if (callbackRegistered) return
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        _isOnline.value = checkNetworkNow(cm)
        try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _isOnline.value = checkNetworkNow(cm)
                }

                override fun onLost(network: Network) {
                    _isOnline.value = checkNetworkNow(cm)
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    _isOnline.value =
                        networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                }
            })
            callbackRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Unable to register ConnectivityManager callback", e)
        }
    }

    private fun checkNetworkNow(cm: ConnectivityManager): Boolean {
        return try {
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }

    companion object {
        @Volatile
        private var INSTANCE: LlmLayerManager? = null

        fun getInstance(context: Context): LlmLayerManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: LlmLayerManager(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
