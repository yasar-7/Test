package com.example.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.jarvisDataStore: DataStore<Preferences> by preferencesDataStore(name = "jarvis_settings")

enum class ListeningMode(
    val title: String,
    val subtitle: String
) {
    ECO("Eco", "Low-end phones • Minimal RAM/battery, listens on speech onset"),
    BALANCED("Balanced", "Sharp screen-off listening • Wake-locked adaptive speech capture"),
    PRO("Pro", "Ultra-sharp continuous listening • Instant partial wake, max accuracy");

    companion object {
        fun fromName(name: String?): ListeningMode {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: BALANCED
        }
    }
}

enum class AiProvider(
    val label: String,
    val defaultModel: String,
    val defaultBaseUrl: String
) {
    AUTO("Auto-Detect", "auto", ""),
    GEMINI("Gemini", "gemini-2.5-flash", "https://generativelanguage.googleapis.com/v1beta"),
    OPENAI("OpenAI", "gpt-4o-mini", "https://api.openai.com/v1"),
    GROQ("Groq", "llama-3.3-70b-versatile", "https://api.groq.com/openai/v1"),
    OPENROUTER("OpenRouter", "google/gemini-2.5-flash", "https://openrouter.ai/api/v1"),
    ANTHROPIC("Claude", "claude-3-5-haiku-latest", "https://api.anthropic.com/v1"),
    CUSTOM("Custom URL", "gpt-4o-mini", "https://api.openai.com/v1");

    companion object {
        fun fromName(name: String?): AiProvider {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: AUTO
        }
    }
}

data class JarvisSettings(
    val listeningMode: ListeningMode = ListeningMode.BALANCED,
    val wakeSensitivity: Float = 0.65f,
    val preferOfflineSpeech: Boolean = false,
    val speakResponses: Boolean = true,
    val ttsRate: Float = 1.05f,
    val maxStepsPerCommand: Int = 5,
    val aiProvider: AiProvider = AiProvider.AUTO,
    val customGeminiApiKey: String = "",
    val customModelId: String = "",
    val customBaseUrl: String = "",
    val offlineFirstMode: Boolean = true,
    val offlineOnlyMode: Boolean = false
)

class JarvisPreferencesRepository(private val context: Context) {
    private object Keys {
        val LISTENING_MODE = stringPreferencesKey("listening_mode")
        val WAKE_SENSITIVITY = floatPreferencesKey("wake_sensitivity")
        val PREFER_OFFLINE_SPEECH = booleanPreferencesKey("prefer_offline_speech")
        val SPEAK_RESPONSES = booleanPreferencesKey("speak_responses")
        val TTS_RATE = floatPreferencesKey("tts_rate")
        val MAX_STEPS = intPreferencesKey("max_steps")
        val AI_PROVIDER = stringPreferencesKey("ai_provider")
        val CUSTOM_API_KEY = stringPreferencesKey("custom_gemini_api_key")
        val CUSTOM_MODEL_ID = stringPreferencesKey("custom_model_id")
        val CUSTOM_BASE_URL = stringPreferencesKey("custom_base_url")
        val OFFLINE_FIRST_MODE = booleanPreferencesKey("offline_first_mode")
        val OFFLINE_ONLY_MODE = booleanPreferencesKey("offline_only_mode")
    }

    val settings: Flow<JarvisSettings> = context.jarvisDataStore.data.map { prefs ->
        JarvisSettings(
            listeningMode = ListeningMode.fromName(prefs[Keys.LISTENING_MODE]),
            wakeSensitivity = prefs[Keys.WAKE_SENSITIVITY] ?: 0.65f,
            preferOfflineSpeech = prefs[Keys.PREFER_OFFLINE_SPEECH] ?: false,
            speakResponses = prefs[Keys.SPEAK_RESPONSES] ?: true,
            ttsRate = prefs[Keys.TTS_RATE] ?: 1.05f,
            maxStepsPerCommand = (prefs[Keys.MAX_STEPS] ?: 5).coerceIn(1, 8),
            aiProvider = AiProvider.fromName(prefs[Keys.AI_PROVIDER]),
            customGeminiApiKey = prefs[Keys.CUSTOM_API_KEY] ?: "",
            customModelId = prefs[Keys.CUSTOM_MODEL_ID] ?: "",
            customBaseUrl = prefs[Keys.CUSTOM_BASE_URL] ?: "",
            offlineFirstMode = prefs[Keys.OFFLINE_FIRST_MODE] ?: true,
            offlineOnlyMode = prefs[Keys.OFFLINE_ONLY_MODE] ?: false
        )
    }

    suspend fun setListeningMode(mode: ListeningMode) {
        context.jarvisDataStore.edit { it[Keys.LISTENING_MODE] = mode.name }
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
        context.jarvisDataStore.edit { it[Keys.MAX_STEPS] = steps.coerceIn(1, 8) }
    }

    suspend fun setAiConfig(
        provider: AiProvider,
        apiKey: String,
        modelId: String,
        baseUrl: String
    ) {
        context.jarvisDataStore.edit {
            it[Keys.AI_PROVIDER] = provider.name
            it[Keys.CUSTOM_API_KEY] = apiKey.trim()
            it[Keys.CUSTOM_MODEL_ID] = modelId.trim()
            it[Keys.CUSTOM_BASE_URL] = baseUrl.trim()
        }
    }

    suspend fun setAiProvider(provider: AiProvider) {
        context.jarvisDataStore.edit { it[Keys.AI_PROVIDER] = provider.name }
    }

    suspend fun setCustomGeminiApiKey(apiKey: String) {
        context.jarvisDataStore.edit { it[Keys.CUSTOM_API_KEY] = apiKey.trim() }
    }

    suspend fun setCustomModelId(modelId: String) {
        context.jarvisDataStore.edit { it[Keys.CUSTOM_MODEL_ID] = modelId.trim() }
    }

    suspend fun setCustomBaseUrl(baseUrl: String) {
        context.jarvisDataStore.edit { it[Keys.CUSTOM_BASE_URL] = baseUrl.trim() }
    }

    suspend fun setOfflineFirstMode(enabled: Boolean) {
        context.jarvisDataStore.edit { it[Keys.OFFLINE_FIRST_MODE] = enabled }
    }

    suspend fun setOfflineOnlyMode(enabled: Boolean) {
        context.jarvisDataStore.edit { it[Keys.OFFLINE_ONLY_MODE] = enabled }
    }
}
