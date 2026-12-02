package com.example.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

private const val TAG = "SpeechCommandListener"

data class WakeListenOutcome(
    val matched: Boolean,
    val trailingCommand: String = "",
    val hadSpeechOrMatch: Boolean = false,
    val errorCode: Int? = null
)

class SpeechCommandListener(private val context: Context) {

    suspend fun listenOnce(
        preferOffline: Boolean,
        timeoutMs: Long = 9000L,
        onRmsLevel: ((Float) -> Unit)? = null
    ): Result<String> = withContext(Dispatchers.Main) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            return@withContext Result.failure(
                IllegalStateException("Speech recognition service is unavailable on this device.")
            )
        }

        val firstTry = runSingleRecognition(
            useOnDevice = preferOffline,
            preferOfflineExtra = preferOffline,
            timeoutMs = timeoutMs,
            onRmsLevel = onRmsLevel
        )

        // If offline recognizer failed because no offline language pack is installed, fallback automatically
        if (firstTry.isFailure && preferOffline) {
            return@withContext runSingleRecognition(
                useOnDevice = false,
                preferOfflineExtra = false,
                timeoutMs = timeoutMs,
                onRmsLevel = onRmsLevel
            )
        }
        firstTry
    }

    suspend fun listenForWakePhrase(
        preferOffline: Boolean,
        timeoutMs: Long = 7000L,
        onRmsLevel: ((Float) -> Unit)? = null
    ): WakeListenOutcome = withContext(Dispatchers.Main) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            return@withContext WakeListenOutcome(matched = false, errorCode = -1)
        }

        val outcome = runWakeSession(
            useOnDevice = preferOffline,
            preferOfflineExtra = preferOffline,
            timeoutMs = timeoutMs,
            onRmsLevel = onRmsLevel
        )

        // Automatic fallback if offline recognizer errored (e.g. offline pack missing)
        if (!outcome.matched && preferOffline && outcome.errorCode in listOf(
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_SERVER,
                SpeechRecognizer.ERROR_CLIENT
            )
        ) {
            return@withContext runWakeSession(
                useOnDevice = false,
                preferOfflineExtra = false,
                timeoutMs = timeoutMs,
                onRmsLevel = onRmsLevel
            )
        }
        outcome
    }

    private suspend fun runSingleRecognition(
        useOnDevice: Boolean,
        preferOfflineExtra: Boolean,
        timeoutMs: Long,
        onRmsLevel: ((Float) -> Unit)?
    ): Result<String> {
        val recognizer = createBestRecognizer(useOnDevice)
            ?: return Result.failure(IllegalStateException("Unable to create SpeechRecognizer."))

        return try {
            var latestPartial = ""
            val result = withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine<Result<String>> { cont ->
                    recognizer.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {}
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {
                            val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                            onRmsLevel?.invoke(norm)
                        }

                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {}

                        override fun onError(error: Int) {
                            if (cont.isActive) {
                                if (latestPartial.isNotBlank() &&
                                    (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH)
                                ) {
                                    cont.resume(Result.success(latestPartial))
                                } else {
                                    cont.resume(Result.failure(IllegalStateException(mapError(error))))
                                }
                            }
                        }

                        override fun onResults(results: Bundle?) {
                            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            val best = matches?.firstOrNull()?.trim().orEmpty().ifBlank { latestPartial }
                            if (cont.isActive) {
                                if (best.isNotEmpty()) {
                                    cont.resume(Result.success(best))
                                } else {
                                    cont.resume(Result.failure(IllegalStateException("No speech detected.")))
                                }
                            }
                        }

                        override fun onPartialResults(partialResults: Bundle?) {
                            val partial = partialResults
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                ?.trim()
                                .orEmpty()
                            if (partial.isNotEmpty()) {
                                latestPartial = partial
                            }
                        }

                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })

                    val intent = buildRecognizerIntent(preferOfflineExtra, maxResults = 3)
                    cont.invokeOnCancellation {
                        try {
                            recognizer.cancel()
                        } catch (_: Exception) {
                        }
                    }
                    recognizer.startListening(intent)
                }
            }
            result ?: if (latestPartial.isNotBlank()) {
                Result.success(latestPartial)
            } else {
                Result.failure(IllegalStateException("Listening timed out."))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Speech recognition error", e)
            Result.failure(IllegalStateException(e.localizedMessage ?: "Speech recognition failed."))
        } finally {
            try {
                recognizer.destroy()
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun runWakeSession(
        useOnDevice: Boolean,
        preferOfflineExtra: Boolean,
        timeoutMs: Long,
        onRmsLevel: ((Float) -> Unit)?
    ): WakeListenOutcome {
        val recognizer = createBestRecognizer(useOnDevice)
            ?: return WakeListenOutcome(matched = false, errorCode = -1)

        return try {
            var sawSpeech = false
            val outcome = withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine<WakeListenOutcome> { cont ->
                    recognizer.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {}
                        override fun onBeginningOfSpeech() {
                            sawSpeech = true
                        }

                        override fun onRmsChanged(rmsdB: Float) {
                            val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                            onRmsLevel?.invoke(norm)
                        }

                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {}

                        override fun onError(error: Int) {
                            if (cont.isActive) {
                                cont.resume(
                                    WakeListenOutcome(
                                        matched = false,
                                        hadSpeechOrMatch = sawSpeech,
                                        errorCode = error
                                    )
                                )
                            }
                        }

                        override fun onResults(results: Bundle?) {
                            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.map { it.trim() }
                                ?.filter { it.isNotEmpty() }
                                ?: emptyList()
                            if (matches.isNotEmpty()) sawSpeech = true
                            val hit = WakePhraseMatcher.match(matches)
                            if (cont.isActive) {
                                cont.resume(
                                    WakeListenOutcome(
                                        matched = hit.matched,
                                        trailingCommand = hit.trailingCommand,
                                        hadSpeechOrMatch = sawSpeech
                                    )
                                )
                            }
                        }

                        override fun onPartialResults(partialResults: Bundle?) {
                            val partials = partialResults
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.map { it.trim() }
                                ?.filter { it.isNotEmpty() }
                                ?: emptyList()
                            if (partials.isNotEmpty()) {
                                sawSpeech = true
                                val hit = WakePhraseMatcher.match(partials)
                                // If pure wake phrase matched in partial results, trigger immediately!
                                // If user is still speaking a trailing command, wait briefly for final or short command.
                                if (hit.matched && hit.trailingCommand.isEmpty() && cont.isActive) {
                                    try {
                                        recognizer.cancel()
                                    } catch (_: Exception) {
                                    }
                                    cont.resume(
                                        WakeListenOutcome(
                                            matched = true,
                                            trailingCommand = "",
                                            hadSpeechOrMatch = true
                                        )
                                    )
                                }
                            }
                        }

                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })

                    val intent = buildRecognizerIntent(preferOfflineExtra, maxResults = 5)
                    cont.invokeOnCancellation {
                        try {
                            recognizer.cancel()
                        } catch (_: Exception) {
                        }
                    }
                    recognizer.startListening(intent)
                }
            }
            outcome ?: WakeListenOutcome(matched = false, hadSpeechOrMatch = sawSpeech)
        } catch (e: Exception) {
            Log.e(TAG, "Wake recognition error", e)
            WakeListenOutcome(matched = false, errorCode = -2)
        } finally {
            try {
                recognizer.destroy()
            } catch (_: Exception) {
            }
        }
    }

    private fun buildRecognizerIntent(preferOffline: Boolean, maxResults: Int): Intent {
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, maxResults)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L)
        }
    }

    private fun createBestRecognizer(useOnDevice: Boolean): SpeechRecognizer? {
        return try {
            if (useOnDevice &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
            ) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Falling back to default SpeechRecognizer", e)
            try {
                SpeechRecognizer.createSpeechRecognizer(context)
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun mapError(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
        SpeechRecognizer.ERROR_CLIENT -> "Speech client interrupted"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech network error"
        SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch a command"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer busy"
        SpeechRecognizer.ERROR_SERVER -> "Speech service error"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard"
        else -> "Speech error ($code)"
    }
}
