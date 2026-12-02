package com.example.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.state.JarvisStateBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

private const val TAG = "WakeWordEngine"

/**
 * Ultra-lightweight offline Voice Activity Detector (16kHz mono, 1KB buffer)
 * paired with offline SpeechRecognizer phrase verification for "Hey Jarvis".
 * Keeps RAM footprint under ~250KB so 4GB RAM devices remain responsive.
 */
class WakeWordEngine(
    private val context: Context,
    private val stateBus: JarvisStateBus,
    private val speechListener: SpeechCommandListener,
    private val sensitivityProvider: () -> Float,
    private val onWakeDetected: suspend () -> Unit
) {
    private val sampleRate = 16000
    private val frameSamples = 512 // 32ms window -> 1KB buffer

    @Volatile
    private var pausedForCommand = false

    private var monitorJob: Job? = null

    private val wakeKeywords = listOf(
        "hey jarvis",
        "hi jarvis",
        "ok jarvis",
        "okay jarvis",
        "jarvis"
    )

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
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(frameSamples * 4)

        val pcmBuffer = ShortArray(frameSamples)
        var lastUiEmit = 0L
        var speechFrames = 0

        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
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

            var audioRecord: AudioRecord? = null
            try {
                audioRecord = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )

                if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                    Log.w(TAG, "AudioRecord failed to initialize; retrying in 1.5s")
                    audioRecord.release()
                    delay(1500L)
                    continue
                }

                audioRecord.startRecording()
                speechFrames = 0

                while (kotlinx.coroutines.currentCoroutineContext().isActive && !pausedForCommand) {
                    val read = audioRecord.read(pcmBuffer, 0, frameSamples)
                    if (read <= 0) {
                        delay(40L)
                        continue
                    }

                    val (rmsNorm, zcr) = computeAcousticFeatures(pcmBuffer, read)
                    val now = System.currentTimeMillis()
                    if (now - lastUiEmit > 85L) {
                        stateBus.setAudioLevel((rmsNorm * 4f).coerceIn(0f, 1f))
                        lastUiEmit = now
                    }

                    // Sensitivity 0.1..0.95 -> threshold 0.12..0.02
                    val threshold = 0.13f - (sensitivityProvider().coerceIn(0.1f, 0.95f) * 0.11f)
                    val isSpeechBand = rmsNorm > threshold && zcr in 0.02f..0.38f

                    if (isSpeechBand) {
                        speechFrames++
                    } else {
                        speechFrames = (speechFrames - 1).coerceAtLeast(0)
                    }

                    // Require ~160ms of speech-band energy before invoking offline wake check
                    if (speechFrames >= 5) {
                        speechFrames = 0
                        break
                    }
                }
            } catch (se: SecurityException) {
                Log.e(TAG, "Missing RECORD_AUDIO permission", se)
                delay(1500L)
                continue
            } catch (e: Exception) {
                Log.e(TAG, "AudioRecord loop error", e)
                delay(800L)
                continue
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

            if (!pausedForCommand && kotlinx.coroutines.currentCoroutineContext().isActive) {
                val matched = verifyWakeKeywordOffline()
                if (matched) {
                    pausedForCommand = true
                    try {
                        onWakeDetected()
                    } finally {
                        pausedForCommand = false
                    }
                    delay(500L)
                } else {
                    // Brief cooldown before re-arming VAD
                    delay(350L)
                }
            }
        }
    }

    private suspend fun verifyWakeKeywordOffline(): Boolean {
        val res = speechListener.listenOnce(
            preferOffline = true,
            timeoutMs = 2800L,
            onRmsLevel = { stateBus.setAudioLevel(it) }
        )
        val heard = res.getOrNull()?.lowercase()?.trim().orEmpty()
        if (heard.isEmpty()) return false
        Log.d(TAG, "Wake check heard: \"$heard\"")
        return wakeKeywords.any { keyword -> heard.contains(keyword) }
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
