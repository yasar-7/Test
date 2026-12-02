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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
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
import java.util.concurrent.TimeUnit

private const val TAG = "JarvisLlmPlanner"
private const val CALL_TIMEOUT_SECONDS = 120L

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
    val usedModelId: String? = null,
    val updatedModelId: String? = null,
    val detectedCapabilities: ModelCapabilities? = null
)

class ProviderHttpException(
    val statusCode: Int,
    override val message: String,
    val endpointUrl: String = "",
    val retryAfterMs: Long? = null,
    val isRateLimit: Boolean = false,
    val isBillingError: Boolean = false
) : IllegalStateException(message)

class JarvisLlmPlanner {

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    private val systemPrompt = """
        You are Jarvis, an accurate personal Android AI assistant with full phone control.
        Given the user's command and a compact JSON of on-screen elements (from accessibility tree or ML Kit OCR bounds), return ONLY a valid JSON object:
        {
          "actions": [
            {"action": "<action_name>", "target": "<target>", "text": "<text>"}
          ],
          "reply": "<concise spoken reply under 25 words>",
          "done": true
        }

        Supported actions:
        - open_app: target = app name (e.g. "YouTube", "Settings", "WhatsApp", "Chrome")
        - call: target = contact name or phone number
        - send_sms: target = contact name or phone number, text = message body
        - send_whatsapp: target = contact name or phone number, text = message body
        - search_web: target = "youtube" or "google", text = search query
        - navigate_maps: target = destination name or address
        - open_camera: target = "photo" or "video"
        - flashlight: target = "on", "off", or "toggle"
        - volume: target = "up", "down", "max", "mute", or "unmute"
        - brightness: target = "up", "down", "max", "min", or percentage like "50"
        - ringer_mode: target = "silent", "vibrate", or "normal"
        - media: target = "play", "pause", "next", "previous", or "stop"
        - set_alarm: target = "HH:MM" (24h), text = alarm label
        - set_timer: target = seconds (e.g. "300"), text = timer label
        - open_settings: target = "wifi", "bluetooth", "display", "sound", "apps", "battery", "location", or "main"
        - click: target = element ID (e.g. "#3") or visible label
        - long_click: target = element ID (e.g. "#3") or visible label
        - type: target = editable element ID (e.g. "#2", or "" if focused), text = string to enter
        - scroll: target = "down", "up", "left", or "right"
        - back / home / recent_apps / open_notifications / open_quick_settings / take_screenshot / lock_screen / read_screen
        - remember_note: text = fact or note to save locally
        - recall_notes: retrieve saved notes
        - device_status: target = "battery", "time", "date", or "all"
        - wait: text = milliseconds (e.g. "1000")

        Rules:
        - Output strictly raw valid JSON. No markdown fences or extra commentary.
        - Use open_app, call, send_whatsapp, send_sms, search_web, flashlight, volume, brightness, ringer_mode, media, set_alarm, set_timer directly when possible.
        - If more screen steps remain after an action, set "done": false so Jarvis re-observes the updated screen.
    """.trimIndent()

    private val actionItemSchema = Schema.obj(
        properties = mapOf(
            "action" to Schema.enumeration(
                values = JarvisActionType.entries.map { it.wireName },
                description = "Action to perform"
            ),
            "target" to Schema.string(description = "Element ID (#1), app name, contact, or mode"),
            "text" to Schema.string(description = "Text payload, query, message body, or ms")
        ),
        optionalProperties = listOf("target", "text")
    )

    private val planResponseSchema = Schema.obj(
        properties = mapOf(
            "actions" to Schema.array(items = actionItemSchema, description = "Ordered actions"),
            "reply" to Schema.string(description = "Short spoken reply"),
            "done" to Schema.boolean(description = "True if complete")
        ),
        optionalProperties = listOf("done")
    )

    private val firebaseModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                temperature = 0.2f
                responseMimeType = "application/json"
                responseSchema = planResponseSchema
            },
            systemInstruction = content { text(systemPrompt) }
        )
    }

    /**
     * Resolves provider cleanly:
     * - If explicit provider != AUTO, honors it.
     * - Otherwise checks strict key prefix presets via ApiKeyVault.matchPrefixPreset.
     * - Never defaults an unknown prefix to OpenAI!
     */
    fun resolveProvider(provider: AiProvider, apiKey: String, customBaseUrl: String): AiProvider {
        if (provider != AiProvider.AUTO) return provider
        ApiKeyVault.matchPrefixPreset(apiKey)?.let { return it }
        if (customBaseUrl.isNotBlank()) return AiProvider.CUSTOM
        return AiProvider.AUTO
    }

    /**
     * Step 2a: If a key matches a known preset prefix, test ONLY that preset provider.
     * Never tests other providers or defaults to OpenAI.
     */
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

    /**
     * Step 2b: Probes ONLY the preset FREE provider URLs one at a time using GET {baseUrl}/models
     * with each provider's auth style. First HTTP 200 wins.
     */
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

                httpClient.newCall(requestBuilder.get().build()).execute().use { resp ->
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
                            isBillingError = isBillingError(resp.code, maskedBody)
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
            } catch (e: Exception) {
                val masked = ApiKeyVault.maskKeyInText(e.localizedMessage ?: e.javaClass.simpleName, key)
                Result.failure(
                    ProviderHttpException(
                        statusCode = 0,
                        message = masked,
                        endpointUrl = endpoint
                    )
                )
            }
        }
    }

    /**
     * Parses Gemini (`models[]`), OpenAI-compat (`data[]` / `models[]`), and top-level JSON arrays (`[{id/name}]`)
     * while inferring Vision & JSON capabilities from metadata.
     */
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

        // Inspect metadata fields exposed by OpenRouter / HuggingFace / GitHub / Gemini / OpenAI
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

        // Tiny probe call for OpenRouter / Mistral / Cerebras / NIM / HF / GitHub / Custom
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
            httpClient.newCall(reqBuilder.build()).execute().use { resp -> resp.isSuccessful }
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

    /**
     * Free-First, Capability-Aware Multi-Key Planner:
     * - Enforces cross-provider key prefix guard
     * - Attaches screenshot ONLY when model supports vision
     * - Uses light/fast model first, escalating to stronger model on low confidence/repair
     * - Classifies 429 + Retry-After and billing/quota errors cleanly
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
        val userPrompt = buildString {
            appendLine("User command: $command")
            appendLine("Execution step: ${stepIndex + 1}")
            if (previousActionsSummary.isNotBlank()) {
                appendLine("Completed so far: $previousActionsSummary")
            }
            if (installedAppsHint.isNotBlank()) {
                appendLine("Installed apps: $installedAppsHint")
            }
            appendLine()
            append(screenPrompt)
        }

        if (keysInOrder.isEmpty()) {
            return planWithFirebaseAiLogic(userPrompt, fallbackScreenshot)
        }

        val errors = mutableListOf<String>()
        for (entry in keysInOrder) {
            val res = executeForSingleKeyWithModelAutoHeal(
                entry = entry,
                userPrompt = userPrompt,
                fallbackScreenshot = fallbackScreenshot,
                preferStrongerModel = preferStrongerModel,
                onKeyModelAutoUpdated = onKeyModelAutoUpdated,
                onKeyCapabilitiesDetected = onKeyCapabilitiesDetected
            )
            if (res.isSuccess) {
                return res
            }
            val err = res.exceptionOrNull()
            val httpEx = err as? ProviderHttpException
            val errMsg = ApiKeyVault.maskKeyInText(
                err?.localizedMessage ?: err?.message ?: "Unknown API error",
                entry.apiKey
            )
            val isRate = httpEx?.isRateLimit == true || isRateLimitError(httpEx?.statusCode ?: 0, errMsg)
            val isBill = httpEx?.isBillingError == true || isBillingError(httpEx?.statusCode ?: 0, errMsg)
            errors.add("${entry.label} (${entry.provider.label} • ${entry.tier.label}): $errMsg")
            onKeyHttpFailure(entry.id, isRate, httpEx?.retryAfterMs, isBill, errMsg)
        }

        return Result.failure(
            IllegalStateException(errors.joinToString("\n• ", prefix = "All candidate API keys failed:\n• "))
        )
    }

    private suspend fun executeForSingleKeyWithModelAutoHeal(
        entry: ApiKeyEntry,
        userPrompt: String,
        fallbackScreenshot: Bitmap?,
        preferStrongerModel: Boolean,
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

        var baseSelectedModel: String = entry.selectedModel.trim().takeUnless {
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

        // Light-first routing: escalate to stronger model ONLY if preferStrongerModel == true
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

            // Part 3 Rule: Use vision ONLY on models that support it!
            val screenshotForCall = if (caps.supportsVision) fallbackScreenshot else null

            val attemptResult = callWithJsonRepairRetry(
                provider = resolvedProvider,
                apiKey = entry.apiKey,
                modelId = activeModel,
                baseUrl = baseUrl,
                authStyle = entry.authStyle,
                caps = caps,
                userPrompt = userPrompt,
                fallbackScreenshot = screenshotForCall,
                keyId = entry.id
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

            // If a provider rejected JSON response_format with HTTP 400, disable supportsJsonMode & retry once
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
                    userPrompt = userPrompt,
                    fallbackScreenshot = screenshotForCall,
                    keyId = entry.id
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
        userPrompt: String,
        fallbackScreenshot: Bitmap?,
        keyId: String
    ): Result<PlannerCallTrace> {
        val rawCallResult = callProviderWithRetry(
            provider = provider,
            apiKey = apiKey,
            modelId = modelId,
            baseUrl = baseUrl,
            authStyle = authStyle,
            caps = caps,
            userPrompt = userPrompt,
            fallbackScreenshot = fallbackScreenshot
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
            Your previous response could not be parsed as valid Jarvis action JSON ($parseError).
            Previous response:
            $rawText

            Fix it and output ONLY a valid JSON object matching:
            {"actions":[{"action":"click|type|scroll|back|home|open_app|wait","target":"...","text":"..."}],"reply":"short reply","done":true}
        """.trimIndent()

        val repairResult = callProviderWithRetry(
            provider = provider,
            apiKey = apiKey,
            modelId = modelId,
            baseUrl = baseUrl,
            authStyle = authStyle,
            caps = caps,
            userPrompt = repairPrompt,
            fallbackScreenshot = null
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
        userPrompt: String,
        fallbackScreenshot: Bitmap?
    ): Result<Triple<String, String, String>> {
        return withRetry(maxAttempts = 3) {
            withTimeout(CALL_TIMEOUT_SECONDS * 1000L) {
                when {
                    provider == AiProvider.GEMINI || (provider == AiProvider.CUSTOM && baseUrl.contains("generativelanguage.googleapis.com", true)) ->
                        callGeminiInteractionsWithGenerateFallback(
                            apiKey = apiKey,
                            modelId = modelId,
                            baseUrl = baseUrl,
                            authStyle = authStyle,
                            userPrompt = userPrompt,
                            fallbackScreenshot = fallbackScreenshot
                        )

                    provider == AiProvider.ANTHROPIC ->
                        callAnthropicRest(
                            apiKey = apiKey,
                            modelId = modelId,
                            baseUrl = baseUrl,
                            userPrompt = userPrompt,
                            fallbackScreenshot = fallbackScreenshot
                        )

                    else ->
                        callOpenAiCompatibleRest(
                            provider = provider,
                            apiKey = apiKey,
                            modelId = modelId,
                            baseUrl = baseUrl,
                            authStyle = authStyle,
                            useJsonMode = caps.supportsJsonMode,
                            userPrompt = userPrompt,
                            fallbackScreenshot = fallbackScreenshot
                        )
                }
            }
        }
    }

    private suspend fun callGeminiInteractionsWithGenerateFallback(
        apiKey: String,
        modelId: String,
        baseUrl: String,
        authStyle: AuthStyle,
        userPrompt: String,
        fallbackScreenshot: Bitmap?
    ): Result<Triple<String, String, String>> = withContext(Dispatchers.IO) {
        if (fallbackScreenshot == null) {
            val interRes = tryGeminiInteractionsApi(apiKey, modelId, baseUrl, authStyle, userPrompt)
            if (interRes.isSuccess) return@withContext interRes
            val ex = interRes.exceptionOrNull()
            Log.d(TAG, "Interactions API fell back to generateContent: ${ex?.message}")
        }
        callGeminiGenerateContentRest(apiKey, modelId, baseUrl, authStyle, userPrompt, fallbackScreenshot)
    }

    private fun tryGeminiInteractionsApi(
        apiKey: String,
        modelId: String,
        baseUrl: String,
        authStyle: AuthStyle,
        userPrompt: String
    ): Result<Triple<String, String, String>> {
        val endpoint = "$baseUrl/interactions"
        val bodyJson = JSONObject().apply {
            put("model", modelId)
            put("system_instruction", systemPrompt)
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
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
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
                            isBillingError = isBillingError(resp.code, masked)
                        )
                    )
                }
                val text = extractTextFromInteractionsResponse(respStr)
                if (text.isBlank()) {
                    return Result.failure(IllegalStateException("Gemini Interactions returned empty text."))
                }
                Result.success(Triple(bodyStr, text, "Gemini Interactions ($modelId)"))
            }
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
        userPrompt: String,
        fallbackScreenshot: Bitmap?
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
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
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

            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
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
                            isBillingError = isBillingError(resp.code, masked)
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
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("Gemini API request timed out after 120s."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini REST call failed", e)
            val masked = ApiKeyVault.maskKeyInText(e.localizedMessage ?: "Gemini network call failed.", apiKey)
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
        userPrompt: String,
        fallbackScreenshot: Bitmap?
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
                .put(JSONObject().put("role", "system").put("content", systemPrompt))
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

            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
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
                            isBillingError = isBillingError(resp.code, masked)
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
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("${provider.label} request timed out after 120s."))
        } catch (e: CancellationException) {
            throw e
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
        userPrompt: String,
        fallbackScreenshot: Bitmap?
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
                put("system", systemPrompt)
                put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", contentArray)))
            }

            val request = Request.Builder()
                .url(endpoint)
                .addHeader("x-api-key", apiKey.trim())
                .addHeader("anthropic-version", "2023-06-01")
                .addHeader("Content-Type", "application/json")
                .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            httpClient.newCall(request).execute().use { resp ->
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
                            isBillingError = isBillingError(resp.code, masked)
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
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("Anthropic request timed out after 120s."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Anthropic REST call failed", e)
            val masked = ApiKeyVault.maskKeyInText(e.localizedMessage ?: "Anthropic connection failed.", apiKey)
            Result.failure(ProviderHttpException(0, masked, endpoint))
        }
    }

    private suspend fun planWithFirebaseAiLogic(
        userPrompt: String,
        fallbackScreenshot: Bitmap?
    ): Result<PlannerCallTrace> {
        return try {
            val response = withTimeout(CALL_TIMEOUT_SECONDS * 1000L) {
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
                    rawReceivedJson = jsonText
                )
            )
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("Timed out waiting for AI response (120s)."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI failed", e)
            val msg = e.localizedMessage ?: "Firebase AI failed."
            val friendly = if (msg.contains("403") || msg.contains("App Check", ignoreCase = true)) {
                "No free/allowed API key available (and App Check rejected sideloaded APK: $msg). Add a key in API Corner."
            } else {
                msg
            }
            Result.failure(IllegalStateException(friendly))
        }
    }

    private suspend fun <T> withRetry(
        maxAttempts: Int = 3,
        block: suspend () -> Result<T>
    ): Result<T> {
        var backoffMs = 1000L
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
            // Do not blindly retry 401/403/404 or billing failures; retry transient network & 5xx.
            // On 429, let Free-First router immediately put key on cooldown & fail over to next key instead of waiting!
            val retryable = !isBill && (code == null || code == 0 || code in 500..599)
            if (!retryable || attempt == maxAttempts) {
                return res
            }
            delay(backoffMs)
            backoffMs *= 2
        }
        return lastResult ?: Result.failure(IllegalStateException("Request failed after $maxAttempts attempts."))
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
        val actionsJson = root.optJSONArray("actions")
            ?: throw IllegalArgumentException("Missing 'actions' array in JSON.")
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
                        text = obj.optString("text", "")
                    )
                )
            }
        }
        val reply = root.optString("reply", "").ifBlank { "Done boss." }
        val done = root.optBoolean("done", true)
        return JarvisLlmPlan(
            actions = actions,
            spokenReply = reply,
            done = done,
            rawJson = jsonClean,
            sourceEngine = sourceEngine
        )
    }
}
