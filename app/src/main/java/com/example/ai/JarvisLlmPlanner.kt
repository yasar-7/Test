package com.example.ai

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.data.prefs.AiProvider
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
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

class JarvisLlmPlanner {

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private val systemPrompt = """
        You are Jarvis, an ultra-fast, capable personal Android AI assistant with full phone control.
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
        - Use open_app, call, send_whatsapp, send_sms, search_web, flashlight, volume, brightness, ringer_mode, media, set_alarm, set_timer directly when possible.
        - If the user asks a general question or asks about the screen without tapping, return actions: [] and put the answer in reply, with done: true.
        - If more UI steps remain after opening an app or tapping, set done: false so Jarvis reads the next screen.
        - Output raw JSON only.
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
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                temperature = 0.2f
                responseMimeType = "application/json"
                responseSchema = planResponseSchema
            },
            systemInstruction = content { text(systemPrompt) }
        )
    }

    suspend fun planNextStep(
        command: String,
        screenPrompt: String,
        installedAppsHint: String,
        stepIndex: Int,
        previousActionsSummary: String,
        provider: AiProvider,
        customApiKey: String,
        customModelId: String,
        customBaseUrl: String,
        fallbackScreenshot: Bitmap? = null
    ): Result<JarvisLlmPlan> {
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

        val key = customApiKey.trim()
        if (key.isNotBlank()) {
            val resolvedProvider = resolveProvider(provider, key, customBaseUrl)
            val resolvedModel = resolveModel(resolvedProvider, customModelId)
            val resolvedBaseUrl = resolveBaseUrl(resolvedProvider, customBaseUrl)

            return when (resolvedProvider) {
                AiProvider.GEMINI -> callGeminiRest(
                    apiKey = key,
                    modelId = resolvedModel,
                    baseUrl = resolvedBaseUrl,
                    userPrompt = userPrompt,
                    fallbackScreenshot = fallbackScreenshot
                )
                AiProvider.ANTHROPIC -> callAnthropicRest(
                    apiKey = key,
                    modelId = resolvedModel,
                    baseUrl = resolvedBaseUrl,
                    userPrompt = userPrompt,
                    fallbackScreenshot = fallbackScreenshot
                )
                else -> callOpenAiCompatibleRest(
                    providerLabel = resolvedProvider.label,
                    apiKey = key,
                    modelId = resolvedModel,
                    baseUrl = resolvedBaseUrl,
                    userPrompt = userPrompt,
                    fallbackScreenshot = fallbackScreenshot
                )
            }
        }

        return try {
            val response = withTimeout(60_000L) {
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
                return Result.failure(IllegalStateException("Gemini returned an empty plan."))
            }

            Result.success(parsePlanJson(jsonText, "Firebase AI Logic"))
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini planning timed out", e)
            Result.failure(IllegalStateException("Jarvis timed out waiting for Gemini (60s)."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI planning failed", e)
            val msg = e.localizedMessage ?: "Firebase AI failed."
            val friendly = if (msg.contains("403") || msg.contains("App Check", ignoreCase = true)) {
                "Add any API key (Gemini, OpenAI, Groq, OpenRouter, or Claude) in the Engine tab for cloud AI on sideloaded phones."
            } else {
                msg
            }
            Result.failure(IllegalStateException(friendly))
        }
    }

    fun resolveProvider(provider: AiProvider, apiKey: String, customBaseUrl: String): AiProvider {
        if (provider != AiProvider.AUTO) return provider
        if (customBaseUrl.isNotBlank()) return AiProvider.CUSTOM
        return when {
            apiKey.startsWith("AIza") -> AiProvider.GEMINI
            apiKey.startsWith("gsk_") -> AiProvider.GROQ
            apiKey.startsWith("sk-or-") -> AiProvider.OPENROUTER
            apiKey.startsWith("sk-ant-") -> AiProvider.ANTHROPIC
            apiKey.startsWith("sk-") -> AiProvider.OPENAI
            else -> AiProvider.OPENAI
        }
    }

    private fun resolveModel(provider: AiProvider, customModel: String): String {
        val cleaned = customModel.trim()
        if (cleaned.isNotEmpty() && !cleaned.equals("auto", ignoreCase = true)) return cleaned
        return when (provider) {
            AiProvider.AUTO -> "gemini-2.5-flash"
            else -> provider.defaultModel
        }
    }

    private fun resolveBaseUrl(provider: AiProvider, customBaseUrl: String): String {
        val cleaned = customBaseUrl.trim().trimEnd('/')
        if (cleaned.isNotEmpty()) return cleaned
        return provider.defaultBaseUrl.ifBlank { AiProvider.OPENAI.defaultBaseUrl }
    }

    private suspend fun callGeminiRest(
        apiKey: String,
        modelId: String,
        baseUrl: String,
        userPrompt: String,
        fallbackScreenshot: Bitmap?
    ): Result<JarvisLlmPlan> = withContext(Dispatchers.IO) {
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

            val url = "$baseUrl/models/$modelId:generateContent?key=${apiKey.trim()}"
            val request = Request.Builder()
                .url(url)
                .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            withTimeout(50_000L) {
                httpClient.newCall(request).execute().use { resp ->
                    val respStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withTimeout Result.failure(
                            IllegalStateException(extractErrorMessage(respStr, resp.code))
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
                        return@withTimeout Result.failure(IllegalStateException("Gemini returned empty response."))
                    }
                    Result.success(parsePlanJson(text, "Gemini ($modelId)"))
                }
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("Gemini API request timed out."))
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
    ): Result<JarvisLlmPlan> = withContext(Dispatchers.IO) {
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

            withTimeout(50_000L) {
                httpClient.newCall(request).execute().use { resp ->
                    val respStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withTimeout Result.failure(
                            IllegalStateException(extractErrorMessage(respStr, resp.code))
                        )
                    }
                    val text = JSONObject(respStr)
                        .optJSONArray("choices")
                        ?.optJSONObject(0)
                        ?.optJSONObject("message")
                        ?.optString("content")
                        .orEmpty()
                    if (text.isBlank()) {
                        return@withTimeout Result.failure(IllegalStateException("$providerLabel returned empty response."))
                    }
                    Result.success(parsePlanJson(text, "$providerLabel ($modelId)"))
                }
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("$providerLabel request timed out."))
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
    ): Result<JarvisLlmPlan> = withContext(Dispatchers.IO) {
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
                put("max_tokens", 700)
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

            withTimeout(50_000L) {
                httpClient.newCall(request).execute().use { resp ->
                    val respStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withTimeout Result.failure(
                            IllegalStateException(extractErrorMessage(respStr, resp.code))
                        )
                    }
                    val text = JSONObject(respStr)
                        .optJSONArray("content")
                        ?.optJSONObject(0)
                        ?.optString("text")
                        .orEmpty()
                    if (text.isBlank()) {
                        return@withTimeout Result.failure(IllegalStateException("Claude returned empty response."))
                    }
                    Result.success(parsePlanJson(text, "Claude ($modelId)"))
                }
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("Claude request timed out."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Anthropic REST call failed", e)
            Result.failure(IllegalStateException(e.localizedMessage ?: "Claude connection failed."))
        }
    }

    suspend fun verifyApiKey(
        provider: AiProvider,
        apiKey: String,
        modelId: String,
        customBaseUrl: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Enter an API key first."))
        }
        val resolvedProvider = resolveProvider(provider, key, customBaseUrl)
        val resolvedModel = resolveModel(resolvedProvider, modelId)
        val resolvedBase = resolveBaseUrl(resolvedProvider, customBaseUrl)

        try {
            when (resolvedProvider) {
                AiProvider.GEMINI -> {
                    val payload = JSONObject().put(
                        "contents",
                        JSONArray().put(
                            JSONObject().put(
                                "parts",
                                JSONArray().put(JSONObject().put("text", "Reply OK"))
                            )
                        )
                    )
                    val req = Request.Builder()
                        .url("$resolvedBase/models/$resolvedModel:generateContent?key=$key")
                        .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (resp.isSuccessful) {
                            Result.success("Verified Gemini key ($resolvedModel)!")
                        } else {
                            Result.failure(IllegalStateException(extractErrorMessage(body, resp.code)))
                        }
                    }
                }

                AiProvider.ANTHROPIC -> {
                    val payload = JSONObject()
                        .put("model", resolvedModel)
                        .put("max_tokens", 16)
                        .put(
                            "messages",
                            JSONArray().put(JSONObject().put("role", "user").put("content", "Reply OK"))
                        )
                    val endpoint = if (resolvedBase.endsWith("/messages")) resolvedBase else "$resolvedBase/messages"
                    val req = Request.Builder()
                        .url(endpoint)
                        .addHeader("x-api-key", key)
                        .addHeader("anthropic-version", "2023-06-01")
                        .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (resp.isSuccessful) {
                            Result.success("Verified Claude key ($resolvedModel)!")
                        } else {
                            Result.failure(IllegalStateException(extractErrorMessage(body, resp.code)))
                        }
                    }
                }

                else -> {
                    val payload = JSONObject()
                        .put("model", resolvedModel)
                        .put(
                            "messages",
                            JSONArray().put(JSONObject().put("role", "user").put("content", "Reply OK"))
                        )
                        .put("max_tokens", 16)
                    val endpoint = if (resolvedBase.endsWith("/chat/completions")) {
                        resolvedBase
                    } else {
                        "$resolvedBase/chat/completions"
                    }
                    val req = Request.Builder()
                        .url(endpoint)
                        .addHeader("Authorization", "Bearer $key")
                        .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (resp.isSuccessful) {
                            Result.success("Verified ${resolvedProvider.label} key ($resolvedModel)!")
                        } else {
                            Result.failure(IllegalStateException(extractErrorMessage(body, resp.code)))
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException(e.localizedMessage ?: "Verification request failed"))
        }
    }

    private fun extractErrorMessage(body: String, code: Int): String {
        return try {
            val json = JSONObject(body)
            json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: json.optString("message").takeIf { it.isNotBlank() }
                ?: "HTTP $code"
        } catch (_: Exception) {
            "HTTP $code"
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

    private fun parsePlanJson(rawText: String, sourceEngine: String): JarvisLlmPlan {
        val jsonClean = extractJsonObject(rawText)
        val root = JSONObject(jsonClean)
        val actionsJson = root.optJSONArray("actions")
        val actions = buildList {
            if (actionsJson != null) {
                for (i in 0 until actionsJson.length()) {
                    val obj = actionsJson.optJSONObject(i) ?: continue
                    val actionStr = obj.optString("action", "wait")
                    val target = obj.optString("target", "")
                    val text = obj.optString("text", "")
                    add(
                        JarvisPlannedAction(
                            action = JarvisActionType.fromWire(actionStr),
                            target = target,
                            text = text
                        )
                    )
                }
            }
        }
        val reply = root.optString("reply", "").ifBlank {
            if (actions.isEmpty()) "Done, boss." else "Executing that now, boss."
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
