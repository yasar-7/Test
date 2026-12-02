package com.example.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.data.prefs.ListeningMode
import com.example.state.EnginePhase
import com.example.state.JarvisStateBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

private const val TAG = "WakeWordEngine"

/**
 * Tri-mode Wake Word Engine:
 * - ECO: Low-end devices. Ultra-light 1KB AudioRecord VAD + fast 2-frame onset + SpeechRecognizer check.
 * - BALANCED: Sharp screen-off listening. VAD triggers a 35-second hot continuous SpeechRecognizer window.
 * - PRO: Ultra-sharp always-hot continuous SpeechRecognizer with instant partial-result wake trigger.
 */
class WakeWordEngine(
    private val context: Context,
    private val stateBus: JarvisStateBus,
    private val speechListener: SpeechCommandListener,
    private val modeProvider: () -> ListeningMode,
    private val sensitivityProvider: () -> Float,
    private val preferOfflineProvider: () -> Boolean,
    private val onWakeDetected: suspend (trailingCommand: String) -> Unit
) {
    private val sampleRate = 16000
    private val frameSamples = 512 // 32ms window -> 1KB buffer

    @Volatile
    private var pausedForCommand = false

    private var monitorJob: Job? = null

    fun start(scope: CoroutineScope) {
        if (monitorJob?.isActive == true) return
        monitorJob = scope.launch(Dispatchers.IO) {
            runLoop()
        }
    }

    fun stop() {
        monitorJob?.cancel()
        monitorJob = null
        stateBus.setAudioLevel(0f)
    }

    fun setPausedForCommand(paused: Boolean) {
        pausedForCommand = paused
        if (paused) {
            stateBus.setAudioLevel(0f)
        }
    }

    private suspend fun runLoop() {
        var continuousHotUntilMs = 0L

        while (currentCoroutineContext().isActive) {
            if (pausedForCommand) {
                delay(150L)
                continue
            }

            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED
            ) {
                delay(500L)
                continue
            }

            val mode = modeProvider()

            when (mode) {
                ListeningMode.PRO -> {
                    // PRO: Always-hot continuous SpeechRecognizer with instant partial-result match
                    runContinuousWakePass(timeoutMs = 7500L)
                }

                ListeningMode.BALANCED -> {
                    val now = System.currentTimeMillis()
                    if (now < continuousHotUntilMs) {
                        val outcome = runContinuousWakePass(timeoutMs = 6500L)
                        if (outcome.hadSpeechOrMatch) {
                            continuousHotUntilMs = System.currentTimeMillis() + 35_000L
                        }
                    } else {
                        // Rest in low-power VAD until speech sound arrives, then enter 35s hot window
                        val heardVoice = waitForVadSpeechOnset(requiredFrames = 2)
                        if (heardVoice && !pausedForCommand) {
                            continuousHotUntilMs = System.currentTimeMillis() + 35_000L
                            runContinuousWakePass(timeoutMs = 5500L)
                        }
                    }
                }

                ListeningMode.ECO -> {
                    // ECO: Ultra-lightweight VAD gate + fast single wake check for budget hardware
                    val heardVoice = waitForVadSpeechOnset(requiredFrames = 2)
                    if (heardVoice && !pausedForCommand) {
                        runContinuousWakePass(timeoutMs = 4200L)
                        delay(200L)
                    }
                }
            }
        }
    }

    private suspend fun runContinuousWakePass(timeoutMs: Long): WakeListenOutcome {
        val outcome = speechListener.listenForWakePhrase(
            preferOffline = preferOfflineProvider(),
            timeoutMs = timeoutMs,
            onRmsLevel = { stateBus.setAudioLevel(it) }
        )

        if (outcome.matched && !pausedForCommand && currentCoroutineContext().isActive) {
            pausedForCommand = true
            try {
                onWakeDetected(outcome.trailingCommand)
            } finally {
                pausedForCommand = false
            }
            delay(350L)
        } else if (outcome.errorCode == android.speech.SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
            delay(450L)
        } else {
            delay(80L)
        }
        return outcome
    }

    private suspend fun waitForVadSpeechOnset(requiredFrames: Int): Boolean {
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(frameSamples * 4)

        val pcmBuffer = ShortArray(frameSamples)
        var lastUiEmit = 0L
        var speechFrames = 0
        var audioRecord: AudioRecord? = null

        try {
            audioRecord = openBestAudioRecord(minBuf)
            if (audioRecord == null) {
                delay(1200L)
                return false
            }

            audioRecord.startRecording()
            while (currentCoroutineContext().isActive && !pausedForCommand) {
                // Re-check if user switched to PRO mode while resting in VAD
                if (modeProvider() == ListeningMode.PRO) {
                    return false
                }

                val read = audioRecord.read(pcmBuffer, 0, frameSamples)
                if (read <= 0) {
                    delay(40L)
                    continue
                }

                val (rmsNorm, zcr) = computeAcousticFeatures(pcmBuffer, read)
                val now = System.currentTimeMillis()
                if (now - lastUiEmit > 90L) {
                    stateBus.setAudioLevel((rmsNorm * 5f).coerceIn(0f, 1f))
                    lastUiEmit = now
                }

                // More sensitive threshold for sharp listening
                val sens = sensitivityProvider().coerceIn(0.1f, 0.95f)
                val threshold = 0.08f - (sens * 0.068f) // 0.015..0.073
                val isSpeechBand = rmsNorm > threshold && zcr in 0.015f..0.42f

                if (isSpeechBand) {
                    speechFrames++
                } else {
                    speechFrames = (speechFrames - 1).coerceAtLeast(0)
                }

                if (speechFrames >= requiredFrames) {
                    return true
                }
            }
        } catch (se: SecurityException) {
            Log.e(TAG, "Missing RECORD_AUDIO permission", se)
            stateBus.setPhase(EnginePhase.ERROR, "Microphone permission required")
            delay(1500L)
        } catch (e: Exception) {
            Log.e(TAG, "AudioRecord VAD error", e)
            delay(700L)
        } finally {
            try {
                audioRecord?.stop()
            } catch (_: Exception) {
            }
            try {
                audioRecord?.release()
            } catch (_: Exception) {
            }
        }
        return false
    }

    private fun openBestAudioRecord(minBuf: Int): AudioRecord? {
        val sources = listOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )
        for (source in sources) {
            try {
                val rec = AudioRecord(
                    source,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    return rec
                }
                rec.release()
            } catch (_: SecurityException) {
                throw SecurityException("RECORD_AUDIO denied")
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun computeAcousticFeatures(samples: ShortArray, count: Int): Pair<Float, Float> {
        var sumSq = 0.0
        var zeroCrossings = 0
        var prevSign = samples[0] >= 0

        for (i in 0 until count) {
            val norm = samples[i] / 32768.0
            sumSq += norm * norm
            val sign = samples[i] >= 0
            if (sign != prevSign) {
                zeroCrossings++
                prevSign = sign
            }
        }
        val rms = sqrt(sumSq / count).toFloat()
        val zcr = zeroCrossings.toFloat() / count.toFloat()
        return rms to zcr
    }
}
