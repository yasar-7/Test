package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "JarvisLlmPlanner"

class JarvisLlmPlanner {

    private val actionItemSchema = Schema.obj(
        properties = mapOf(
            "action" to Schema.enumeration(
                values = listOf("click", "type", "scroll", "back", "home", "open_app", "wait"),
                description = "UI or navigation action to perform"
            ),
            "target" to Schema.string(
                description = "Element ID like #1, app name for open_app, or direction (down/up/left/right) for scroll"
            ),
            "text" to Schema.string(
                description = "Text to type for 'type' action, or wait duration in ms for 'wait' action"
            )
        ),
        optionalProperties = listOf("target", "text")
    )

    private val planResponseSchema = Schema.obj(
        properties = mapOf(
            "actions" to Schema.array(
                items = actionItemSchema,
                description = "Ordered list of JSON actions to perform. Empty if answering a purely conversational question."
            ),
            "reply" to Schema.string(
                description = "Concise, natural spoken confirmation or answer from Jarvis (max 2 short sentences)"
            ),
            "done" to Schema.boolean(
                description = "True if this plan completes the user's goal, false if another screen observation step is needed after these actions"
            )
        ),
        optionalProperties = listOf("done")
    )

    private val plannerModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                temperature = 0.2f
                responseMimeType = "application/json"
                responseSchema = planResponseSchema
            },
            systemInstruction = content {
                text(
                    """
                    You are Jarvis, an ultra-fast, concise personal Android voice assistant.
                    Given the user's voice command and a compact list of clickable/interactive on-screen elements, return a JSON plan of actions and a short spoken reply.

                    Action rules:
                    - click: set target to the element ID (e.g. "#3") or exact visible label.
                    - type: set target to the editable element ID (e.g. "#2", or "" if already focused) and text to the string to enter.
                    - scroll: set target to "down", "up", "left", or "right" (or a scrollable element ID).
                    - back / home: navigate globally; target can be "".
                    - open_app: set target to the app name (e.g. "YouTube", "Settings", "Chrome").
                    - wait: set text to milliseconds (e.g. "1000") when waiting for a screen transition.

                    Efficiency & safety:
                    - Prefer open_app directly when the user asks to open an app.
                    - If the user asks a general question or what is on screen without needing a tap, return actions: [] and put the answer in reply, with done: true.
                    - If you open an app or tap a search bar and more steps remain on the next screen, set done: false so Jarvis re-reads the new screen.
                    - Keep spoken replies crisp, helpful, and conversational (under 25 words).
                    """.trimIndent()
                )
            }
        )
    }

    suspend fun planNextStep(
        command: String,
        screenPrompt: String,
        installedAppsHint: String,
        stepIndex: Int,
        previousActionsSummary: String,
        fallbackScreenshot: Bitmap? = null
    ): Result<JarvisLlmPlan> {
        return try {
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

            val response = withTimeout(60_000L) {
                if (fallbackScreenshot != null) {
                    plannerModel.generateContent(
                        content {
                            image(fallbackScreenshot)
                            text("$userPrompt\nNote: Accessibility node tree was empty, so a downscaled screenshot is attached.")
                        }
                    )
                } else {
                    plannerModel.generateContent(userPrompt)
                }
            }

            val jsonText = response.text
            if (jsonText.isNullOrBlank()) {
                return Result.failure(IllegalStateException("Gemini returned an empty plan."))
            }

            Result.success(parsePlanJson(jsonText))
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini planning timed out", e)
            Result.failure(IllegalStateException("Jarvis timed out waiting for Gemini (60s)."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini planning failed", e)
            Result.failure(IllegalStateException(e.localizedMessage ?: "Failed to generate action plan."))
        }
    }

    private fun parsePlanJson(rawJson: String): JarvisLlmPlan {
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
            rawJson = rawJson
        )
    }
}
