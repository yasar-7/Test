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
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.sqrt

private const val TAG = "WakeWordEngine"

/**
 * Tri-mode Wake Word Engine with strict AudioRecord release synchronization:
 * - ECO: Low-end devices. Ultra-light 1KB AudioRecord VAD + fast onset + wake check.
 * - BALANCED: Sharp screen-off listening. VAD triggers 35s continuous hot SpeechRecognizer window.
 * - PRO: Always-hot continuous SpeechRecognizer with instant partial-result wake trigger.
 * - Guarantees AudioRecord is stopped and released BEFORE greeting/command SpeechRecognizer opens.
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
    private val frameSamples = 512

    @Volatile
    private var pausedForCommand = false

    @Volatile
    private var activeAudioRecord: AudioRecord? = null

    @Volatile
    private var audioHardwareActive = false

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
        forceReleaseAudioRecord()
        stateBus.setAudioLevel(0f)
    }

    fun setPausedForCommand(paused: Boolean) {
        pausedForCommand = paused
        if (paused) {
            forceReleaseAudioRecord()
            stateBus.setAudioLevel(0f)
        }
    }

    /**
     * Stops wake AudioRecord cleanly and awaits hardware release before TTS/SpeechRecognizer opens.
     */
    suspend fun stopAndReleaseSynchronously() {
        pausedForCommand = true
        forceReleaseAudioRecord()
        stateBus.setAudioLevel(0f)
        withTimeoutOrNull(450L) {
            while (audioHardwareActive) {
                delay(20L)
            }
        }
    }

    @Synchronized
    private fun forceReleaseAudioRecord() {
        val rec = activeAudioRecord
        activeAudioRecord = null
        if (rec != null) {
            try {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            } catch (_: Exception) {
            }
            try {
                rec.release()
            } catch (_: Exception) {
            }
        }
        audioHardwareActive = false
    }

    private suspend fun runLoop() {
        var continuousHotUntilMs = 0L

        while (currentCoroutineContext().isActive) {
            if (pausedForCommand) {
                delay(140L)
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
                        val heardVoice = waitForVadSpeechOnset(requiredFrames = 2)
                        if (heardVoice && !pausedForCommand) {
                            continuousHotUntilMs = System.currentTimeMillis() + 35_000L
                            runContinuousWakePass(timeoutMs = 5500L)
                        }
                    }
                }

                ListeningMode.ECO -> {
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
            stopAndReleaseSynchronously()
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
            activeAudioRecord = audioRecord
            audioHardwareActive = true
            audioRecord.startRecording()

            while (currentCoroutineContext().isActive && !pausedForCommand) {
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

                val sens = sensitivityProvider().coerceIn(0.1f, 0.95f)
                val threshold = 0.08f - (sens * 0.068f)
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
            activeAudioRecord = null
            try {
                audioRecord?.stop()
            } catch (_: Exception) {
            }
            try {
                audioRecord?.release()
            } catch (_: Exception) {
            }
            audioHardwareActive = false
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
