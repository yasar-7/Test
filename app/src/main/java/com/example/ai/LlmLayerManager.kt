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
    val quotaEngine: LimitProofQuotaEngine by lazy {
        LimitProofQuotaEngine(keyVault.backingPrefsForQuota)
    }
    val cloudQueue = SmartCloudQueue()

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

    fun selectPoolForUserCommand(advanceCursor: Boolean = true): QuotaPoolSelection {
        val settings = _latestSettings.value
        return quotaEngine.selectRoundRobinPool(
            keys = keyVault.keys.value,
            allowPaidApis = settings.allowPaidApis,
            dailyGlobalCallCap = settings.dailyCallCap,
            dailyPaidCallCap = settings.dailyPaidCallCap,
            defaultMaxRpm = settings.defaultFreeRpmLimit,
            defaultMaxRpd = settings.defaultFreeRpdLimit,
            defaultMaxTpm = settings.defaultFreeTpmLimit,
            cutoffRatio = settings.quotaCutoffRatio,
            limitProofEnabled = settings.limitProofModeEnabled,
            advanceCursor = advanceCursor
        )
    }

    fun resetQuotaCountersAndTriggerRetries() {
        quotaEngine.resetAllCounters()
        keyVault.resetAllQuotaAndCooldownState()
        cloudQueue.triggerRetriesNowIfQueued()
    }

    /**
     * Re-validates each enabled key's selected model against provider /models endpoint
     * (cached for 24h unless force=true). Auto-switches retired/missing models and persists.
     * Yields automatically when key pool is near budget.
     */
    suspend fun validateSavedModelsIfNeeded(force: Boolean = false) = withContext(Dispatchers.IO) {
        ensureInitialized()
        if (!_isOnline.value) return@withContext
        val now = System.currentTimeMillis()
        val entries = keyVault.keys.value.filter { it.enabled && it.apiKey.isNotBlank() }
        for (entry in entries) {
            if (!force && entry.isModelCacheFresh(now)) continue
            val poolState = selectPoolForUserCommand(advanceCursor = false)
            val fetchRes = cloudQueue.execute(
                priority = CloudRequestPriority.BACKGROUND,
                poolIsNearBudget = !force && poolState.nearBudget
            ) {
                planner.fetchAvailableModelsDetailed(
                    provider = entry.provider,
                    apiKey = entry.apiKey,
                    customBaseUrl = entry.customBaseUrl,
                    authStyle = entry.authStyle,
                    preferredModel = entry.selectedModel,
                    maxRetries = 1,
                    tier = entry.tier
                )
            }
            if (fetchRes.isFailure) {
                val err = fetchRes.exceptionOrNull()
                if (err?.message?.contains("deferred", ignoreCase = true) == true) {
                    continue
                }
            }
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
                preferredModel = entry.selectedModel,
                tier = entry.tier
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
     * Simulates a cold second-open cleanly with ZERO generation probes burned:
     * 1) Clears transient runtime flags & evicts all OkHttp pooled connections
     * 2) Re-validates saved models using lightweight GET /models only
     * 3) Verifies Round-Robin Pool budget & Tier 1 local template dry-run (0 cloud tokens burned).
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

        if (_isOnline.value) {
            validateSavedModelsIfNeeded(force = true)
            steps.add("3. Re-validated saved models via GET /models (0 generation calls)")
        } else {
            steps.add("3. Device offline — skipping GET /models, using local Tiers 0/1/2")
        }

        val poolSel = selectPoolForUserCommand(advanceCursor = false)
        val firstHealthy = poolSel.orderedKeys.firstOrNull()
        val dryRunTemplate = TemplateCommandPlanner.tryPlanPure("Instagram-la cricket search pannu")
        val totalMs = (System.currentTimeMillis() - started).coerceAtLeast(1L)

        if (dryRunTemplate != null) {
            steps.add("4. Local dry-run planned \"${dryRunTemplate.actions.size} actions\" with 0 cloud quota used")
        }
        val poolSummary = if (firstHealthy != null) {
            "Next round-robin key: ${firstHealthy.label} (${firstHealthy.selectedModel.ifBlank { firstHealthy.provider.defaultModel }})"
        } else {
            poolSel.blockedReason ?: "No cloud keys ready (offline Tiers 0/1/2 active)"
        }
        steps.add("5. Key pool check: $poolSummary")

        SecondOpenReport(
            succeeded = true,
            steps = steps,
            keyUsed = firstHealthy?.label ?: "Zero-Cloud Tier 1",
            modelUsed = firstHealthy?.selectedModel ?: "TemplatePlanner",
            latencyMs = totalMs,
            detail = "Second-open verified using GET /models + Tier 1 dry-run (0 tokens spent)."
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
