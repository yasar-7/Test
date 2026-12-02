package com.example.ai

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.data.prefs.AiProvider
import com.example.data.prefs.ApiKeyEntry
import com.example.data.prefs.ApiKeyVault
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

data class PlannerCallTrace(
    val plan: JarvisLlmPlan,
    val sentPromptJson: String,
    val rawReceivedJson: String,
    val keyEntryIdUsed: String? = null,
    val updatedModelId: String? = null
)

private class ProviderHttpException(
    val statusCode: Int,
    override val message: String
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
        Given the user's command and a compact list of clickable/interactive on-screen elements, return ONLY a valid JSON object:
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

    fun resolveProvider(provider: AiProvider, apiKey: String, customBaseUrl: String): AiProvider {
        return ApiKeyVault.detectProviderFromKey(apiKey, provider, customBaseUrl)
    }

    /**
     * Queries the provider's list-models endpoint and returns working models sorted with the
     * best fast model first. Never relies on hardcoded model names when the endpoint succeeds.
     */
    suspend fun fetchAvailableModels(
        provider: AiProvider,
        apiKey: String,
        customBaseUrl: String
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("API key is empty."))
        }
        val resolvedProvider = resolveProvider(provider, key, customBaseUrl)
        val baseUrl = resolveBaseUrl(resolvedProvider, customBaseUrl)

        withRetry(maxAttempts = 3) {
            try {
                val requestBuilder = Request.Builder()
                when (resolvedProvider) {
                    AiProvider.GEMINI -> {
                        requestBuilder.url("$baseUrl/models?key=$key")
                    }
                    AiProvider.ANTHROPIC -> {
                        requestBuilder.url("$baseUrl/models")
                            .addHeader("x-api-key", key)
                            .addHeader("anthropic-version", "2023-06-01")
                    }
                    else -> {
                        val endpoint = if (baseUrl.endsWith("/models")) baseUrl else "$baseUrl/models"
                        requestBuilder.url(endpoint)
                            .addHeader("Authorization", "Bearer $key")
                    }
                }

                httpClient.newCall(requestBuilder.get().build()).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw ProviderHttpException(resp.code, extractErrorMessage(body, resp.code))
                    }
                    val models = parseModelsResponse(resolvedProvider, body)
                    if (models.isEmpty()) {
                        throw IllegalStateException("${resolvedProvider.label} returned 0 usable text/multimodal models for this key.")
                    }
                    Result.success(sortModelsBestFastFirst(resolvedProvider, models))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    private fun parseModelsResponse(provider: AiProvider, body: String): List<String> {
        val root = JSONObject(body)
        return when (provider) {
            AiProvider.GEMINI -> {
                val arr = root.optJSONArray("models") ?: return emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val name = obj.optString("name").removePrefix("models/").trim()
                        if (name.isEmpty()) continue
                        val methodsArr = obj.optJSONArray("supportedGenerationMethods")
                        val methods = buildList {
                            if (methodsArr != null) {
                                for (j in 0 until methodsArr.length()) add(methodsArr.optString(j))
                            }
                        }
                        val supportsGen = methods.isEmpty() ||
                            methods.any { it.contains("generateContent", true) || it.contains("interactions", true) }
                        val excluded = name.contains("embedding", true) ||
                            name.contains("imagen", true) ||
                            name.contains("veo", true) ||
                            name.contains("aqa", true) ||
                            name.contains("tts", true) ||
                            name.contains("gemini-2.", true) ||
                            name.contains("gemini-1.", true)
                        if (supportsGen && !excluded) {
                            add(name)
                        }
                    }
                }
            }
            else -> {
                val arr = root.optJSONArray("data") ?: root.optJSONArray("models") ?: return emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id").ifBlank { obj.optString("name") }.trim()
                        if (id.isEmpty()) continue
                        val excluded = id.contains("embedding", true) ||
                            id.contains("whisper", true) ||
                            id.contains("dall-e", true) ||
                            id.contains("moderation", true) ||
                            id.contains("tts", true) ||
                            id.contains("gemini-2.", true) ||
                            id.contains("gemini-1.", true)
                        if (!excluded) add(id)
                    }
                }
            }
        }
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
                AiProvider.OPENAI -> when {
                    l == "gpt-4o-mini" || l == "gpt-4.1-mini" -> 0
                    l.contains("mini") || l.contains("nano") -> 1
                    l.contains("gpt-4o") || l.contains("gpt-4.1") -> 3
                    else -> 10
                }
                AiProvider.ANTHROPIC -> when {
                    l.contains("haiku") -> 0
                    l.contains("sonnet") -> 2
                    else -> 10
                }
                AiProvider.OPENROUTER -> when {
                    l.contains("gemini-3.5-flash-lite") -> 0
                    l.contains("flash-lite") || l.contains("mini") || l.contains("free") -> 2
                    l.contains("flash") -> 3
                    else -> 10
                }
                else -> when {
                    l.contains("mini") || l.contains("flash") || l.contains("instant") || l.contains("70b") -> 1
                    else -> 10
                }
            }
        }
        return models.distinct().sortedWith(compareBy<String> { score(it) }.thenBy { it })
    }

    /**
     * Multi-key resilient planner with:
     * - 120s timeout
     * - Exponential backoff retry (up to 3 retries)
     * - 404 / deprecated model auto-recovery + model list fallback
     * - Multi-key auto-fallback on failure or rate limit
     * - JSON validation + 1 malformed-JSON repair retry
     */
    suspend fun planWithMultiKeyFallback(
        command: String,
        screenPrompt: String,
        installedAppsHint: String,
        stepIndex: Int,
        previousActionsSummary: String,
        keysInOrder: List<ApiKeyEntry>,
        fallbackScreenshot: Bitmap? = null,
        onKeyModelAutoUpdated: (keyId: String, models: List<String>, newModel: String) -> Unit = { _, _, _ -> },
        onKeyFailed: (keyId: String, error: String) -> Unit = { _, _ -> }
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
                onKeyModelAutoUpdated = onKeyModelAutoUpdated
            )
            if (res.isSuccess) {
                return res
            }
            val errMsg = res.exceptionOrNull()?.localizedMessage ?: "Unknown API error"
            errors.add("${entry.label} (${entry.provider.label}): $errMsg")
            onKeyFailed(entry.id, errMsg)
        }

        return Result.failure(
            IllegalStateException(errors.joinToString("\n• ", prefix = "All API keys failed:\n• "))
        )
    }

    private suspend fun executeForSingleKeyWithModelAutoHeal(
        entry: ApiKeyEntry,
        userPrompt: String,
        fallbackScreenshot: Bitmap?,
        onKeyModelAutoUpdated: (keyId: String, models: List<String>, newModel: String) -> Unit
    ): Result<PlannerCallTrace> {
        val resolvedProvider = resolveProvider(entry.provider, entry.apiKey, entry.customBaseUrl)
        val baseUrl = resolveBaseUrl(resolvedProvider, entry.customBaseUrl)
        var candidateModels = entry.availableModels.toMutableList()

        // Ensure we have a model to try; if none yet, fetch live list from provider
        var activeModel: String = entry.selectedModel.trim().takeUnless {
            it.isEmpty() || it.contains("gemini-2.", true) || it.contains("gemini-1.", true) || it.contains("gemini-3.8", true)
        } ?: run {
            val fetched = fetchAvailableModels(resolvedProvider, entry.apiKey, baseUrl).getOrNull()
            if (!fetched.isNullOrEmpty()) {
                candidateModels = fetched.toMutableList()
                val firstModel = fetched.first()
                onKeyModelAutoUpdated(entry.id, candidateModels, firstModel)
                firstModel
            } else {
                resolvedProvider.defaultModel.ifBlank { "gemini-3.5-flash-lite" }
            }
        }

        val triedModels = linkedSetOf<String>()
        var currentModel: String = activeModel

        while (true) {
            triedModels.add(currentModel)
            val attemptResult = callWithJsonRepairRetry(
                provider = resolvedProvider,
                apiKey = entry.apiKey,
                modelId = currentModel,
                baseUrl = baseUrl,
                userPrompt = userPrompt,
                fallbackScreenshot = fallbackScreenshot,
                keyId = entry.id
            )

            if (attemptResult.isSuccess) {
                val trace = attemptResult.getOrThrow()
                return Result.success(trace.copy(updatedModelId = if (currentModel != entry.selectedModel) currentModel else null))
            }

            val err = attemptResult.exceptionOrNull()
            val isModelUnavailable = (err as? ProviderHttpException)?.statusCode == 404 ||
                err?.message.orEmpty().let { msg ->
                    msg.contains("no longer available", true) ||
                        msg.contains("deprecated", true) ||
                        msg.contains("not found", true) ||
                        msg.contains("does not exist", true) ||
                        msg.contains("not supported for", true)
                }

            if (!isModelUnavailable) {
                return attemptResult
            }

            // Refresh model list if needed and pick next untried model
            if (candidateModels.none { it !in triedModels }) {
                val refreshed = fetchAvailableModels(resolvedProvider, entry.apiKey, baseUrl).getOrNull().orEmpty()
                refreshed.forEach { if (it !in candidateModels) candidateModels.add(it) }
            }

            val nextModel = candidateModels.firstOrNull { it !in triedModels }
                ?: return attemptResult

            Log.w(TAG, "Model $currentModel unavailable (${err?.message}). Auto-switching to $nextModel")
            onKeyModelAutoUpdated(entry.id, candidateModels.toList(), nextModel)
            currentModel = nextModel
        }
    }

    private suspend fun callWithJsonRepairRetry(
        provider: AiProvider,
        apiKey: String,
        modelId: String,
        baseUrl: String,
        userPrompt: String,
        fallbackScreenshot: Bitmap?,
        keyId: String
    ): Result<PlannerCallTrace> {
        val rawCallResult = callProviderWithRetry(
            provider = provider,
            apiKey = apiKey,
            modelId = modelId,
            baseUrl = baseUrl,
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
                    keyEntryIdUsed = keyId
                )
            )
        }

        // Ask the model ONCE more to repair malformed JSON before failing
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
            userPrompt = repairPrompt,
            fallbackScreenshot = null
        )
        if (repairResult.isFailure) {
            return Result.failure(IllegalStateException("Malformed JSON ($parseError), and repair call failed: ${repairResult.exceptionOrNull()?.localizedMessage}"))
        }

        val (repairSent, repairedRaw, repairEngine) = repairResult.getOrThrow()
        return runCatching {
            val repairedPlan = parseAndValidatePlanJson(repairedRaw, repairEngine)
            PlannerCallTrace(
                plan = repairedPlan,
                sentPromptJson = "$sentJson\n\n--- JSON REPAIR ---\n$repairSent",
                rawReceivedJson = repairedRaw,
                keyEntryIdUsed = keyId
            )
        }
    }

    private suspend fun callProviderWithRetry(
        provider: AiProvider,
        apiKey: String,
        modelId: String,
        baseUrl: String,
        userPrompt: String,
        fallbackScreenshot: Bitmap?
    ): Result<Triple<String, String, String>> {
        return withRetry(maxAttempts = 3) {
            withTimeout(CALL_TIMEOUT_SECONDS * 1000L) {
                when (provider) {
                    AiProvider.GEMINI -> callGeminiInteractionsWithGenerateFallback(
                        apiKey = apiKey,
                        modelId = modelId,
                        baseUrl = baseUrl,
                        userPrompt = userPrompt,
                        fallbackScreenshot = fallbackScreenshot
                    )
                    AiProvider.ANTHROPIC -> callAnthropicRest(
                        apiKey = apiKey,
                        modelId = modelId,
                        baseUrl = baseUrl,
                        userPrompt = userPrompt,
                        fallbackScreenshot = fallbackScreenshot
                    )
                    else -> callOpenAiCompatibleRest(
                        providerLabel = provider.label,
                        apiKey = apiKey,
                        modelId = modelId,
                        baseUrl = baseUrl,
                        userPrompt = userPrompt,
                        fallbackScreenshot = fallbackScreenshot
                    )
                }
            }
        }
    }

    /**
     * Tries the Gemini Interactions API (`POST /v1beta/interactions`) first when text-only,
     * falling back cleanly to `POST /v1beta/models/{model}:generateContent` if unsupported or multimodal.
     */
    private suspend fun callGeminiInteractionsWithGenerateFallback(
        apiKey: String,
        modelId: String,
        baseUrl: String,
        userPrompt: String,
        fallbackScreenshot: Bitmap?
    ): Result<Triple<String, String, String>> = withContext(Dispatchers.IO) {
        if (fallbackScreenshot == null) {
            val interRes = tryGeminiInteractionsApi(apiKey, modelId, baseUrl, userPrompt)
            if (interRes.isSuccess) return@withContext interRes
            val ex = interRes.exceptionOrNull()
            // Don't hide 404 model deprecation if generateContent won't help? Still try generateContent in case /interactions isn't enabled for that model!
            Log.d(TAG, "Interactions API fell back to generateContent: ${ex?.message}")
        }
        callGeminiGenerateContentRest(apiKey, modelId, baseUrl, userPrompt, fallbackScreenshot)
    }

    private fun tryGeminiInteractionsApi(
        apiKey: String,
        modelId: String,
        baseUrl: String,
        userPrompt: String
    ): Result<Triple<String, String, String>> {
        val endpoint = "$baseUrl/interactions"
        val bodyJson = JSONObject().apply {
            put("model", modelId)
            put("system_instruction", systemPrompt)
            put("input", userPrompt)
            put(
                "generation_config",
                JSONObject().put("temperature", 0.2)
            )
        }
        val bodyStr = bodyJson.toString()
        val req = Request.Builder()
            .url(endpoint)
            .addHeader("x-goog-api-key", apiKey.trim())
            .addHeader("Content-Type", "application/json")
            .post(bodyStr.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return try {
            httpClient.newCall(req).execute().use { resp ->
                val respStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return Result.failure(ProviderHttpException(resp.code, extractErrorMessage(respStr, resp.code)))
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
        // Format 1: outputs[]
        root.optJSONArray("outputs")?.let { outputs ->
            for (i in outputs.length() - 1 downTo 0) {
                val item = outputs.optJSONObject(i) ?: continue
                val t = item.optString("text", "")
                if (t.isNotBlank()) return t
            }
        }
        // Format 2: steps[].content[]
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
        userPrompt: String,
        fallbackScreenshot: Bitmap?
    ): Result<Triple<String, String, String>> = withContext(Dispatchers.IO) {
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
                if (fallbackScreenshot != null) {
                    put("screenshot_attached", true)
                }
            }.toString()

            val url = "$baseUrl/models/$modelId:generateContent?key=${apiKey.trim()}"
            val request = Request.Builder()
                .url(url)
                .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            httpClient.newCall(request).execute().use { resp ->
                val respStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(
                        ProviderHttpException(resp.code, extractErrorMessage(respStr, resp.code))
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
            Result.failure(IllegalStateException(e.localizedMessage ?: "Gemini network call failed."))
        }
    }

    private suspend fun callOpenAiCompatibleRest(
        providerLabel: String,
        apiKey: String,
        modelId: String,
        baseUrl: String,
        userPrompt: String,
        fallbackScreenshot: Bitmap?
    ): Result<Triple<String, String, String>> = withContext(Dispatchers.IO) {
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

            val endpoint = if (baseUrl.endsWith("/chat/completions")) {
                baseUrl
            } else {
                "$baseUrl/chat/completions"
            }

            val bodyJson = JSONObject().apply {
                put("model", modelId)
                put("messages", messages)
                put("temperature", 0.2)
            }

            val request = Request.Builder()
                .url(endpoint)
                .addHeader("Authorization", "Bearer ${apiKey.trim()}")
                .addHeader("Content-Type", "application/json")
                .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            httpClient.newCall(request).execute().use { resp ->
                val respStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(
                        ProviderHttpException(resp.code, extractErrorMessage(respStr, resp.code))
                    )
                }
                val text = JSONObject(respStr)
                    .optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content")
                    .orEmpty()
                if (text.isBlank()) {
                    return@withContext Result.failure(IllegalStateException("$providerLabel returned empty response."))
                }
                val logBody = JSONObject().put("model", modelId).put("prompt", userPrompt).toString()
                Result.success(Triple(logBody, text, "$providerLabel ($modelId)"))
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("$providerLabel request timed out after 120s."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "$providerLabel REST call failed", e)
            Result.failure(IllegalStateException(e.localizedMessage ?: "$providerLabel connection failed."))
        }
    }

    private suspend fun callAnthropicRest(
        apiKey: String,
        modelId: String,
        baseUrl: String,
        userPrompt: String,
        fallbackScreenshot: Bitmap?
    ): Result<Triple<String, String, String>> = withContext(Dispatchers.IO) {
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
                put(
                    "messages",
                    JSONArray().put(JSONObject().put("role", "user").put("content", contentArray))
                )
            }

            val endpoint = if (baseUrl.endsWith("/messages")) baseUrl else "$baseUrl/messages"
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
                    return@withContext Result.failure(
                        ProviderHttpException(resp.code, extractErrorMessage(respStr, resp.code))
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
                val logBody = JSONObject().put("model", modelId).put("prompt", userPrompt).toString()
                Result.success(Triple(logBody, text, "Anthropic ($modelId)"))
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("Anthropic request timed out after 120s."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Anthropic REST call failed", e)
            Result.failure(IllegalStateException(e.localizedMessage ?: "Anthropic connection failed."))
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
                            text("$userPrompt\nNote: Accessibility node tree was empty, so a downscaled screenshot is attached.")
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
                "No API key added yet (or App Check rejected sideloaded APK: $msg). Add your API key in API Corner."
            } else {
                msg
            }
            Result.failure(IllegalStateException(friendly))
        }
    }

    suspend fun testKeyAndFetchModels(
        provider: AiProvider,
        apiKey: String,
        customBaseUrl: String,
        preferredModel: String = ""
    ): Result<Pair<List<String>, String>> = withContext(Dispatchers.IO) {
        val modelsRes = fetchAvailableModels(provider, apiKey, customBaseUrl)
        val models = modelsRes.getOrElse { err ->
            return@withContext Result.failure(err)
        }
        val selected = preferredModel.trim().takeIf { it in models } ?: models.first()
        val resolvedProvider = resolveProvider(provider, apiKey, customBaseUrl)
        val baseUrl = resolveBaseUrl(resolvedProvider, customBaseUrl)

        // Verify with a tiny live call (plus 404 fallback through models)
        var lastErr: Throwable? = null
        val toTry = (listOf(selected) + models.filter { it != selected }).take(4)
        for (modelId in toTry) {
            val verifyRes = when (resolvedProvider) {
                AiProvider.GEMINI -> callGeminiInteractionsWithGenerateFallback(
                    apiKey = apiKey,
                    modelId = modelId,
                    baseUrl = baseUrl,
                    userPrompt = "Return valid JSON: {\"actions\":[],\"reply\":\"OK\",\"done\":true}",
                    fallbackScreenshot = null
                )
                AiProvider.ANTHROPIC -> callAnthropicRest(
                    apiKey = apiKey,
                    modelId = modelId,
                    baseUrl = baseUrl,
                    userPrompt = "Return valid JSON: {\"actions\":[],\"reply\":\"OK\",\"done\":true}",
                    fallbackScreenshot = null
                )
                else -> callOpenAiCompatibleRest(
                    providerLabel = resolvedProvider.label,
                    apiKey = apiKey,
                    modelId = modelId,
                    baseUrl = baseUrl,
                    userPrompt = "Return valid JSON: {\"actions\":[],\"reply\":\"OK\",\"done\":true}",
                    fallbackScreenshot = null
                )
            }
            if (verifyRes.isSuccess) {
                return@withContext Result.success(models to modelId)
            }
            lastErr = verifyRes.exceptionOrNull()
        }
        Result.failure(lastErr ?: IllegalStateException("Key listed ${models.size} models, but test call failed."))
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
            val retryable = code == null || code == 429 || code in 500..599
            if (!retryable || attempt == maxAttempts) {
                return res
            }
            delay(backoffMs)
            backoffMs *= 2
        }
        return lastResult ?: Result.failure(IllegalStateException("Request failed after $maxAttempts attempts."))
    }

    private fun resolveBaseUrl(provider: AiProvider, customBaseUrl: String): String {
        val cleaned = customBaseUrl.trim().trimEnd('/')
        if (cleaned.isNotEmpty()) return cleaned
        return provider.defaultBaseUrl.ifBlank { AiProvider.OPENAI.defaultBaseUrl }
    }

    private fun extractErrorMessage(body: String, code: Int): String {
        return try {
            val json = JSONObject(body)
            val detail = json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: json.optString("message").takeIf { it.isNotBlank() }
                ?: body.take(240).ifBlank { "No details" }
            "HTTP $code: $detail"
        } catch (_: Exception) {
            "HTTP $code: ${body.take(240).ifBlank { "Request error" }}"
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
        val reply = root.optString("reply", "").ifBlank {
            if (actions.isEmpty()) "Done boss." else "Done boss."
        }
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
