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

enum class KeyTier(val label: String) {
    FREE("FREE"),
    PAID("PAID"),
    UNKNOWN("UNKNOWN");

    companion object {
        fun fromName(name: String?): KeyTier {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: UNKNOWN
        }
    }
}

enum class AuthStyle(val label: String) {
    BEARER("Bearer"),
    X_GOOG_API_KEY("x-goog-api-key"),
    ANTHROPIC_X_API_KEY("x-api-key");

    companion object {
        fun fromName(name: String?): AuthStyle {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: BEARER
        }
    }
}

enum class AiProvider(
    val label: String,
    val defaultModel: String,
    val defaultBaseUrl: String,
    val keyPrefixes: List<String>,
    val defaultTier: KeyTier,
    val defaultAuthStyle: AuthStyle
) {
    AUTO(
        label = "Auto-Detect",
        defaultModel = "",
        defaultBaseUrl = "",
        keyPrefixes = emptyList(),
        defaultTier = KeyTier.UNKNOWN,
        defaultAuthStyle = AuthStyle.BEARER
    ),
    GEMINI(
        label = "Google Gemini",
        defaultModel = "gemini-3.5-flash-lite",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        keyPrefixes = listOf("AIza", "AQ."),
        defaultTier = KeyTier.FREE,
        defaultAuthStyle = AuthStyle.X_GOOG_API_KEY
    ),
    OPENROUTER(
        label = "OpenRouter",
        defaultModel = "",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        keyPrefixes = listOf("sk-or-"),
        defaultTier = KeyTier.FREE,
        defaultAuthStyle = AuthStyle.BEARER
    ),
    GROQ(
        label = "Groq",
        defaultModel = "",
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        keyPrefixes = listOf("gsk_"),
        defaultTier = KeyTier.FREE,
        defaultAuthStyle = AuthStyle.BEARER
    ),
    CEREBRAS(
        label = "Cerebras",
        defaultModel = "",
        defaultBaseUrl = "https://api.cerebras.ai/v1",
        keyPrefixes = listOf("csk-"),
        defaultTier = KeyTier.FREE,
        defaultAuthStyle = AuthStyle.BEARER
    ),
    MISTRAL(
        label = "Mistral",
        defaultModel = "",
        defaultBaseUrl = "https://api.mistral.ai/v1",
        keyPrefixes = emptyList(),
        defaultTier = KeyTier.FREE,
        defaultAuthStyle = AuthStyle.BEARER
    ),
    NVIDIA_NIM(
        label = "NVIDIA NIM",
        defaultModel = "",
        defaultBaseUrl = "https://integrate.api.nvidia.com/v1",
        keyPrefixes = listOf("nvapi-"),
        defaultTier = KeyTier.FREE,
        defaultAuthStyle = AuthStyle.BEARER
    ),
    HUGGING_FACE(
        label = "Hugging Face",
        defaultModel = "",
        defaultBaseUrl = "https://router.huggingface.co/v1",
        keyPrefixes = listOf("hf_"),
        defaultTier = KeyTier.FREE,
        defaultAuthStyle = AuthStyle.BEARER
    ),
    GITHUB_MODELS(
        label = "GitHub Models",
        defaultModel = "",
        defaultBaseUrl = "https://models.inference.ai.azure.com",
        keyPrefixes = listOf("ghp_", "github_pat_"),
        defaultTier = KeyTier.FREE,
        defaultAuthStyle = AuthStyle.BEARER
    ),
    OPENAI(
        label = "OpenAI",
        defaultModel = "",
        defaultBaseUrl = "https://api.openai.com/v1",
        keyPrefixes = listOf("sk-"),
        defaultTier = KeyTier.PAID,
        defaultAuthStyle = AuthStyle.BEARER
    ),
    ANTHROPIC(
        label = "Anthropic",
        defaultModel = "",
        defaultBaseUrl = "https://api.anthropic.com/v1",
        keyPrefixes = listOf("sk-ant-"),
        defaultTier = KeyTier.PAID,
        defaultAuthStyle = AuthStyle.ANTHROPIC_X_API_KEY
    ),
    CUSTOM(
        label = "Custom Endpoint",
        defaultModel = "",
        defaultBaseUrl = "",
        keyPrefixes = emptyList(),
        defaultTier = KeyTier.UNKNOWN,
        defaultAuthStyle = AuthStyle.BEARER
    );

    companion object {
        fun fromName(name: String?): AiProvider {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: AUTO
        }

        /**
         * All FREE preset providers usable for probing when an unknown-prefix key is entered.
         */
        fun freePresetProbeOrder(): List<AiProvider> = listOf(
            GEMINI,
            OPENROUTER,
            GROQ,
            CEREBRAS,
            MISTRAL,
            NVIDIA_NIM,
            HUGGING_FACE,
            GITHUB_MODELS
        )
    }
}

enum class VoiceLanguageMode(
    val label: String,
    val primaryTag: String
) {
    AUTO("Auto (EN / Tanglish / TA)", "en-IN"),
    TANGLISH("Tanglish (TA + EN)", "en-IN"),
    ENGLISH("English (India)", "en-IN"),
    TAMIL("Tamil (தமிழ்)", "ta-IN"),
    HINDI("Hindi (हिन्दी)", "hi-IN");

    companion object {
        fun fromName(name: String?): VoiceLanguageMode {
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
    val onboardingDismissed: Boolean = false,
    val allowPaidApis: Boolean = false,
    val dailyCallCap: Int = 150,
    val dailyPaidCallCap: Int = 25,
    val dailyPaidSpendLimitUsd: Float = 1.0f,
    val paidWarningConfirmed: Boolean = false,
    val unknownPrefixNoticeAccepted: Boolean = false,
    val raceModeEnabled: Boolean = false,
    val limitProofModeEnabled: Boolean = true,
    val defaultFreeRpmLimit: Int = 5,
    val defaultFreeRpdLimit: Int = 100,
    val defaultFreeTpmLimit: Int = 12_000,
    val quotaCutoffRatio: Float = 0.80f,
    val skipAskStrongMatch: Boolean = true,
    val voiceLanguageMode: VoiceLanguageMode = VoiceLanguageMode.AUTO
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
        val ALLOW_PAID_APIS = booleanPreferencesKey("allow_paid_apis")
        val DAILY_CALL_CAP = intPreferencesKey("daily_call_cap")
        val DAILY_PAID_CALL_CAP = intPreferencesKey("daily_paid_call_cap")
        val DAILY_PAID_SPEND_LIMIT = floatPreferencesKey("daily_paid_spend_limit_usd")
        val PAID_WARNING_CONFIRMED = booleanPreferencesKey("paid_warning_confirmed")
        val UNKNOWN_PREFIX_NOTICE_ACCEPTED = booleanPreferencesKey("unknown_prefix_notice_accepted")
        val RACE_MODE_ENABLED = booleanPreferencesKey("race_mode_enabled")
        val LIMIT_PROOF_MODE_ENABLED = booleanPreferencesKey("limit_proof_mode_enabled")
        val DEFAULT_FREE_RPM_LIMIT = intPreferencesKey("default_free_rpm_limit")
        val DEFAULT_FREE_RPD_LIMIT = intPreferencesKey("default_free_rpd_limit")
        val DEFAULT_FREE_TPM_LIMIT = intPreferencesKey("default_free_tpm_limit")
        val QUOTA_CUTOFF_RATIO = floatPreferencesKey("quota_cutoff_ratio")
        val SKIP_ASK_STRONG_MATCH = booleanPreferencesKey("skip_ask_strong_match")
        val VOICE_LANGUAGE_MODE = stringPreferencesKey("voice_language_mode")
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
            onboardingDismissed = prefs[Keys.ONBOARDING_DISMISSED] ?: false,
            allowPaidApis = prefs[Keys.ALLOW_PAID_APIS] ?: false,
            dailyCallCap = (prefs[Keys.DAILY_CALL_CAP] ?: 150).coerceIn(5, 2000),
            dailyPaidCallCap = (prefs[Keys.DAILY_PAID_CALL_CAP] ?: 25).coerceIn(1, 500),
            dailyPaidSpendLimitUsd = (prefs[Keys.DAILY_PAID_SPEND_LIMIT] ?: 1.0f).coerceIn(0.1f, 100f),
            paidWarningConfirmed = prefs[Keys.PAID_WARNING_CONFIRMED] ?: false,
            unknownPrefixNoticeAccepted = prefs[Keys.UNKNOWN_PREFIX_NOTICE_ACCEPTED] ?: false,
            raceModeEnabled = false,
            limitProofModeEnabled = prefs[Keys.LIMIT_PROOF_MODE_ENABLED] ?: true,
            defaultFreeRpmLimit = (prefs[Keys.DEFAULT_FREE_RPM_LIMIT] ?: 5).coerceIn(1, 60),
            defaultFreeRpdLimit = (prefs[Keys.DEFAULT_FREE_RPD_LIMIT] ?: 100).coerceIn(5, 5000),
            defaultFreeTpmLimit = (prefs[Keys.DEFAULT_FREE_TPM_LIMIT] ?: 12_000).coerceIn(1000, 200_000),
            quotaCutoffRatio = (prefs[Keys.QUOTA_CUTOFF_RATIO] ?: 0.80f).coerceIn(0.50f, 1.0f),
            skipAskStrongMatch = prefs[Keys.SKIP_ASK_STRONG_MATCH] ?: true,
            voiceLanguageMode = VoiceLanguageMode.fromName(prefs[Keys.VOICE_LANGUAGE_MODE])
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

    suspend fun clearLegacyApiKey() {
        context.jarvisDataStore.edit { it[Keys.CUSTOM_API_KEY] = "" }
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

    suspend fun setAllowPaidApis(enabled: Boolean) {
        context.jarvisDataStore.edit { it[Keys.ALLOW_PAID_APIS] = enabled }
    }

    suspend fun setDailyCallCap(cap: Int) {
        context.jarvisDataStore.edit { it[Keys.DAILY_CALL_CAP] = cap.coerceIn(5, 2000) }
    }

    suspend fun setDailyPaidCallCap(cap: Int) {
        context.jarvisDataStore.edit { it[Keys.DAILY_PAID_CALL_CAP] = cap.coerceIn(1, 500) }
    }

    suspend fun setDailyPaidSpendLimitUsd(limitUsd: Float) {
        context.jarvisDataStore.edit { it[Keys.DAILY_PAID_SPEND_LIMIT] = limitUsd.coerceIn(0.1f, 100f) }
    }

    suspend fun setPaidWarningConfirmed(confirmed: Boolean) {
        context.jarvisDataStore.edit { it[Keys.PAID_WARNING_CONFIRMED] = confirmed }
    }

    suspend fun setUnknownPrefixNoticeAccepted(accepted: Boolean) {
        context.jarvisDataStore.edit { it[Keys.UNKNOWN_PREFIX_NOTICE_ACCEPTED] = accepted }
    }

    suspend fun setRaceModeEnabled(enabled: Boolean) {
        context.jarvisDataStore.edit { it[Keys.RACE_MODE_ENABLED] = false }
    }

    suspend fun setLimitProofModeEnabled(enabled: Boolean) {
        context.jarvisDataStore.edit { it[Keys.LIMIT_PROOF_MODE_ENABLED] = enabled }
    }

    suspend fun setDefaultFreeRpmLimit(limit: Int) {
        context.jarvisDataStore.edit { it[Keys.DEFAULT_FREE_RPM_LIMIT] = limit.coerceIn(1, 60) }
    }

    suspend fun setDefaultFreeRpdLimit(limit: Int) {
        context.jarvisDataStore.edit { it[Keys.DEFAULT_FREE_RPD_LIMIT] = limit.coerceIn(5, 5000) }
    }

    suspend fun setDefaultFreeTpmLimit(limit: Int) {
        context.jarvisDataStore.edit { it[Keys.DEFAULT_FREE_TPM_LIMIT] = limit.coerceIn(1000, 200_000) }
    }

    suspend fun setSkipAskStrongMatch(enabled: Boolean) {
        context.jarvisDataStore.edit { it[Keys.SKIP_ASK_STRONG_MATCH] = enabled }
    }

    suspend fun setVoiceLanguageMode(mode: VoiceLanguageMode) {
        context.jarvisDataStore.edit { it[Keys.VOICE_LANGUAGE_MODE] = mode.name }
    }
}
