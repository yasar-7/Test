package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

private const val TAG = "JarvisTtsManager"

class JarvisTtsManager(private val context: Context) {
    @Volatile
    private var tts: TextToSpeech? = null
    private val readyDeferred = CompletableDeferred<Boolean>()
    private val pendingUtterances = ConcurrentHashMap<String, kotlinx.coroutines.CancellableContinuation<Unit>>()

    @Synchronized
    fun ensureInitialized() {
        if (tts != null) return
        tts = TextToSpeech(context.applicationContext) { status ->
            val ok = status == TextToSpeech.SUCCESS
            if (ok) {
                tts?.apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    val res = setLanguage(Locale.US)
                    if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                        setLanguage(Locale.getDefault())
                    }
                    setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}

                        override fun onDone(utteranceId: String?) {
                            utteranceId?.let { id ->
                                pendingUtterances.remove(id)?.let { cont ->
                                    if (cont.isActive) cont.resume(Unit)
                                }
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            utteranceId?.let { id ->
                                pendingUtterances.remove(id)?.let { cont ->
                                    if (cont.isActive) cont.resume(Unit)
                                }
                            }
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            utteranceId?.let { id ->
                                pendingUtterances.remove(id)?.let { cont ->
                                    if (cont.isActive) cont.resume(Unit)
                                }
                            }
                        }
                    })
                }
            } else {
                Log.e(TAG, "TextToSpeech init failed with status=$status")
            }
            if (!readyDeferred.isCompleted) {
                readyDeferred.complete(ok)
            }
        }
    }

    suspend fun speakAndAwait(text: String, speechRate: Float = 1.05f, timeoutMs: Long = 8000L) {
        if (text.isBlank()) return
        ensureInitialized()
        val ready = withTimeoutOrNull(3000L) { readyDeferred.await() } ?: false
        val engine = tts
        if (!ready || engine == null) {
            Log.w(TAG, "TTS not ready; skipping spoken output")
            return
        }

        engine.setSpeechRate(speechRate.coerceIn(0.7f, 1.5f))
        val utteranceId = UUID.randomUUID().toString()

        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Unit> { cont ->
                pendingUtterances[utteranceId] = cont
                cont.invokeOnCancellation {
                    pendingUtterances.remove(utteranceId)
                }
                val params = Bundle().apply {
                    putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, android.media.AudioManager.STREAM_MUSIC)
                }
                val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
                if (result == TextToSpeech.ERROR) {
                    pendingUtterances.remove(utteranceId)
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }
    }

    fun stopSpeaking() {
        try {
            tts?.stop()
        } catch (_: Exception) {
        }
    }

    fun shutdown() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        } finally {
            tts = null
        }
    }
}
