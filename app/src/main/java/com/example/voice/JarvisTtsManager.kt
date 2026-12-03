package com.example.voice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

private const val TAG = "JarvisTtsManager"

/**
 * Multi-language (English / Tamil / Hindi) TTS manager:
 * - Resumes suspend callers on the MAIN thread cleanly inside UtteranceProgressListener.onDone
 *   so SpeechRecognizer only opens AFTER audio playback finishes cleanly
 * - Checks locale voice pack availability and reports missing Tamil/English packs for easy installation
 * - Auto-releases TTS engine after 25s of idle time to keep background RAM low
 */
class JarvisTtsManager(
    private val context: Context,
    private val onMissingLanguagePack: (String?) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var readyDeferred: CompletableDeferred<Boolean> = CompletableDeferred()
    private val pendingUtterances = ConcurrentHashMap<String, kotlinx.coroutines.CancellableContinuation<Unit>>()
    private var idleReleaseJob: Job? = null

    @Volatile
    var lastSpokenText: String = ""
        private set

    fun buildInstallTtsDataIntent(): Intent {
        return Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    @Synchronized
    fun ensureInitialized() {
        idleReleaseJob?.cancel()
        if (tts != null) return
        val deferred = CompletableDeferred<Boolean>()
        readyDeferred = deferred

        try {
            tts = TextToSpeech(appContext) { status ->
                val ok = status == TextToSpeech.SUCCESS
                if (ok) {
                    tts?.apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        selectLocaleSafe(Locale("en", "IN"))
                        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {}

                            override fun onDone(utteranceId: String?) {
                                utteranceId?.let { id ->
                                    mainHandler.post {
                                        pendingUtterances.remove(id)?.let { cont ->
                                            if (cont.isActive) cont.resume(Unit)
                                        }
                                    }
                                }
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                utteranceId?.let { id ->
                                    mainHandler.post {
                                        pendingUtterances.remove(id)?.let { cont ->
                                            if (cont.isActive) cont.resume(Unit)
                                        }
                                    }
                                }
                            }

                            override fun onError(utteranceId: String?, errorCode: Int) {
                                utteranceId?.let { id ->
                                    mainHandler.post {
                                        pendingUtterances.remove(id)?.let { cont ->
                                            if (cont.isActive) cont.resume(Unit)
                                        }
                                    }
                                }
                            }
                        })
                    }
                } else {
                    Log.e(TAG, "TextToSpeech init failed with status=$status")
                }
                if (!deferred.isCompleted) {
                    deferred.complete(ok)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed creating TextToSpeech", e)
            if (!deferred.isCompleted) deferred.complete(false)
        }
    }

    private fun selectLocaleSafe(target: Locale): Boolean {
        val engine = tts ?: return false
        val status = engine.isLanguageAvailable(target)
        return if (status == TextToSpeech.LANG_AVAILABLE ||
            status == TextToSpeech.LANG_COUNTRY_AVAILABLE ||
            status == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE
        ) {
            engine.language = target
            onMissingLanguagePack(null)
            true
        } else {
            if (target.language == "ta" || target.language == "hi") {
                onMissingLanguagePack(target.displayLanguage)
            }
            val fallbackRes = engine.setLanguage(Locale("en", "IN"))
            if (fallbackRes == TextToSpeech.LANG_MISSING_DATA || fallbackRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.language = Locale.US
            }
            false
        }
    }

    suspend fun speakAndAwait(
        text: String,
        speechRate: Float = 1.05f,
        languageCode: String = "en",
        timeoutMs: Long = 9000L
    ) {
        if (text.isBlank()) return
        lastSpokenText = text
        idleReleaseJob?.cancel()
        ensureInitialized()
        val ready = withTimeoutOrNull(3500L) { readyDeferred.await() } ?: false
        val engine = tts
        if (!ready || engine == null) {
            Log.w(TAG, "TTS not ready; skipping spoken output")
            scheduleIdleRelease()
            return
        }

        try {
            val desiredLocale = when (languageCode.lowercase()) {
                "ta" -> Locale("ta", "IN")
                "hi" -> Locale("hi", "IN")
                else -> Locale("en", "IN")
            }
            selectLocaleSafe(desiredLocale)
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
        } catch (e: Exception) {
            Log.e(TAG, "TTS speak failed", e)
        } finally {
            scheduleIdleRelease()
        }
    }

    private fun scheduleIdleRelease() {
        idleReleaseJob?.cancel()
        idleReleaseJob = scope.launch {
            delay(25_000L)
            if (pendingUtterances.isEmpty()) {
                shutdown()
            }
        }
    }

    fun stopSpeaking() {
        try {
            tts?.stop()
        } catch (_: Exception) {
        }
        pendingUtterances.values.forEach { cont ->
            if (cont.isActive) cont.resume(Unit)
        }
        pendingUtterances.clear()
        scheduleIdleRelease()
    }

    @Synchronized
    fun shutdown() {
        idleReleaseJob?.cancel()
        idleReleaseJob = null
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        } finally {
            tts = null
        }
    }
}
