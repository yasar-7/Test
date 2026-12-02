package com.example.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.jarvisDataStore: DataStore<Preferences> by preferencesDataStore(name = "jarvis_settings")

data class JarvisSettings(
    val wakeSensitivity: Float = 0.55f,
    val preferOfflineSpeech: Boolean = false,
    val speakResponses: Boolean = true,
    val ttsRate: Float = 1.05f,
    val maxStepsPerCommand: Int = 3
)

class JarvisPreferencesRepository(private val context: Context) {
    private object Keys {
        val WAKE_SENSITIVITY = floatPreferencesKey("wake_sensitivity")
        val PREFER_OFFLINE_SPEECH = booleanPreferencesKey("prefer_offline_speech")
        val SPEAK_RESPONSES = booleanPreferencesKey("speak_responses")
        val TTS_RATE = floatPreferencesKey("tts_rate")
        val MAX_STEPS = intPreferencesKey("max_steps")
    }

    val settings: Flow<JarvisSettings> = context.jarvisDataStore.data.map { prefs ->
        JarvisSettings(
            wakeSensitivity = prefs[Keys.WAKE_SENSITIVITY] ?: 0.55f,
            preferOfflineSpeech = prefs[Keys.PREFER_OFFLINE_SPEECH] ?: false,
            speakResponses = prefs[Keys.SPEAK_RESPONSES] ?: true,
            ttsRate = prefs[Keys.TTS_RATE] ?: 1.05f,
            maxStepsPerCommand = (prefs[Keys.MAX_STEPS] ?: 3).coerceIn(1, 5)
        )
    }

    suspend fun setWakeSensitivity(value: Float) {
        context.jarvisDataStore.edit { it[Keys.WAKE_SENSITIVITY] = value.coerceIn(0.1f, 0.95f) }
    }

    suspend fun setPreferOfflineSpeech(enabled: Boolean) {
        context.jarvisDataStore.edit { it[Keys.PREFER_OFFLINE_SPEECH] = enabled }
    }

    suspend fun setSpeakResponses(enabled: Boolean) {
        context.jarvisDataStore.edit { it[Keys.SPEAK_RESPONSES] = enabled }
    }

    suspend fun setTtsRate(rate: Float) {
        context.jarvisDataStore.edit { it[Keys.TTS_RATE] = rate.coerceIn(0.7f, 1.5f) }
    }

    suspend fun setMaxSteps(steps: Int) {
        context.jarvisDataStore.edit { it[Keys.MAX_STEPS] = steps.coerceIn(1, 5) }
    }
}
