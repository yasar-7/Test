package com.example.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.ToneGenerator
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.sin

private const val TAG = "WakeChimePlayer"

object WakeChimePlayer {
    suspend fun playChime() = withContext(Dispatchers.IO) {
        try {
            val sampleRate = 16000
            val totalSamples = (sampleRate * 0.18).toInt() // 180ms
            val pcm = ShortArray(totalSamples)
            val split = (totalSamples * 0.45).toInt()

            for (i in 0 until totalSamples) {
                val freq = if (i < split) 660.0 else 987.77
                val localIdx = if (i < split) i else i - split
                val localLen = if (i < split) split else totalSamples - split
                val env = sin(PI * localIdx / localLen).toFloat()
                val sample = sin(2.0 * PI * freq * i / sampleRate) * 0.35 * env
                pcm[i] = (sample * Short.MAX_VALUE).toInt().toShort()
            }

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(pcm.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            try {
                track.write(pcm, 0, pcm.size)
                track.play()
                kotlinx.coroutines.delay(200L)
            } finally {
                track.stop()
                track.release()
            }
        } catch (e: Exception) {
            Log.w(TAG, "AudioTrack chime failed, trying ToneGenerator", e)
            try {
                val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
                tg.startTone(ToneGenerator.TONE_PROP_ACK, 150)
                kotlinx.coroutines.delay(170L)
                tg.release()
            } catch (_: Exception) {
            }
        }
    }
}
