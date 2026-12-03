package com.example.ai

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.data.prefs.AiProvider
import com.example.data.prefs.ApiKeyEntry
import com.example.data.prefs.ApiKeyVault
import com.example.data.prefs.AuthStyle
import com.example.data.prefs.ModelCapabilities
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.random.Random

private const val TAG = "JarvisLlmPlanner"
private const val PLANNING_TIMEOUT_SECONDS = 15L
private const val STANDARD_TIMEOUT_SECONDS = 60L
private const val HEAVY_VISION_TIMEOUT_SECONDS = 120L

enum class ProbeStatus { PENDING, PROBING, SUCCESS, FAILED }

data class ProviderProbeResult(
    val provider: AiProvider,
    val endpointUrl: String,
    val authStyle: AuthStyle,
    val status: ProbeStatus,
    val httpCode: Int? = null,
    val detail: String = "",
    val modelsCount: Int = 0
)

data class EndpointErrorReport(
    val provider: AiProvider,
    val endpointUrl: String,
    val authStyle: AuthStyle,
    val httpStatus: Int?,
    val maskedErrorBody: String
)

data class ModelsFetchResult(
    val provider: AiProvider,
    val baseUrl: String,
    val authStyle: AuthStyle,
    val endpointCalled: String,
    val models: List<String>,
    val capabilities: Map<String, ModelCapabilities>,
    val fastModel: String,
    val strongerModel: String?
)

sealed class KeyDetectionOutcome {
    data class Verified(
        val fetchResult: ModelsFetchResult,
        val probeResults: List<ProviderProbeResult>
    ) : KeyDetectionOutcome()

    data class SingleProviderFailed(
        val report: EndpointErrorReport
    ) : KeyDetectionOutcome()

    data class AllPresetsFailed(
        val probeResults: List<ProviderProbeResult>,
        val lastReport: EndpointErrorReport
    ) : KeyDetectionOutcome()
}

data class PlannerCallTrace(
    val plan: JarvisLlmPlan,
    val sentPromptJson: String,
    val rawReceivedJson: String,
    val keyEntryIdUsed: String? = null,
    val keyLabelUsed: String? = null,
    val usedModelId: String? = null,
    val updatedModelId: String? = null,
    val detectedCapabilities: ModelCapabilities? = null,
    val latencyMs: Long = 0L
)

class ProviderHttpException(
    val statusCode: Int,
    override val message: String,
    val endpointUrl: String = "",
    val retryAfterMs: Long? = null,
    val isRateLimit: Boolean = false,
    val isBillingError: Boolean = false,
    val isInvalidKey: Boolean = (statusCode == 401 || statusCode == 403)
) : IllegalStateException(message)

class JarvisLlmPlanner(
    private val layerManager: LlmLayerManager? = null
) {

    private val fallbackClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(STANDARD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private fun clientFor(timeoutSeconds: Long): OkHttpClient {
        return layerManager?.clientWithTimeout(readTimeoutSeconds = timeoutSeconds)
            ?: fallbackClient.newBuilder()
                .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
                .callTimeout(timeoutSeconds + 12L, TimeUnit.SECONDS)
                .build()
    }

    private fun evictConnections() {
        layerManager?.evictStaleConnections()
    }

    private val universalSystemPrompt = """
        You are Jarvis, an accurate, app-independent Android voice assistant speaking English, Tamil, and Tanglish (Tamil + English).
        You operate ANY app using universal UI steps rather than hardcoded app tricks.

        TANGLISH GLOSSARY:
        - Verbs: pannu/panu/pannunga = do, thira = open, thedu/theduu = search, anuppu = send, edu = take/open, mooditu = close, nillu = stop, sollu = tell/speak, paaru = check/view, pogu/po = go, thirumbi = go back.
        - Suffixes: -la = inside/in app, -ku = to/for, -oda = with/of, -ah = question, -ai = object.
        - Connectors: apram/aprom/appuram/adhukku aprom/udane/mudinjadhum = then / after that (MULTI-STEP PLAN).
        - Ordinals: mudhal/onnu = 1, rendu = 2, moonu = 3, naalu = 4, anju = 5, kadaisi = last, adutha = next, munnadi = previous.
        - Confirm/Cancel: aama/seri/ok = confirm, vendam/illa = cancel.
        - Family aliases: appa = Dad, amma = Mom, anna = elder brother, thambi = younger brother, akka = elder sister, thangachi = younger sister, thatha = grandfather, paati = grandmother.

        Return ONLY valid raw JSON (no markdown fences):
        {
          "actions": [
            {
              "action": "<action>",
              "target": "<app, element #id or text, or direction>",
              "text": "<query, typed text, or ms>",
              "expectedResult": "<brief expected outcome>",
              "fallback": "<optional fallback step>"
            }
          ],
          "reply": "<concise spoken reply under 25 words, matching user's English/Tanglish/Tamil tone>",
          "clarify": "<optional short question ONLY if intent is genuinely ambiguous>",
          "done": true
        }

        UNIVERSAL ACTION SET (use in order to accomplish ANY task in ANY app):
        - open_app: target = app name
        - search: target = query (Jarvis finds search icon/bar in active app, taps, types, submits, waits)
        - tap_text: target = visible label/button/item name or "#id"
        - click / long_click: target = "#id" or visible label
        - type: target = editable "#id" or field label (or "" if focused), text = text to enter
        - scroll: target = "down", "up", "left", "right"
        - select_result: target = ordinal ("1", "2", "first", "last") or item text
        - confirm: target = action label (e.g. "send", "post", "order")
        - wait_for: target = expected app/text to appear, text = timeout ms (default "3000")
        - wait: text = ms
        - speak: text = spoken update
        - back / home / recent_apps / open_notifications / open_quick_settings / take_screenshot / lock_screen / read_screen
        - Device fast paths: call, send_sms, search_web, navigate_maps, open_camera, flashlight, volume, brightness, ringer_mode, media, set_alarm, set_timer, open_settings, remember_note, recall_notes, device_status

        PLANNING RULES:
        1. Output an ordered single-shot multi-step plan whenever steps are clear (e.g. "Instagram-la cricket search pannu" -> [open_app "Instagram", wait_for "Instagram", search "cricket"]).
        2. Never invent app-specific special action names; messaging apps use open_app -> search/tap_text -> type -> confirm.
        3. Reply concisely in the user's style ("Opening Instagram and searching cricket, boss." or "Instagram-la cricket search panren boss.").
    """.trimIndent()

    private val actionItemSchema = Schema.obj(
        properties = mapOf(
            "action" to Schema.enumeration(
                values = JarvisActionType.entries.map { it.wireName },
                description = "Universal action type"
            ),
            "target" to Schema.string(description = "App name, UI target text/#id, or direction"),
            "text" to Schema.string(description = "Query, typed text, or ms"),
            "expectedResult" to Schema.string(description = "Expected outcome"),
            "fallback" to Schema.string(description = "Fallback instruction if step fails")
        ),
        optionalProperties = listOf("target", "text", "expectedResult", "fallback")
    )

    private val planResponseSchema = Schema.obj(
        properties = mapOf(
            "actions" to Schema.array(items = actionItemSchema, description = "Ordered steps"),
            "reply" to Schema.string(description = "Short spoken reply"),
            "clarify" to Schema.string(description = "Optional clarifying question if unsure"),
            "done" to Schema.boolean(description = "True if complete")
        ),
        optionalProperties = listOf("clarify", "done")
    )

    private val firebaseModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                temperature = 0.2f
                responseMimeType = "application/json"
                responseSchema = planResponseSchema
            },
            systemInstruction = content { text(universalSystemPrompt) }
        )
    }

    fun resolveProvider(provider: AiProvider, apiKey: String, customBaseUrl: String): AiProvider {
        if (provider != AiProvider.AUTO) return provider
        ApiKeyVault.matchPrefixPreset(apiKey)?.let { return it }
        if (customBaseUrl.isNotBlank()) return AiProvider.CUSTOM
        return AiProvider.AUTO
    }

    suspend fun testSinglePresetOrCustom(
        provider: AiProvider,
        apiKey: String,
        baseUrlOverride: String,
        authStyle: AuthStyle,
        preferredModel: String = ""
    ): KeyDetectionOutcome = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        val conflict = ApiKeyVault.detectConflictingPrefixProvider(key, provider)
        if (conflict != null) {
            return@withContext KeyDetectionOutcome.SingleProviderFailed(
                EndpointErrorReport(
                    provider = provider,
                    endpointUrl = buildModelsEndpoint(provider, baseUrlOverride),
                    authStyle = authStyle,
                    httpStatus = null,
                    maskedErrorBody = "Prefix guard blocked request: this key prefix matches ${conflict.label}, not ${provider.label}."
                )
            )
        }

        val fetchRes = fetchAvailableModelsDetailed(
            provider = provider,
            apiKey = key,
            customBaseUrl = baseUrlOverride,
            authStyle = authStyle,
            preferredModel = preferredModel
        )
        fetchRes.fold(
            onSuccess = { result ->
                val finalCaps = probeJsonCapabilityOnceIfUnknown(
                    provider = provider,
                    apiKey = key,
                    baseUrl = result.baseUrl,
                    authStyle = authStyle,
                    modelId = result.fastModel,
                    existing = result.capabilities
                )
                val finalResult = result.copy(capabilities = finalCaps)
                val probeItem = ProviderProbeResult(
                    provider = provider,
                    endpointUrl = result.endpointCalled,
                    authStyle = authStyle,
                    status = ProbeStatus.SUCCESS,
                    httpCode = 200,
                    detail = "HTTP 200 • ${result.models.size} models",
                    modelsCount = result.models.size
                )
                KeyDetectionOutcome.Verified(finalResult, listOf(probeItem))
            },
            onFailure = { err ->
                val httpEx = err as? ProviderHttpException
                val endpoint = httpEx?.endpointUrl?.ifBlank { buildModelsEndpoint(provider, baseUrlOverride) }
                    ?: buildModelsEndpoint(provider, baseUrlOverride)
                val maskedMsg = ApiKeyVault.maskKeyInText(err.localizedMessage ?: err.message ?: "Request failed", key)
                KeyDetectionOutcome.SingleProviderFailed(
                    EndpointErrorReport(
                        provider = provider,
                        endpointUrl = endpoint,
                        authStyle = authStyle,
                        httpStatus = httpEx?.statusCode,
                        maskedErrorBody = maskedMsg
                    )
                )
            }
        )
    }

    suspend fun probeUnknownKeyAcrossFreePresets(
        apiKey: String,
        onProgress: (List<ProviderProbeResult>) -> Unit
    ): KeyDetectionOutcome = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        val presets = AiProvider.freePresetProbeOrder()
        val progressList = presets.map { p ->
            ProviderProbeResult(
                provider = p,
                endpointUrl = buildModelsEndpoint(p, p.defaultBaseUrl),
                authStyle = p.defaultAuthStyle,
                status = ProbeStatus.PENDING
            )
        }.toMutableList()
        onProgress(progressList.toList())

        var lastReport = EndpointErrorReport(
            provider = AiProvider.GEMINI,
            endpointUrl = buildModelsEndpoint(AiProvider.GEMINI, AiProvider.GEMINI.defaultBaseUrl),
            authStyle = AuthStyle.X_GOOG_API_KEY,
            httpStatus = null,
            maskedErrorBody = "No preset provider returned HTTP 200."
        )

        for (i in presets.indices) {
            val preset = presets[i]
            val endpoint = buildModelsEndpoint(preset, preset.defaultBaseUrl)
            progressList[i] = progressList[i].copy(
                status = ProbeStatus.PROBING,
                detail = "Testing GET $endpoint..."
            )
            onProgress(progressList.toList())

            val fetchRes = fetchAvailableModelsDetailed(
                provider = preset,
                apiKey = key,
                customBaseUrl = preset.defaultBaseUrl,
                authStyle = preset.defaultAuthStyle,
                preferredModel = "",
                maxRetries = 1
            )

            if (fetchRes.isSuccess) {
                val res = fetchRes.getOrThrow()
                val capsWithProbe = probeJsonCapabilityOnceIfUnknown(
                    provider = preset,
                    apiKey = key,
                    baseUrl = res.baseUrl,
                    authStyle = preset.defaultAuthStyle,
                    modelId = res.fastModel,
                    existing = res.capabilities
                )
                val finalRes = res.copy(capabilities = capsWithProbe)
                progressList[i] = progressList[i].copy(
                    status = ProbeStatus.SUCCESS,
                    httpCode = 200,
                    detail = "HTTP 200 • ${res.models.size} models",
                    modelsCount = res.models.size
                )
                onProgress(progressList.toList())
                return@withContext KeyDetectionOutcome.Verified(finalRes, progressList.toList())
            } else {
                val err = fetchRes.exceptionOrNull()
                val httpEx = err as? ProviderHttpException
                val masked = ApiKeyVault.maskKeyInText(err?.localizedMessage ?: err?.message ?: "Failed", key)
                lastReport = EndpointErrorReport(
                    provider = preset,
                    endpointUrl = httpEx?.endpointUrl?.ifBlank { endpoint } ?: endpoint,
                    authStyle = preset.defaultAuthStyle,
                    httpStatus = httpEx?.statusCode,
                    maskedErrorBody = masked
                )
                progressList[i] = progressList[i].copy(
                    status = ProbeStatus.FAILED,
                    httpCode = httpEx?.statusCode,
                    detail = if (httpEx?.statusCode != null) "HTTP ${httpEx.statusCode}" else masked.take(72)
                )
                onProgress(progressList.toList())
            }
        }

        KeyDetectionOutcome.AllPresetsFailed(
            probeResults = progressList.toList(),
            lastReport = lastReport
        )
    }

    suspend fun fetchAvailableModels(
        provider: AiProvider,
        apiKey: String,
        customBaseUrl: String,
        authStyle: AuthStyle = provider.defaultAuthStyle
    ): Result<List<String>> {
        return fetchAvailableModelsDetailed(
            provider = provider,
            apiKey = apiKey,
            customBaseUrl = customBaseUrl,
            authStyle = authStyle
        ).map { it.models }
    }

    suspend fun fetchAvailableModelsDetailed(
        provider: AiProvider,
        apiKey: String,
        customBaseUrl: String,
        authStyle: AuthStyle = provider.defaultAuthStyle,
        preferredModel: String = "",
        maxRetries: Int = 2
    ): Result<ModelsFetchResult> = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("API key is empty."))
        }

        val resolvedProvider = resolveProvider(provider, key, customBaseUrl)
        if (resolvedProvider == AiProvider.AUTO) {
            return@withContext Result.failure(
                IllegalArgumentException("Provider unknown for this key prefix. Use free preset probing or Manual Setup.")
            )
        }

        val conflict = ApiKeyVault.detectConflictingPrefixProvider(key, resolvedProvider)
        if (conflict != null) {
            return@withContext Result.failure(
                IllegalArgumentException("Blocked: key prefix belongs to ${conflict.label}, not ${resolvedProvider.label}.")
            )
        }

        val baseUrl = resolveBaseUrl(resolvedProvider, customBaseUrl)
        if (baseUrl.isBlank()) {
            return@withContext Result.failure(
                IllegalArgumentException("Base URL is empty. Enter a valid endpoint Base URL.")
            )
        }

        val endpoint = buildModelsEndpoint(resolvedProvider, baseUrl)

        withRetry(maxAttempts = maxRetries) {
            try {
                val requestBuilder = Request.Builder().url(endpoint)
                applyAuthHeaders(requestBuilder, resolvedProvider, authStyle, key)

                clientFor(PLANNING_TIMEOUT_SECONDS).newCall(requestBuilder.get().build()).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val retryAfter = parseRetryAfterMs(resp.header("Retry-After"))
                        val maskedBody = ApiKeyVault.maskKeyInText(extractErrorMessage(body, resp.code), key)
                        throw ProviderHttpException(
                            statusCode = resp.code,
                            message = maskedBody,
                            endpointUrl = endpoint,
                            retryAfterMs = retryAfter,
                            isRateLimit = isRateLimitError(resp.code, maskedBody),
                            isBillingError = isBillingError(resp.code, maskedBody),
                            isInvalidKey = (resp.code == 401 || resp.code == 403)
                        )
                    }
                    val parsed = parseModelsAndCapabilities(resolvedProvider, body)
                    val sorted = sortModelsBestFastFirst(resolvedProvider, parsed.keys.toList())
                    if (sorted.isEmpty()) {
                        throw ProviderHttpException(
                            statusCode = 200,
                            message = "${resolvedProvider.label} returned HTTP 200 at $endpoint, but 0 usable chat/multimodal models were listed.",
                            endpointUrl = endpoint
                        )
                    }
                    val fastModel = preferredModel.trim().takeIf { it in sorted } ?: sorted.first()
                    val strongerModel = pickStrongerModel(resolvedProvider, sorted, fastModel)
                    Result.success(
                        ModelsFetchResult(
                            provider = resolvedProvider,
                            baseUrl = baseUrl,
                            authStyle = authStyle,
                            endpointCalled = endpoint,
                            models = sorted,
                            capabilities = parsed,
                            fastModel = fastModel,
                            strongerModel = strongerModel
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ProviderHttpException) {
                Result.failure(e)
            } catch (e: IOException) {
                evictConnections()
                val masked = ApiKeyVault.maskKeyInText(e.localizedMessage ?: e.javaClass.simpleName, key)
                Result.failure(ProviderHttpException(0, masked, endpoint))
            } catch (e: Exception) {
                val masked = ApiKeyVault.maskKeyInText(e.localizedMessage ?: e.javaClass.simpleName, key)
                Result.failure(ProviderHttpException(0, masked, endpoint))
            }
        }
    }

    /**
     * Universal Single-Shot / Multi-Key Planner with:
     * - 15s planning timeout (or 120s when vision screenshot is attached)
     * - Optional Race Mode (parallel top-2 eligible keys, first valid wins)
     * - 5xx/overloaded 3x jitter retry, 429 cooldown, 404 model switch, 401/403 invalid flagging,
     *   network connection eviction + retry, and JSON repair retry.
     */
    suspend fun runPlanningWithFallback(
        command: String,
        normalizedCommand: String,
        detectedLanguage: String,
        screenPrompt: String,
        installedAppsHint: String,
        stepIndex: Int,
        previousActionsSummary: String,
        keysInOrder: List<ApiKeyEntry>,
        fallbackScreenshot: Bitmap? = null,
        preferStrongerModel: Boolean = false,
        preferRaceMode: Boolean = false,
        timeoutSeconds: Long = if (fallbackScreenshot != null) HEAVY_VISION_TIMEOUT_SECONDS else PLANNING_TIMEOUT_SECONDS,
        onKeyModelAutoUpdated: (keyId: String, models: List<String>, newModel: String, caps: Map<String, ModelCapabilities>) -> Unit = { _, _, _, _ -> },
        onKeyCapabilitiesDetected: (keyId: String, modelId: String, caps: ModelCapabilities) -> Unit = { _, _, _ -> },
        onKeySuccess: (keyId: String, latencyMs: Long) -> Unit = { _, _ -> },
        onKeyHttpFailure: (keyId: String, isRateLimit: Boolean, retryAfterMs: Long?, isBillingError: Boolean, isInvalidKey: Boolean, error: String) -> Unit = { _, _, _, _, _, _ -> }
    ): Result<PlannerCallTrace> {
        val userPrompt = buildString {
            appendLine("Original user utterance ($detectedLanguage): $command")
            if (normalizedCommand != command) {
                appendLine("Normalized Tanglish/Tamil meaning: $normalizedCommand")
            }
            appendLine("Execution step index: ${stepIndex + 1}")
            if (previousActionsSummary.isNotBlank()) {
                appendLine("Completed steps so far: $previousActionsSummary")
            }
            if (installedAppsHint.isNotBlank()) {
                appendLine("Installed apps on phone: $installedAppsHint")
            }
            appendLine()
            append(screenPrompt)
        }

        if (keysInOrder.isEmpty()) {
            return planWithFirebaseAiLogic(userPrompt, fallbackScreenshot, timeoutSeconds)
        }

        // Optional Race Mode when 2+ eligible keys exist
        if (preferRaceMode && keysInOrder.size >= 2) {
            val raceRes = executeRaceTopTwo(
                first = keysInOrder[0],
                second = keysInOrder[1],
                userPrompt = userPrompt,
                fallbackScreenshot = fallbackScreenshot,
                preferStrongerModel = preferStrongerModel,
                timeoutSeconds = timeoutSeconds,
                onKeyModelAutoUpdated = onKeyModelAutoUpdated,
                onKeyCapabilitiesDetected = onKeyCapabilitiesDetected,
                onKeySuccess = onKeySuccess,
                onKeyHttpFailure = onKeyHttpFailure
            )
            if (raceRes.isSuccess) return raceRes
        }

        val startFromIdx = if (preferRaceMode && keysInOrder.size >= 2) 2 else 0
        val errors = mutableListOf<String>()
        for (idx in startFromIdx until keysInOrder.size) {
            val entry = keysInOrder[idx]
            val callStart = System.currentTimeMillis()
            val res = executeForSingleKeyWithModelAutoHeal(
                entry = entry,
                userPrompt = userPrompt,
                systemInstruction = universalSystemPrompt,
                fallbackScreenshot = fallbackScreenshot,
                preferStrongerModel = preferStrongerModel,
                timeoutSeconds = timeoutSeconds,
                onKeyModelAutoUpdated = onKeyModelAutoUpdated,
                onKeyCapabilitiesDetected = onKeyCapabilitiesDetected
            )
            val elapsed = (System.currentTimeMillis() - callStart).coerceAtLeast(1L)
            if (res.isSuccess) {
                onKeySuccess(entry.id, elapsed)
                val trace = res.getOrThrow()
                return Result.success(trace.copy(latencyMs = elapsed, keyLabelUsed = entry.label))
            }
            val err = res.exceptionOrNull()
            val httpEx = err as? ProviderHttpException
            val errMsg = ApiKeyVault.maskKeyInText(
                err?.localizedMessage ?: err?.message ?: "Unknown API error",
                entry.apiKey
            )
            val code = httpEx?.statusCode ?: 0
            val isInvalid = httpEx?.isInvalidKey == true || code == 401 || code == 403
            val isRate = httpEx?.isRateLimit == true || isRateLimitError(code, errMsg)
            val isBill = httpEx?.isBillingError == true || isBillingError(code, errMsg)
            errors.add("${entry.label} (${entry.provider.label}): $errMsg")
            onKeyHttpFailure(entry.id, isRate, httpEx?.retryAfterMs, isBill, isInvalid, errMsg)
        }

        return Result.failure(
            IllegalStateException(errors.joinToString("\n• ", prefix = "All API keys failed:\n• "))
        )
    }

    /**
     * Compatibility alias preserved for existing callers.
     */
    suspend fun planWithMultiKeyFallback(
        command: String,
        screenPrompt: String,
        installedAppsHint: String,
        stepIndex: Int,
        previousActionsSummary: String,
        keysInOrder: List<ApiKeyEntry>,
        fallbackScreenshot: Bitmap? = null,
        preferStrongerModel: Boolean = false,
        onKeyModelAutoUpdated: (keyId: String, models: List<String>, newModel: String, caps: Map<String, ModelCapabilities>) -> Unit = { _, _, _, _ -> },
        onKeyCapabilitiesDetected: (keyId: String, modelId: String, caps: ModelCapabilities) -> Unit = { _, _, _ -> },
        onKeyHttpFailure: (keyId: String, isRateLimit: Boolean, retryAfterMs: Long?, isBillingError: Boolean, error: String) -> Unit = { _, _, _, _, _ -> }
    ): Result<PlannerCallTrace> {
        return runPlanningWithFallback(
            command = command,
            normalizedCommand = command,
            detectedLanguage = "en",
            screenPrompt = screenPrompt,
            installedAppsHint = installedAppsHint,
            stepIndex = stepIndex,
            previousActionsSummary = previousActionsSummary,
            keysInOrder = keysInOrder,
            fallbackScreenshot = fallbackScreenshot,
            preferStrongerModel = preferStrongerModel,
            onKeyModelAutoUpdated = onKeyModelAutoUpdated,
            onKeyCapabilitiesDetected = onKeyCapabilitiesDetected,
            onKeyHttpFailure = { keyId, isRate, retryMs, isBill, _, error ->
                onKeyHttpFailure(keyId, isRate, retryMs, isBill, error)
            }
        )
    }

    private suspend fun executeRaceTopTwo(
        first: ApiKeyEntry,
        second: ApiKeyEntry,
        userPrompt: String,
        fallbackScreenshot: Bitmap?,
        preferStrongerModel: Boolean,
        timeoutSeconds: Long,
        onKeyModelAutoUpdated: (String, List<String>, String, Map<String, ModelCapabilities>) -> Unit,
        onKeyCapabilitiesDetected: (String, String, ModelCapabilities) -> Unit,
        onKeySuccess: (String, Long) -> Unit,
        onKeyHttpFailure: (String, Boolean, Long?, Boolean, Boolean, String) -> Unit
    ): Result<PlannerCallTrace> = coroutineScope {
        val winner = CompletableDeferred<PlannerCallTrace>()
        val candidates = listOf(first, second)
        val jobs = candidates.map { entry ->
            async(Dispatchers.IO) {
                val started = System.currentTimeMillis()
                val res = executeForSingleKeyWithModelAutoHeal(
                    entry = entry,
                    userPrompt = userPrompt,
                    systemInstruction = universalSystemPrompt,
                    fallbackScreenshot = fallbackScreenshot,
                    preferStrongerModel = preferStrongerModel,
                    timeoutSeconds = timeoutSeconds,
                    onKeyModelAutoUpdated = onKeyModelAutoUpdated,
                    onKeyCapabilitiesDetected = onKeyCapabilitiesDetected
                )
                val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                if (res.isSuccess) {
                    val trace = res.getOrThrow().copy(latencyMs = elapsed, keyLabelUsed = entry.label)
                    if (winner.complete(trace)) {
                        onKeySuccess(entry.id, elapsed)
                    }
                } else {
                    val err = res.exceptionOrNull()
                    val httpEx = err as? ProviderHttpException
                    val msg = ApiKeyVault.maskKeyInText(err?.localizedMessage ?: "Error", entry.apiKey)
                    val code = httpEx?.statusCode ?: 0
                    onKeyHttpFailure(
                        entry.id,
                        httpEx?.isRateLimit == true || isRateLimitError(code, msg),
                        httpEx?.retryAfterMs,
                        httpEx?.isBillingError == true || isBillingError(code, msg),
                        httpEx?.isInvalidKey == true || code == 401 || code == 403,
                        msg
                    )
                }
                res
            }
        }

        val watchdog = async {
            val allResults = jobs.map { runCatching { it.await() }.getOrElse { Result.failure(it) } }
            if (!winner.isCompleted) {
                val firstErr = allResults.firstNotNullOfOrNull { it.exceptionOrNull() }
                    ?: IllegalStateException("Both race keys failed")
                winner.completeExceptionally(firstErr)
            }
        }

        return@coroutineScope try {
            val won = winner.await()
            jobs.forEach { if (it.isActive) it.cancel() }
            watchdog.cancel()
            Result.success(won)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Used when fuzzy screen matching confidence < 0.6: asks the LLM to pick 1 of top 3 candidates.
     */
    suspend fun chooseBestCandidateAmongTop3(
        targetQuery: String,
        candidates: List<ScreenCandidate>,
        keysInOrder: List<ApiKeyEntry>
    ): Int? {
        if (candidates.isEmpty() || keysInOrder.isEmpty()) return null
        val prompt = buildString {
            appendLine("The user wants to tap \"$targetQuery\".")
            appendLine("Which candidate (1, 2, or 3) best matches? Reply ONLY {\"pick\": 1} (or 0 if none).")
            candidates.take(3).forEachIndexed { idx, c ->
                appendLine("${idx + 1}. label=\"${c.label}\" source=${c.source} viewId=${c.viewId ?: ""} bounds=${c.bounds.flattenToString()}")
            }
        }
        val entry = keysInOrder.first()
        val res = callSingleRawPrompt(entry, "You pick UI targets accurately. Output JSON only: {\"pick\":1}", prompt, 10L)
        val raw = res.getOrNull() ?: return null
        return runCatching {
            val clean = extractJsonObject(raw)
            val pick = JSONObject(clean).optInt("pick", 0)
            if (pick in 1..candidates.size) pick - 1 else null
        }.getOrNull()
    }

    private suspend fun callSingleRawPrompt(
        entry: ApiKeyEntry,
        sysPrompt: String,
        userPrompt: String,
        timeoutSeconds: Long
    ): Result<String> {
        val provider = resolveProvider(entry.provider, entry.apiKey, entry.customBaseUrl)
        val baseUrl = resolveBaseUrl(provider, entry.customBaseUrl)
        val modelId = entry.selectedModel.ifBlank { provider.defaultModel }
        if (modelId.isBlank()) return Result.failure(IllegalStateException("No model"))
        val caps = entry.modelCapabilities[modelId] ?: ModelCapabilities()
        return executeProviderRequest(
            provider = provider,
            apiKey = entry.apiKey,
            modelId = modelId,
            baseUrl = baseUrl,
            authStyle = entry.authStyle,
            caps = caps,
            systemPromptText = sysPrompt,
            userPrompt = userPrompt,
            fallbackScreenshot = null,
            timeoutSeconds = timeoutSeconds
        ).map { it.second }
    }

    private suspend fun executeForSingleKeyWithModelAutoHeal(
        entry: ApiKeyEntry,
        userPrompt: String,
        systemInstruction: String,
        fallbackScreenshot: Bitmap?,
        preferStrongerModel: Boolean,
        timeoutSeconds: Long,
        onKeyModelAutoUpdated: (keyId: String, models: List<String>, newModel: String, caps: Map<String, ModelCapabilities>) -> Unit,
        onKeyCapabilitiesDetected: (keyId: String, modelId: String, caps: ModelCapabilities) -> Unit
    ): Result<PlannerCallTrace> {
        val resolvedProvider = resolveProvider(entry.provider, entry.apiKey, entry.customBaseUrl)
        if (resolvedProvider == AiProvider.AUTO) {
            return Result.failure(IllegalStateException("Provider could not be resolved for ${entry.label}."))
        }

        val conflict = ApiKeyVault.detectConflictingPrefixProvider(entry.apiKey, resolvedProvider)
        if (conflict != null) {
            return Result.failure(
                IllegalStateException("Guard blocked: key prefix matches ${conflict.label}, not ${resolvedProvider.label}.")
            )
        }

        val baseUrl = resolveBaseUrl(resolvedProvider, entry.customBaseUrl)
        var candidateModels = entry.availableModels.toMutableList()
        var cachedCaps = entry.modelCapabilities.toMutableMap()

        val baseSelectedModel: String = entry.selectedModel.trim().takeUnless {
            it.isEmpty() || it.contains("gemini-2.", true) || it.contains("gemini-1.", true) || it.contains("gemini-3.8", true)
        } ?: run {
            val fetched = fetchAvailableModelsDetailed(
                provider = resolvedProvider,
                apiKey = entry.apiKey,
                customBaseUrl = baseUrl,
                authStyle = entry.authStyle
            ).getOrNull()
            if (fetched != null && fetched.models.isNotEmpty()) {
                candidateModels = fetched.models.toMutableList()
                cachedCaps.putAll(fetched.capabilities)
                onKeyModelAutoUpdated(entry.id, candidateModels, fetched.fastModel, cachedCaps)
                fetched.fastModel
            } else {
                resolvedProvider.defaultModel
            }
        }

        if (baseSelectedModel.isBlank()) {
            return Result.failure(IllegalStateException("No available models returned for ${entry.label}."))
        }

        var activeModel = if (preferStrongerModel) {
            pickStrongerModel(resolvedProvider, candidateModels, baseSelectedModel) ?: baseSelectedModel
        } else {
            baseSelectedModel
        }

        val triedModels = linkedSetOf<String>()
        while (true) {
            triedModels.add(activeModel)
            val caps = cachedCaps[activeModel] ?: inferCapabilitiesFromMetadata(
                resolvedProvider,
                activeModel,
                JSONObject()
            ).also {
                cachedCaps[activeModel] = it
                onKeyCapabilitiesDetected(entry.id, activeModel, it)
            }

            // Use vision ONLY when model supports it
            val screenshotForCall = if (caps.supportsVision) fallbackScreenshot else null

            val attemptResult = callWithJsonRepairRetry(
                provider = resolvedProvider,
                apiKey = entry.apiKey,
                modelId = activeModel,
                baseUrl = baseUrl,
                authStyle = entry.authStyle,
                caps = caps,
                systemInstruction = systemInstruction,
                userPrompt = userPrompt,
                fallbackScreenshot = screenshotForCall,
                keyId = entry.id,
                timeoutSeconds = timeoutSeconds
            )

            if (attemptResult.isSuccess) {
                val trace = attemptResult.getOrThrow()
                return Result.success(
                    trace.copy(
                        usedModelId = activeModel,
                        updatedModelId = if (!preferStrongerModel && activeModel != entry.selectedModel) activeModel else null,
                        detectedCapabilities = caps
                    )
                )
            }

            val err = attemptResult.exceptionOrNull()
            val statusCode = (err as? ProviderHttpException)?.statusCode
            val msg = err?.message.orEmpty()

            if (statusCode == 400 && caps.supportsJsonMode &&
                (msg.contains("response_format", true) || msg.contains("json_object", true) || msg.contains("responseMimeType", true))
            ) {
                val updatedCaps = caps.copy(supportsJsonMode = false)
                cachedCaps[activeModel] = updatedCaps
                onKeyCapabilitiesDetected(entry.id, activeModel, updatedCaps)
                val retryNoJsonMode = callWithJsonRepairRetry(
                    provider = resolvedProvider,
                    apiKey = entry.apiKey,
                    modelId = activeModel,
                    baseUrl = baseUrl,
                    authStyle = entry.authStyle,
                    caps = updatedCaps,
                    systemInstruction = systemInstruction,
                    userPrompt = userPrompt,
                    fallbackScreenshot = screenshotForCall,
                    keyId = entry.id,
                    timeoutSeconds = timeoutSeconds
                )
                if (retryNoJsonMode.isSuccess) return retryNoJsonMode
            }

            val isModelUnavailable = statusCode == 404 ||
                msg.contains("no longer available", true) ||
                msg.contains("deprecated", true) ||
                msg.contains("model_not_found", true) ||
                msg.contains("does not exist", true) ||
                msg.contains("not supported for", true)

            if (!isModelUnavailable) {
                return attemptResult
            }

            if (candidateModels.none { it !in triedModels }) {
                val refreshed = fetchAvailableModelsDetailed(
                    provider = resolvedProvider,
                    apiKey = entry.apiKey,
                    customBaseUrl = baseUrl,
                    authStyle = entry.authStyle
                ).getOrNull()
                if (refreshed != null) {
                    refreshed.models.forEach { if (it !in candidateModels) candidateModels.add(it) }
                    cachedCaps.putAll(refreshed.capabilities)
                }
            }

            val nextModel = candidateModels.firstOrNull { it !in triedModels }
                ?: return attemptResult

            Log.w(TAG, "Model $activeModel unavailable ($msg). Auto-switching to $nextModel")
            onKeyModelAutoUpdated(entry.id, candidateModels.toList(), nextModel, cachedCaps)
            activeModel = nextModel
        }
    }

    private suspend fun callWithJsonRepairRetry(
        provider: AiProvider,
        apiKey: String,
        modelId: String,
        baseUrl: String,
        authStyle: AuthStyle,
        caps: ModelCapabilities,
        systemInstruction: String,
        userPrompt: String,
        fallbackScreenshot: Bitmap?,
        keyId: String,
        timeoutSeconds: Long
    ): Result<PlannerCallTrace> {
        val rawCallResult = callProviderWithRetry(
            provider = provider,
            apiKey = apiKey,
            modelId = modelId,
            baseUrl = baseUrl,
            authStyle = authStyle,
            caps = caps,
            systemInstruction = systemInstruction,
            userPrompt = userPrompt,
            fallbackScreenshot = fallbackScreenshot,
            timeoutSeconds = timeoutSeconds
        )
        if (rawCallResult.isFailure) {
            return Result.failure(rawCallResult.exceptionOrNull() ?: IllegalStateException("Provider call failed"))
        }

        val (sentJson, rawText, engineLabel) = rawCallResult.getOrThrow()
        val parsed = runCatching {
            parseAndValidatePlanJson(rawText, engineLabel)
        }
        if (parsed.isSuccess) {
            return Result.success(
                PlannerCallTrace(
                    plan = parsed.getOrThrow(),
                    sentPromptJson = sentJson,
                    rawReceivedJson = rawText,
                    keyEntryIdUsed = keyId,
                    usedModelId = modelId
                )
            )
        }

        val parseError = parsed.exceptionOrNull()?.localizedMessage ?: "Invalid JSON structure"
        val repairPrompt = """
            Your previous response could not be parsed ($parseError):
            $rawText

            Fix it and output ONLY a valid JSON object matching:
            {"actions":[{"action":"open_app|search|tap_text|type|scroll|select_result|confirm|back|wait_for|speak","target":"...","text":"...","expectedResult":"..."}],"reply":"short reply","done":true}
        """.trimIndent()

        val repairResult = callProviderWithRetry(
            provider = provider,
            apiKey = apiKey,
            modelId = modelId,
            baseUrl = baseUrl,
            authStyle = authStyle,
            caps = caps,
            systemInstruction = systemInstruction,
            userPrompt = repairPrompt,
            fallbackScreenshot = null,
            timeoutSeconds = timeoutSeconds
        )
        if (repairResult.isFailure) {
            return Result.failure(
                IllegalStateException("Malformed JSON ($parseError), and repair call failed: ${repairResult.exceptionOrNull()?.localizedMessage}")
            )
        }

        val (repairSent, repairedRaw, repairEngine) = repairResult.getOrThrow()
        return runCatching {
            val repairedPlan = parseAndValidatePlanJson(repairedRaw, repairEngine)
            PlannerCallTrace(
                plan = repairedPlan,
                sentPromptJson = "$sentJson\n\n--- JSON REPAIR ---\n$repairSent",
                rawReceivedJson = repairedRaw,
                keyEntryIdUsed = keyId,
                usedModelId = modelId
            )
        }
    }

    private suspend fun callProviderWithRetry(
        provider: AiProvider,
        apiKey: String,
        modelId: String,
        baseUrl: String,
        authStyle: AuthStyle,
        caps: ModelCapabilities,
        systemInstruction: String,
        userPrompt: String,
        fallbackScreenshot: Bitmap?,
        timeoutSeconds: Long
    ): Result<Triple<String, String, String>> {
        // Up to 3 attempts on 5xx / overloaded / connection reset (with fresh connection on reset)
        var backoffMs = 1000L
        var lastResult: Result<Triple<String, String, String>>? = null
        for (attempt in 1..3) {
            val res = try {
                withTimeout(timeoutSeconds * 1000L) {
                    executeProviderRequest(
                        provider = provider,
                        apiKey = apiKey,
                        modelId = modelId,
                        baseUrl = baseUrl,
                        authStyle = authStyle,
                        caps = caps,
                        systemPromptText = systemInstruction,
                        userPrompt = userPrompt,
                        fallbackScreenshot = fallbackScreenshot,
                        timeoutSeconds = timeoutSeconds
                    )
                }
            } catch (e: TimeoutCancellationException) {
                evictConnections()
                Result.failure(ProviderHttpException(0, "Request timed out (${timeoutSeconds}s)", baseUrl))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }

            if (res.isSuccess) return res
            lastResult = res

            val err = res.exceptionOrNull()
            val httpEx = err as? ProviderHttpException
            val code = httpEx?.statusCode ?: 0
            val msg = err?.message.orEmpty()

            // Immediately return non-retryable key/rate/billing/404 errors so outer router handles them fast
            if (httpEx?.isInvalidKey == true || code == 401 || code == 403 || code == 404 ||
                httpEx?.isBillingError == true || httpEx?.isRateLimit == true || code == 429
            ) {
                return res
            }

            val isOverloadedOrServer = code in 500..599 || msg.contains("overloaded", true)
            val isNetworkReset = code == 0 ||
                msg.contains("reset", true) ||
                msg.contains("stream", true) ||
                msg.contains("EOF", true) ||
                msg.contains("timeout", true)

            if (isNetworkReset) {
                evictConnections()
                // Retry network/connection-reset ONCE with a fresh connection cleanly
                if (attempt >= 2) return res
                delay(300L)
                continue
            }

            if (!isOverloadedOrServer || attempt == 3) {
                return res
            }
            val jitter = Random.nextLong(50L, 350L)
            delay(backoffMs + jitter)
            backoffMs *= 2
        }
        return lastResult ?: Result.failure(IllegalStateException("Provider request failed after retries"))
    }

    private suspend fun executeProviderRequest(
        provider: AiProvider,
        apiKey: String,
        modelId: String,
        baseUrl: String,
        authStyle: AuthStyle,
        caps: ModelCapabilities,
        systemPromptText: String,
        userPrompt: String,
        fallbackScreenshot: Bitmap?,
        timeoutSeconds: Long
    ): Result<Triple<String, String, String>> {
        return when {
            provider == AiProvider.GEMINI || (provider == AiProvider.CUSTOM && baseUrl.contains("generativelanguage.googleapis.com", true)) ->
                callGeminiInteractionsWithGenerateFallback(
                    apiKey = apiKey,
                    modelId = modelId,
                    baseUrl = baseUrl,
                    authStyle = authStyle,
                    systemPromptText = systemPromptText,
                    userPrompt = userPrompt,
                    fallbackScreenshot = fallbackScreenshot,
                    timeoutSeconds = timeoutSeconds
                )

            provider == AiProvider.ANTHROPIC ->
                callAnthropicRest(
                    apiKey = apiKey,
                    modelId = modelId,
                    baseUrl = baseUrl,
                    systemPromptText = systemPromptText,
                    userPrompt = userPrompt,
                    fallbackScreenshot = fallbackScreenshot,
                    timeoutSeconds = timeoutSeconds
                )

            else ->
                callOpenAiCompatibleRest(
                    provider = provider,
                    apiKey = apiKey,
                    modelId = modelId,
                    baseUrl = baseUrl,
                    authStyle = authStyle,
                    useJsonMode = caps.supportsJsonMode,
                    systemPromptText = systemPromptText,
                    userPrompt = userPrompt,
                    fallbackScreenshot = fallbackScreenshot,
                    timeoutSeconds = timeoutSeconds
                )
        }
    }

    private suspend fun callGeminiInteractionsWithGenerateFallback(
        apiKey: String,
        modelId: String,
        baseUrl: String,
        authStyle: AuthStyle,
        systemPromptText: String,
        userPrompt: String,
        fallbackScreenshot: Bitmap?,
        timeoutSeconds: Long
    ): Result<Triple<String, String, String>> = withContext(Dispatchers.IO) {
        if (fallbackScreenshot == null) {
            val interRes = tryGeminiInteractionsApi(
                apiKey, modelId, baseUrl, authStyle, systemPromptText, userPrompt, timeoutSeconds
            )
            if (interRes.isSuccess) return@withContext interRes
            val httpErr = interRes.exceptionOrNull() as? ProviderHttpException
            // If Interactions API reports invalid key/rate/billing, propagate immediately instead of retrying generateContent needlessly
            if (httpErr != null && (httpErr.isInvalidKey || httpErr.isRateLimit || httpErr.isBillingError)) {
                return@withContext interRes
            }
        }
        callGeminiGenerateContentRest(
            apiKey, modelId, baseUrl, authStyle, systemPromptText, userPrompt, fallbackScreenshot, timeoutSeconds
        )
    }

    private fun tryGeminiInteractionsApi(
        apiKey: String,
        modelId: String,
        baseUrl: String,
        authStyle: AuthStyle,
        systemPromptText: String,
        userPrompt: String,
        timeoutSeconds: Long
    ): Result<Triple<String, String, String>> {
        val endpoint = "$baseUrl/interactions"
        val bodyJson = JSONObject().apply {
            put("model", modelId)
            put("system_instruction", systemPromptText)
            put("input", userPrompt)
            put("generation_config", JSONObject().put("temperature", 0.2))
        }
        val bodyStr = bodyJson.toString()
        val reqBuilder = Request.Builder()
            .url(endpoint)
            .addHeader("Content-Type", "application/json")
        applyAuthHeaders(reqBuilder, AiProvider.GEMINI, authStyle, apiKey)
        reqBuilder.post(bodyStr.toRequestBody("application/json; charset=utf-8".toMediaType()))

        return try {
            clientFor(timeoutSeconds).newCall(reqBuilder.build()).execute().use { resp ->
                val respStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val masked = ApiKeyVault.maskKeyInText(extractErrorMessage(respStr, resp.code), apiKey)
                    return Result.failure(
                        ProviderHttpException(
                            statusCode = resp.code,
                            message = masked,
                            endpointUrl = endpoint,
                            retryAfterMs = parseRetryAfterMs(resp.header("Retry-After")),
                            isRateLimit = isRateLimitError(resp.code, masked),
                            isBillingError = isBillingError(resp.code, masked),
                            isInvalidKey = (resp.code == 401 || resp.code == 403)
                        )
                    )
                }
                val text = extractTextFromInteractionsResponse(respStr)
                if (text.isBlank()) {
                    return Result.failure(IllegalStateException("Gemini Interactions returned empty text."))
                }
                Result.success(Triple(bodyStr, text, "Gemini Interactions ($modelId)"))
            }
        } catch (e: IOException) {
            evictConnections()
            Result.failure(ProviderHttpException(0, e.localizedMessage ?: "Connection reset", endpoint))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun extractTextFromInteractionsResponse(respStr: String): String {
        val root = JSONObject(respStr)
        root.optJSONArray("outputs")?.let { outputs ->
            for (i in outputs.length() - 1 downTo 0) {
                val item = outputs.optJSONObject(i) ?: continue
                val t = item.optString("text", "")
                if (t.isNotBlank()) return t
            }
        }
        root.optJSONArray("steps")?.let { steps ->
            for (i in steps.length() - 1 downTo 0) {
                val step = steps.optJSONObject(i) ?: continue
                val content = step.optJSONArray("content") ?: continue
                for (j in 0 until content.length()) {
                    val c = content.optJSONObject(j) ?: continue
                    val t = c.optString("text", "")
                    if (t.isNotBlank()) return t
                }
            }
        }
        return ""
    }

    private suspend fun callGeminiGenerateContentRest(
        apiKey: String,
        modelId: String,
        baseUrl: String,
        authStyle: AuthStyle,
        systemPromptText: String,
        userPrompt: String,
        fallbackScreenshot: Bitmap?,
        timeoutSeconds: Long
    ): Result<Triple<String, String, String>> = withContext(Dispatchers.IO) {
        val endpoint = "$baseUrl/models/$modelId:generateContent"
        try {
            val partsArray = JSONArray().apply {
                put(JSONObject().put("text", userPrompt))
                if (fallbackScreenshot != null) {
                    put(
                        JSONObject().put(
                            "inline_data",
                            JSONObject()
                                .put("mime_type", "image/jpeg")
                                .put("data", bitmapToJpegBase64(fallbackScreenshot))
                        )
                    )
                }
            }

            val bodyJson = JSONObject().apply {
                put(
                    "system_instruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPromptText)))
                )
                put(
                    "contents",
                    JSONArray().put(JSONObject().put("role", "user").put("parts", partsArray))
                )
                put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", 0.2)
                        .put("responseMimeType", "application/json")
                )
            }
            val sanitizedLogJson = JSONObject(bodyJson.toString()).apply {
                if (fallbackScreenshot != null) put("screenshot_attached", true)
            }.toString()

            val reqBuilder = Request.Builder()
                .url(endpoint)
                .addHeader("Content-Type", "application/json")
            applyAuthHeaders(reqBuilder, AiProvider.GEMINI, authStyle, apiKey)
            reqBuilder.post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))

            clientFor(timeoutSeconds).newCall(reqBuilder.build()).execute().use { resp ->
                val respStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val masked = ApiKeyVault.maskKeyInText(extractErrorMessage(respStr, resp.code), apiKey)
                    return@withContext Result.failure(
                        ProviderHttpException(
                            statusCode = resp.code,
                            message = masked,
                            endpointUrl = endpoint,
                            retryAfterMs = parseRetryAfterMs(resp.header("Retry-After")),
                            isRateLimit = isRateLimitError(resp.code, masked),
                            isBillingError = isBillingError(resp.code, masked),
                            isInvalidKey = (resp.code == 401 || resp.code == 403)
                        )
                    )
                }
                val text = JSONObject(respStr)
                    .optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?.optJSONObject(0)
                    ?.optString("text")
                    .orEmpty()
                if (text.isBlank()) {
                    return@withContext Result.failure(IllegalStateException("Gemini generateContent returned empty response."))
                }
                Result.success(Triple(sanitizedLogJson, text, "Gemini ($modelId)"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            evictConnections()
            val masked = ApiKeyVault.maskKeyInText(e.localizedMessage ?: "Gemini connection reset.", apiKey)
            Result.failure(ProviderHttpException(0, masked, endpoint))
        } catch (e: Exception) {
            Log.e(TAG, "Gemini REST call failed", e)
            val masked = ApiKeyVault.maskKeyInText(e.localizedMessage ?: "Gemini call failed.", apiKey)
            Result.failure(ProviderHttpException(0, masked, endpoint))
        }
    }

    private suspend fun callOpenAiCompatibleRest(
        provider: AiProvider,
        apiKey: String,
        modelId: String,
        baseUrl: String,
        authStyle: AuthStyle,
        useJsonMode: Boolean,
        systemPromptText: String,
        userPrompt: String,
        fallbackScreenshot: Bitmap?,
        timeoutSeconds: Long
    ): Result<Triple<String, String, String>> = withContext(Dispatchers.IO) {
        val endpoint = if (baseUrl.endsWith("/chat/completions")) baseUrl else "$baseUrl/chat/completions"
        try {
            val userContent: Any = if (fallbackScreenshot != null) {
                val b64 = bitmapToJpegBase64(fallbackScreenshot)
                JSONArray()
                    .put(JSONObject().put("type", "text").put("text", userPrompt))
                    .put(
                        JSONObject()
                            .put("type", "image_url")
                            .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64"))
                    )
            } else {
                userPrompt
            }

            val messages = JSONArray()
                .put(JSONObject().put("role", "system").put("content", systemPromptText))
                .put(JSONObject().put("role", "user").put("content", userContent))

            val bodyJson = JSONObject().apply {
                put("model", modelId)
                put("messages", messages)
                put("temperature", 0.2)
                if (useJsonMode) {
                    put("response_format", JSONObject().put("type", "json_object"))
                }
            }

            val reqBuilder = Request.Builder()
                .url(endpoint)
                .addHeader("Content-Type", "application/json")
            applyAuthHeaders(reqBuilder, provider, authStyle, apiKey)
            reqBuilder.post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))

            clientFor(timeoutSeconds).newCall(reqBuilder.build()).execute().use { resp ->
                val respStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val masked = ApiKeyVault.maskKeyInText(extractErrorMessage(respStr, resp.code), apiKey)
                    return@withContext Result.failure(
                        ProviderHttpException(
                            statusCode = resp.code,
                            message = masked,
                            endpointUrl = endpoint,
                            retryAfterMs = parseRetryAfterMs(resp.header("Retry-After")),
                            isRateLimit = isRateLimitError(resp.code, masked),
                            isBillingError = isBillingError(resp.code, masked),
                            isInvalidKey = (resp.code == 401 || resp.code == 403)
                        )
                    )
                }
                val text = JSONObject(respStr)
                    .optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content")
                    .orEmpty()
                if (text.isBlank()) {
                    return@withContext Result.failure(IllegalStateException("${provider.label} returned empty response."))
                }
                val logBody = JSONObject().put("model", modelId).put("endpoint", endpoint).put("prompt", userPrompt).toString()
                Result.success(Triple(logBody, text, "${provider.label} ($modelId)"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            evictConnections()
            val masked = ApiKeyVault.maskKeyInText(e.localizedMessage ?: "${provider.label} connection reset.", apiKey)
            Result.failure(ProviderHttpException(0, masked, endpoint))
        } catch (e: Exception) {
            Log.e(TAG, "${provider.label} REST call failed", e)
            val masked = ApiKeyVault.maskKeyInText(e.localizedMessage ?: "${provider.label} connection failed.", apiKey)
            Result.failure(ProviderHttpException(0, masked, endpoint))
        }
    }

    private suspend fun callAnthropicRest(
        apiKey: String,
        modelId: String,
        baseUrl: String,
        systemPromptText: String,
        userPrompt: String,
        fallbackScreenshot: Bitmap?,
        timeoutSeconds: Long
    ): Result<Triple<String, String, String>> = withContext(Dispatchers.IO) {
        val endpoint = if (baseUrl.endsWith("/messages")) baseUrl else "$baseUrl/messages"
        try {
            val contentArray = JSONArray().apply {
                if (fallbackScreenshot != null) {
                    put(
                        JSONObject()
                            .put("type", "image")
                            .put(
                                "source",
                                JSONObject()
                                    .put("type", "base64")
                                    .put("media_type", "image/jpeg")
                                    .put("data", bitmapToJpegBase64(fallbackScreenshot))
                            )
                    )
                }
                put(JSONObject().put("type", "text").put("text", userPrompt))
            }

            val bodyJson = JSONObject().apply {
                put("model", modelId)
                put("max_tokens", 900)
                put("system", systemPromptText)
                put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", contentArray)))
            }

            val request = Request.Builder()
                .url(endpoint)
                .addHeader("x-api-key", apiKey.trim())
                .addHeader("anthropic-version", "2023-06-01")
                .addHeader("Content-Type", "application/json")
                .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            clientFor(timeoutSeconds).newCall(request).execute().use { resp ->
                val respStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val masked = ApiKeyVault.maskKeyInText(extractErrorMessage(respStr, resp.code), apiKey)
                    return@withContext Result.failure(
                        ProviderHttpException(
                            statusCode = resp.code,
                            message = masked,
                            endpointUrl = endpoint,
                            retryAfterMs = parseRetryAfterMs(resp.header("Retry-After")),
                            isRateLimit = isRateLimitError(resp.code, masked),
                            isBillingError = isBillingError(resp.code, masked),
                            isInvalidKey = (resp.code == 401 || resp.code == 403)
                        )
                    )
                }
                val text = JSONObject(respStr)
                    .optJSONArray("content")
                    ?.optJSONObject(0)
                    ?.optString("text")
                    .orEmpty()
                if (text.isBlank()) {
                    return@withContext Result.failure(IllegalStateException("Anthropic returned empty response."))
                }
                val logBody = JSONObject().put("model", modelId).put("endpoint", endpoint).put("prompt", userPrompt).toString()
                Result.success(Triple(logBody, text, "Anthropic ($modelId)"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            evictConnections()
            val masked = ApiKeyVault.maskKeyInText(e.localizedMessage ?: "Anthropic connection reset.", apiKey)
            Result.failure(ProviderHttpException(0, masked, endpoint))
        } catch (e: Exception) {
            Log.e(TAG, "Anthropic REST call failed", e)
            val masked = ApiKeyVault.maskKeyInText(e.localizedMessage ?: "Anthropic connection failed.", apiKey)
            Result.failure(ProviderHttpException(0, masked, endpoint))
        }
    }

    private suspend fun planWithFirebaseAiLogic(
        userPrompt: String,
        fallbackScreenshot: Bitmap?,
        timeoutSeconds: Long
    ): Result<PlannerCallTrace> {
        return try {
            val response = withTimeout(timeoutSeconds * 1000L) {
                if (fallbackScreenshot != null) {
                    firebaseModel.generateContent(
                        content {
                            image(fallbackScreenshot)
                            text("$userPrompt\nNote: Accessibility tree & ML Kit OCR were empty, so a downscaled screenshot is attached.")
                        }
                    )
                } else {
                    firebaseModel.generateContent(userPrompt)
                }
            }
            val jsonText = response.text
            if (jsonText.isNullOrBlank()) {
                return Result.failure(IllegalStateException("Firebase AI returned an empty response."))
            }
            val plan = parseAndValidatePlanJson(jsonText, "Firebase AI (gemini-3.5-flash-lite)")
            Result.success(
                PlannerCallTrace(
                    plan = plan,
                    sentPromptJson = userPrompt,
                    rawReceivedJson = jsonText,
                    usedModelId = "gemini-3.5-flash-lite"
                )
            )
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("Timed out waiting for Firebase AI (${timeoutSeconds}s)."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI failed", e)
            val msg = e.localizedMessage ?: "Firebase AI failed."
            val friendly = if (msg.contains("403") || msg.contains("App Check", ignoreCase = true)) {
                "No free/allowed API key available (App Check rejected sideloaded APK). Add a key in API Corner."
            } else {
                msg
            }
            Result.failure(IllegalStateException(friendly))
        }
    }

    private suspend fun <T> withRetry(
        maxAttempts: Int = 2,
        block: suspend () -> Result<T>
    ): Result<T> {
        var backoffMs = 800L
        var lastResult: Result<T>? = null
        for (attempt in 1..maxAttempts) {
            val res = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (res.isSuccess) return res
            lastResult = res
            val err = res.exceptionOrNull()
            val code = (err as? ProviderHttpException)?.statusCode
            val isBill = (err as? ProviderHttpException)?.isBillingError == true
            val isInvalid = (err as? ProviderHttpException)?.isInvalidKey == true
            val retryable = !isBill && !isInvalid && (code == null || code == 0 || code in 500..599)
            if (!retryable || attempt == maxAttempts) {
                return res
            }
            delay(backoffMs)
            backoffMs *= 2
        }
        return lastResult ?: Result.failure(IllegalStateException("Request failed after $maxAttempts attempts."))
    }

    private fun parseModelsAndCapabilities(
        provider: AiProvider,
        body: String
    ): Map<String, ModelCapabilities> {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return emptyMap()

        val itemsArray: JSONArray = when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            else -> {
                val root = JSONObject(trimmed)
                root.optJSONArray("models") ?: root.optJSONArray("data") ?: return emptyMap()
            }
        }

        val result = linkedMapOf<String, ModelCapabilities>()
        for (i in 0 until itemsArray.length()) {
            val obj = itemsArray.optJSONObject(i) ?: continue
            val rawId = when (provider) {
                AiProvider.GEMINI -> obj.optString("name").removePrefix("models/").trim()
                else -> obj.optString("id").ifBlank { obj.optString("name") }.trim()
            }
            if (rawId.isEmpty()) continue

            if (provider == AiProvider.GEMINI) {
                val methodsArr = obj.optJSONArray("supportedGenerationMethods")
                val methods = buildList {
                    if (methodsArr != null) {
                        for (j in 0 until methodsArr.length()) add(methodsArr.optString(j))
                    }
                }
                val supportsGen = methods.isEmpty() ||
                    methods.any { it.contains("generateContent", true) || it.contains("interactions", true) }
                if (!supportsGen) continue
            }

            if (isNonChatOrRetiredModel(rawId)) continue

            result[rawId] = inferCapabilitiesFromMetadata(provider, rawId, obj)
        }
        return result
    }

    private fun isNonChatOrRetiredModel(id: String): Boolean {
        return id.contains("embedding", true) ||
            id.contains("embed", true) && !id.contains("gemini", true) && !id.contains("qwen", true) ||
            id.contains("whisper", true) ||
            id.contains("dall-e", true) ||
            id.contains("imagen", true) ||
            id.contains("veo", true) ||
            id.contains("aqa", true) ||
            id.contains("moderation", true) ||
            id.contains("tts", true) ||
            id.contains("realtime", true) ||
            id.contains("audio", true) && !id.contains("flash", true) ||
            id.contains("gemini-2.", true) ||
            id.contains("gemini-1.", true)
    }

    private fun inferCapabilitiesFromMetadata(
        provider: AiProvider,
        modelId: String,
        obj: JSONObject
    ): ModelCapabilities {
        val l = modelId.lowercase()
        val archObj = obj.optJSONObject("architecture")
        val inputMods = archObj?.optJSONArray("input_modalities") ?: obj.optJSONArray("input_modalities")
            ?: obj.optJSONArray("modalities")
        val modalityStr = archObj?.optString("modality", "").orEmpty().lowercase()
        val hasImageInMeta = modalityStr.contains("image") ||
            obj.optBoolean("vision", false) ||
            obj.optBoolean("supports_vision", false) ||
            (inputMods != null && (0 until inputMods.length()).any {
                inputMods.optString(it).equals("image", ignoreCase = true)
            })

        val supportedParams = obj.optJSONArray("supported_parameters")
        val hasJsonInMeta = obj.optBoolean("supports_json", false) ||
            (supportedParams != null && (0 until supportedParams.length()).any {
                val p = supportedParams.optString(it)
                p.contains("response_format", true) || p.contains("structured_outputs", true)
            })

        val heuristicVision = hasImageInMeta || when (provider) {
            AiProvider.GEMINI -> l.contains("gemini") && !l.contains("embedding")
            AiProvider.ANTHROPIC -> l.contains("claude-3") || l.contains("claude-sonnet-4") || l.contains("claude-opus-4") || l.contains("claude-haiku-4")
            AiProvider.OPENAI -> l.contains("gpt-4o") || l.contains("gpt-4.1") || l.contains("gpt-5") || l.contains("vision")
            else -> l.contains("vision") || l.contains("-vl") || l.contains("pixtral") || l.contains("gemini-") ||
                l.contains("gpt-4o") || l.contains("gpt-4.1") || l.contains("claude-3") ||
                l.contains("llama-4") || l.contains("maverick") || l.contains("scout") || l.contains("gemma-3")
        }

        val heuristicJson = hasJsonInMeta || when (provider) {
            AiProvider.GEMINI -> true
            AiProvider.OPENAI, AiProvider.GROQ, AiProvider.CEREBRAS, AiProvider.MISTRAL -> true
            AiProvider.OPENROUTER -> l.contains("openai") || l.contains("gemini") || l.contains("llama") || l.contains("qwen")
            else -> false
        }

        return ModelCapabilities(
            supportsVision = heuristicVision,
            supportsJsonMode = heuristicJson
        )
    }

    private fun probeJsonCapabilityOnceIfUnknown(
        provider: AiProvider,
        apiKey: String,
        baseUrl: String,
        authStyle: AuthStyle,
        modelId: String,
        existing: Map<String, ModelCapabilities>
    ): Map<String, ModelCapabilities> {
        val current = existing[modelId] ?: ModelCapabilities()
        if (current.supportsJsonMode) return existing

        if (provider == AiProvider.GEMINI || provider == AiProvider.OPENAI || provider == AiProvider.GROQ) {
            return existing + (modelId to current.copy(supportsJsonMode = true))
        }

        if (provider == AiProvider.ANTHROPIC) {
            return existing + (modelId to current.copy(supportsJsonMode = false))
        }

        val endpoint = if (baseUrl.endsWith("/chat/completions")) baseUrl else "$baseUrl/chat/completions"
        val bodyJson = JSONObject().apply {
            put("model", modelId)
            put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Reply {\"ok\":true}")))
            put("max_tokens", 20)
            put("temperature", 0.0)
            put("response_format", JSONObject().put("type", "json_object"))
        }
        val reqBuilder = Request.Builder().url(endpoint)
        applyAuthHeaders(reqBuilder, provider, authStyle, apiKey)
        reqBuilder.addHeader("Content-Type", "application/json")
        reqBuilder.post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))

        val supportsJson = try {
            clientFor(10L).newCall(reqBuilder.build()).execute().use { resp -> resp.isSuccessful }
        } catch (_: Exception) {
            false
        }
        return existing + (modelId to current.copy(supportsJsonMode = supportsJson, detectedAt = System.currentTimeMillis()))
    }

    fun sortModelsBestFastFirst(provider: AiProvider, models: List<String>): List<String> {
        fun score(id: String): Int {
            val l = id.lowercase()
            return when (provider) {
                AiProvider.GEMINI -> when {
                    l == "gemini-3.5-flash-lite" -> 0
                    l.contains("flash-lite") -> 1
                    l.contains("3.5-flash") -> 2
                    l.contains("flash") -> 3
                    l.contains("pro") -> 6
                    else -> 10
                }
                AiProvider.OPENROUTER -> when {
                    l.contains(":free") && (l.contains("flash-lite") || l.contains("mini") || l.contains("8b")) -> 0
                    l.contains(":free") -> 1
                    l.contains("gemini-3.5-flash-lite") -> 2
                    l.contains("flash-lite") || l.contains("mini") -> 3
                    else -> 10
                }
                AiProvider.OPENAI -> when {
                    l == "gpt-4o-mini" || l == "gpt-4.1-mini" || l == "gpt-4.1-nano" -> 0
                    l.contains("nano") || l.contains("mini") -> 1
                    l.contains("gpt-4o") || l.contains("gpt-4.1") -> 3
                    else -> 10
                }
                AiProvider.ANTHROPIC -> when {
                    l.contains("haiku") -> 0
                    l.contains("sonnet") -> 2
                    else -> 10
                }
                AiProvider.GROQ, AiProvider.CEREBRAS -> when {
                    l.contains("8b") || l.contains("instant") || l.contains("mini") -> 0
                    l.contains("70b") -> 3
                    else -> 8
                }
                AiProvider.MISTRAL -> when {
                    l.contains("ministral") || l.contains("small") -> 0
                    l.contains("medium") -> 2
                    else -> 6
                }
                else -> when {
                    l.contains("mini") || l.contains("flash") || l.contains("instant") || l.contains("8b") || l.contains("small") -> 1
                    l.contains("70b") || l.contains("pro") -> 5
                    else -> 10
                }
            }
        }
        return models.distinct().sortedWith(compareBy<String> { score(it) }.thenBy { it })
    }

    fun pickStrongerModel(provider: AiProvider, models: List<String>, currentModel: String): String? {
        val candidates = models.filter { it != currentModel }
        if (candidates.isEmpty()) return null
        return candidates.maxByOrNull { id ->
            val l = id.lowercase()
            var s = 0
            if (provider == AiProvider.OPENROUTER && l.contains(":free")) s += 40
            if (l.contains("pro") || l.contains("sonnet") || l.contains("opus") || l.contains("70b") ||
                l.contains("405b") || l.contains("large") || l.contains("gpt-4.1") || l.contains("gpt-5")
            ) {
                s += 25
            }
            if (l.contains("vision") || l.contains("vl") || l.contains("gemini-3.5-pro")) s += 10
            s
        }
    }

    private fun applyAuthHeaders(
        builder: Request.Builder,
        provider: AiProvider,
        authStyle: AuthStyle,
        apiKey: String
    ) {
        val cleanKey = apiKey.trim()
        when (authStyle) {
            AuthStyle.X_GOOG_API_KEY -> builder.addHeader("x-goog-api-key", cleanKey)
            AuthStyle.ANTHROPIC_X_API_KEY -> {
                builder.addHeader("x-api-key", cleanKey)
                builder.addHeader("anthropic-version", "2023-06-01")
            }
            AuthStyle.BEARER -> {
                builder.addHeader("Authorization", "Bearer $cleanKey")
                if (provider == AiProvider.OPENROUTER) {
                    builder.addHeader("X-Title", "Jarvis Android")
                }
            }
        }
    }

    fun buildModelsEndpoint(provider: AiProvider, baseUrlOverride: String): String {
        val base = resolveBaseUrl(provider, baseUrlOverride)
        if (base.isEmpty()) return "/models"
        return if (base.endsWith("/models")) base else "$base/models"
    }

    private fun resolveBaseUrl(provider: AiProvider, customBaseUrl: String): String {
        val cleaned = customBaseUrl.trim().trimEnd('/')
        if (cleaned.isNotEmpty()) return cleaned
        return provider.defaultBaseUrl.trimEnd('/')
    }

    private fun parseRetryAfterMs(headerVal: String?): Long? {
        val seconds = headerVal?.trim()?.toLongOrNull() ?: return null
        return (seconds * 1000L).coerceIn(5_000L, 3_600_000L)
    }

    private fun isRateLimitError(code: Int, msg: String): Boolean {
        if (isBillingError(code, msg)) return false
        return code == 429 ||
            msg.contains("rate limit", true) ||
            msg.contains("too many requests", true) ||
            msg.contains("resource_exhausted", true)
    }

    private fun isBillingError(code: Int, msg: String): Boolean {
        return code == 402 ||
            msg.contains("insufficient_quota", true) ||
            msg.contains("insufficient quota", true) ||
            msg.contains("credit balance", true) ||
            msg.contains("payment required", true) ||
            msg.contains("billing", true) ||
            msg.contains("exceeded your current quota", true)
    }

    private fun extractErrorMessage(body: String, code: Int): String {
        return try {
            val json = JSONObject(body)
            val detail = json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: json.optString("message").takeIf { it.isNotBlank() }
                ?: body.take(260).ifBlank { "No details" }
            "HTTP $code: $detail"
        } catch (_: Exception) {
            "HTTP $code: ${body.take(260).ifBlank { "Request error" }}"
        }
    }

    private fun bitmapToJpegBase64(bitmap: Bitmap): String {
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 75, baos)
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    private fun extractJsonObject(rawText: String): String {
        val trimmed = rawText.trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        return if (start >= 0 && end > start) {
            trimmed.substring(start, end + 1)
        } else {
            trimmed
        }
    }

    fun parseAndValidatePlanJson(rawText: String, sourceEngine: String): JarvisLlmPlan {
        val jsonClean = extractJsonObject(rawText)
        val root = JSONObject(jsonClean)
        if (!root.has("actions") && !root.has("reply")) {
            throw IllegalArgumentException("JSON object is missing both 'actions' and 'reply' fields.")
        }
        val actionsJson = root.optJSONArray("actions") ?: JSONArray()
        val actions = buildList {
            for (i in 0 until actionsJson.length()) {
                val obj = actionsJson.optJSONObject(i)
                    ?: throw IllegalArgumentException("Item $i in 'actions' is not a JSON object.")
                val actionStr = obj.optString("action", "").trim()
                if (!JarvisActionType.isKnownWire(actionStr)) {
                    throw IllegalArgumentException("Unknown action '$actionStr' at index $i.")
                }
                add(
                    JarvisPlannedAction(
                        action = JarvisActionType.fromWire(actionStr),
                        target = obj.optString("target", ""),
                        text = obj.optString("text", ""),
                        expectedResult = obj.optString("expectedResult", ""),
                        fallback = obj.optString("fallback", "")
                    )
                )
            }
        }
        val clarify = root.optString("clarify", "").trim()
        val reply = root.optString("reply", "").ifBlank {
            if (clarify.isNotBlank()) clarify else "Done boss."
        }
        val done = root.optBoolean("done", true)
        return JarvisLlmPlan(
            actions = actions,
            spokenReply = reply,
            done = done,
            rawJson = jsonClean,
            sourceEngine = sourceEngine,
            clarifyingQuestion = clarify
        )
    }
}
