package com.example.ai

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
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
        You are Jarvis, an ultra-fast, capable personal Android voice assistant.
        Given the user's command and a compact list of clickable/interactive on-screen elements, return a JSON plan of actions and a short spoken reply.

        Supported actions:
        - open_app: target = app name (e.g. "YouTube", "Settings", "WhatsApp", "Chrome")
        - call: target = contact name or phone number
        - send_sms: target = contact name or phone number, text = message body
        - search_web: target = "youtube" or "google", text = search query
        - flashlight: target = "on", "off", or "toggle"
        - volume: target = "up", "down", "mute", or "unmute"
        - media: target = "play", "pause", "next", or "previous"
        - set_alarm: target = "HH:MM" (24h), text = alarm label
        - set_timer: target = seconds (e.g. "300"), text = timer label
        - open_settings: target = "wifi", "bluetooth", "display", "sound", "apps", or "main"
        - click: target = element ID (e.g. "#3") or visible label
        - type: target = editable element ID (e.g. "#2", or "" if focused), text = string to enter
        - scroll: target = "down", "up", "left", or "right"
        - back / home: navigate globally; target = ""
        - wait: text = milliseconds (e.g. "1000")

        Efficiency & safety:
        - Prefer open_app, call, send_sms, search_web, flashlight, volume, media, set_alarm, set_timer, open_settings directly when appropriate.
        - If the user asks a general question or what is on screen without needing a tap, return actions: [] and put the answer in reply, with done: true.
        - If more steps remain after opening an app or tapping, set done: false so Jarvis re-reads the new screen.
        - Keep spoken replies concise and conversational (under 25 words).
    """.trimIndent()

    private val actionItemSchema = Schema.obj(
        properties = mapOf(
            "action" to Schema.enumeration(
                values = JarvisActionType.entries.map { it.wireName },
                description = "Action to perform"
            ),
            "target" to Schema.string(
                description = "Element ID (#1), app name, contact/phone, or direction"
            ),
            "text" to Schema.string(
                description = "Text payload, query, message body, or wait duration in ms"
            )
        ),
        optionalProperties = listOf("target", "text")
    )

    private val planResponseSchema = Schema.obj(
        properties = mapOf(
            "actions" to Schema.array(
                items = actionItemSchema,
                description = "Ordered list of JSON actions to execute"
            ),
            "reply" to Schema.string(
                description = "Short spoken confirmation or answer"
            ),
            "done" to Schema.boolean(
                description = "True if complete, false if another screen observation is needed"
            )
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
            systemInstruction = content {
                text(systemPrompt)
            }
        )
    }

    suspend fun planNextStep(
        command: String,
        screenPrompt: String,
        installedAppsHint: String,
        stepIndex: Int,
        previousActionsSummary: String,
        customApiKey: String,
        customModelId: String,
        fallbackScreenshot: Bitmap? = null
    ): Result<JarvisLlmPlan> {
        val userPrompt = buildString {
            appendLine("User command: $command")
            appendLine("Execution step: ${stepIndex + 1}")
            if (previousActionsSummary.isNotBlank()) {
                appendLine("Completed so far: $previousActionsSummary")
            }
            if (installedAppsHint.isNotBlank()) {
                appendLine("Sample installed apps: $installedAppsHint")
            }
            appendLine()
            append(screenPrompt)
        }

        if (customApiKey.isNotBlank()) {
            return callDirectGeminiRest(
                apiKey = customApiKey,
                modelId = customModelId.ifBlank { "gemini-2.5-flash" },
                userPrompt = userPrompt,
                fallbackScreenshot = fallbackScreenshot
            )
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
                "Cloud AI requires your Gemini API Key in the Engine tab on sideloaded phones (App Check 403)."
            } else {
                msg
            }
            Result.failure(IllegalStateException(friendly))
        }
    }

    private suspend fun callDirectGeminiRest(
        apiKey: String,
        modelId: String,
        userPrompt: String,
        fallbackScreenshot: Bitmap?
    ): Result<JarvisLlmPlan> = withContext(Dispatchers.IO) {
        try {
            val partsArray = JSONArray().apply {
                put(JSONObject().put("text", userPrompt))
                if (fallbackScreenshot != null) {
                    val baos = ByteArrayOutputStream()
                    fallbackScreenshot.compress(Bitmap.CompressFormat.JPEG, 75, baos)
                    val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                    put(
                        JSONObject().put(
                            "inline_data",
                            JSONObject()
                                .put("mime_type", "image/jpeg")
                                .put("data", b64)
                        )
                    )
                }
            }

            val schemaJson = JSONObject().apply {
                put("type", "OBJECT")
                put(
                    "properties",
                    JSONObject()
                        .put(
                            "actions",
                            JSONObject()
                                .put("type", "ARRAY")
                                .put(
                                    "items",
                                    JSONObject()
                                        .put("type", "OBJECT")
                                        .put(
                                            "properties",
                                            JSONObject()
                                                .put(
                                                    "action",
                                                    JSONObject()
                                                        .put("type", "STRING")
                                                        .put("enum", JSONArray(JarvisActionType.entries.map { it.wireName }))
                                                )
                                                .put("target", JSONObject().put("type", "STRING"))
                                                .put("text", JSONObject().put("type", "STRING"))
                                        )
                                        .put("required", JSONArray(listOf("action")))
                                )
                        )
                        .put("reply", JSONObject().put("type", "STRING"))
                        .put("done", JSONObject().put("type", "BOOLEAN"))
                )
                put("required", JSONArray(listOf("actions", "reply")))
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
                        .put("responseSchema", schemaJson)
                )
            }

            val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent"
            val request = Request.Builder()
                .url(url)
                .addHeader("x-goog-api-key", apiKey.trim())
                .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            withTimeout(50_000L) {
                httpClient.newCall(request).execute().use { resp ->
                    val respStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val errMsg = try {
                            JSONObject(respStr).optJSONObject("error")?.optString("message")
                        } catch (_: Exception) {
                            null
                        } ?: "Gemini API error (${resp.code})"
                        return@withTimeout Result.failure(IllegalStateException(errMsg))
                    }

                    val root = JSONObject(respStr)
                    val text = root.optJSONArray("candidates")
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts")
                        ?.optJSONObject(0)
                        ?.optString("text")
                        .orEmpty()

                    if (text.isBlank()) {
                        return@withTimeout Result.failure(IllegalStateException("Gemini API returned empty response."))
                    }
                    Result.success(parsePlanJson(text, "Gemini API Key ($modelId)"))
                }
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("Gemini API request timed out."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Direct Gemini REST call failed", e)
            Result.failure(IllegalStateException(e.localizedMessage ?: "Network call to Gemini API failed."))
        }
    }

    suspend fun verifyApiKey(apiKey: String, modelId: String): Result<String> =
        withContext(Dispatchers.IO) {
            if (apiKey.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("Enter an API key first."))
            }
            try {
                val payload = JSONObject().put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", "Reply with only: OK"))
                        )
                    )
                )
                val model = modelId.ifBlank { "gemini-2.5-flash" }
                val request = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .addHeader("x-goog-api-key", apiKey.trim())
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                httpClient.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        Result.success("Key verified with $model!")
                    } else {
                        val msg = try {
                            JSONObject(body).optJSONObject("error")?.optString("message")
                        } catch (_: Exception) {
                            null
                        } ?: "HTTP ${resp.code}"
                        Result.failure(IllegalStateException(msg))
                    }
                }
            } catch (e: Exception) {
                Result.failure(IllegalStateException(e.localizedMessage ?: "Connection failed"))
            }
        }

    private fun parsePlanJson(rawJson: String, sourceEngine: String): JarvisLlmPlan {
        val root = JSONObject(rawJson)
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
            rawJson = rawJson,
            sourceEngine = sourceEngine
        )
    }
}
