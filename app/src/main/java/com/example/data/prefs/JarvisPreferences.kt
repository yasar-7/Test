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
    AUTO("Auto-Detect", "gemini-3.5-flash-lite", ""),
    GEMINI("Gemini", "gemini-3.5-flash-lite", "https://generativelanguage.googleapis.com/v1beta"),
    OPENAI("OpenAI", "gpt-4o-mini", "https://api.openai.com/v1"),
    GROQ("Groq", "llama-3.3-70b-versatile", "https://api.groq.com/openai/v1"),
    OPENROUTER("OpenRouter", "google/gemini-3.5-flash-lite", "https://openrouter.ai/api/v1"),
    ANTHROPIC("Anthropic", "claude-3-5-haiku-latest", "https://api.anthropic.com/v1"),
    CUSTOM("Custom URL", "", "https://api.openai.com/v1");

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
    val maxStepsPerCommand: Int = 15,
    val aiProvider: AiProvider = AiProvider.AUTO,
    val customGeminiApiKey: String = "",
    val customModelId: String = "",
    val customBaseUrl: String = "",
    val offlineFirstMode: Boolean = true,
    val offlineOnlyMode: Boolean = false,
    val confirmSensitiveActions: Boolean = true,
    val skipConfirmForTrusted: Boolean = true,
    val localLlmModelPath: String = "",
    val localLlmPresetId: String = "qwen3_0_6b",
    val useLocalLlmFallback: Boolean = true,
    val onboardingDismissed: Boolean = false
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
        val CONFIRM_SENSITIVE = booleanPreferencesKey("confirm_sensitive_actions")
        val SKIP_CONFIRM_TRUSTED = booleanPreferencesKey("skip_confirm_trusted")
        val LOCAL_LLM_MODEL_PATH = stringPreferencesKey("local_llm_model_path")
        val LOCAL_LLM_PRESET_ID = stringPreferencesKey("local_llm_preset_id")
        val USE_LOCAL_LLM_FALLBACK = booleanPreferencesKey("use_local_llm_fallback")
        val ONBOARDING_DISMISSED = booleanPreferencesKey("onboarding_dismissed")
    }

    val settings: Flow<JarvisSettings> = context.jarvisDataStore.data.map { prefs ->
        JarvisSettings(
            listeningMode = ListeningMode.fromName(prefs[Keys.LISTENING_MODE]),
            wakeSensitivity = prefs[Keys.WAKE_SENSITIVITY] ?: 0.65f,
            preferOfflineSpeech = prefs[Keys.PREFER_OFFLINE_SPEECH] ?: false,
            speakResponses = prefs[Keys.SPEAK_RESPONSES] ?: true,
            ttsRate = prefs[Keys.TTS_RATE] ?: 1.05f,
            maxStepsPerCommand = (prefs[Keys.MAX_STEPS] ?: 15).coerceIn(1, 15),
            aiProvider = AiProvider.fromName(prefs[Keys.AI_PROVIDER]),
            customGeminiApiKey = prefs[Keys.CUSTOM_API_KEY] ?: "",
            customModelId = sanitizeRetiredModel(prefs[Keys.CUSTOM_MODEL_ID] ?: ""),
            customBaseUrl = prefs[Keys.CUSTOM_BASE_URL] ?: "",
            offlineFirstMode = prefs[Keys.OFFLINE_FIRST_MODE] ?: true,
            offlineOnlyMode = prefs[Keys.OFFLINE_ONLY_MODE] ?: false,
            confirmSensitiveActions = prefs[Keys.CONFIRM_SENSITIVE] ?: true,
            skipConfirmForTrusted = prefs[Keys.SKIP_CONFIRM_TRUSTED] ?: true,
            localLlmModelPath = prefs[Keys.LOCAL_LLM_MODEL_PATH] ?: "",
            localLlmPresetId = prefs[Keys.LOCAL_LLM_PRESET_ID] ?: "qwen3_0_6b",
            useLocalLlmFallback = prefs[Keys.USE_LOCAL_LLM_FALLBACK] ?: true,
            onboardingDismissed = prefs[Keys.ONBOARDING_DISMISSED] ?: false
        )
    }

    private fun sanitizeRetiredModel(modelId: String): String {
        val cleaned = modelId.trim()
        return if (cleaned.contains("gemini-2.", ignoreCase = true) ||
            cleaned.contains("gemini-1.", ignoreCase = true) ||
            cleaned.contains("gemini-3.8", ignoreCase = true)
        ) {
            "gemini-3.5-flash-lite"
        } else {
            cleaned
        }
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
        context.jarvisDataStore.edit { it[Keys.MAX_STEPS] = steps.coerceIn(1, 15) }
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
            it[Keys.CUSTOM_MODEL_ID] = sanitizeRetiredModel(modelId)
            it[Keys.CUSTOM_BASE_URL] = baseUrl.trim()
        }
    }

    suspend fun setAiProvider(provider: AiProvider) {
        context.jarvisDataStore.edit { it[Keys.AI_PROVIDER] = provider.name }
    }

    suspend fun clearLegacyApiKey() {
        context.jarvisDataStore.edit {
            it[Keys.CUSTOM_API_KEY] = ""
        }
    }

    suspend fun setOfflineFirstMode(enabled: Boolean) {
        context.jarvisDataStore.edit { it[Keys.OFFLINE_FIRST_MODE] = enabled }
    }

    suspend fun setOfflineOnlyMode(enabled: Boolean) {
        context.jarvisDataStore.edit { it[Keys.OFFLINE_ONLY_MODE] = enabled }
    }

    suspend fun setConfirmSensitiveActions(enabled: Boolean) {
        context.jarvisDataStore.edit { it[Keys.CONFIRM_SENSITIVE] = enabled }
    }

    suspend fun setSkipConfirmForTrusted(enabled: Boolean) {
        context.jarvisDataStore.edit { it[Keys.SKIP_CONFIRM_TRUSTED] = enabled }
    }

    suspend fun setLocalLlmModel(path: String, presetId: String) {
        context.jarvisDataStore.edit {
            it[Keys.LOCAL_LLM_MODEL_PATH] = path.trim()
            it[Keys.LOCAL_LLM_PRESET_ID] = presetId
        }
    }

    suspend fun setUseLocalLlmFallback(enabled: Boolean) {
        context.jarvisDataStore.edit { it[Keys.USE_LOCAL_LLM_FALLBACK] = enabled }
    }

    suspend fun setOnboardingDismissed(dismissed: Boolean) {
        context.jarvisDataStore.edit { it[Keys.ONBOARDING_DISMISSED] = dismissed }
    }
}
