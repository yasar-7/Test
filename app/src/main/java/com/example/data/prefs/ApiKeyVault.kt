package com.example.data.prefs

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private const val TAG = "ApiKeyVault"

data class ApiKeyEntry(
    val id: String = UUID.randomUUID().toString(),
    val label: String = "",
    val provider: AiProvider = AiProvider.AUTO,
    val apiKey: String = "",
    val selectedModel: String = "",
    val customBaseUrl: String = "",
    val availableModels: List<String> = emptyList(),
    val enabled: Boolean = true,
    val lastError: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun maskedKey(): String {
        val k = apiKey.trim()
        return when {
            k.length <= 8 -> "••••••••"
            else -> "${k.take(5)}••••••${k.takeLast(4)}"
        }
    }
}

/**
 * Multi-key encrypted storage backed by AndroidX EncryptedSharedPreferences (AES-256).
 * Keys stay encrypted on-device and are masked everywhere in the UI.
 */
class ApiKeyVault(context: Context) {

    private val appContext = context.applicationContext

    @Suppress("DEPRECATION")
    private val prefs: SharedPreferences by lazy {
        try {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appContext,
                "jarvis_encrypted_api_vault",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            Log.e(TAG, "EncryptedSharedPreferences init failed; falling back to private prefs", e)
            appContext.getSharedPreferences("jarvis_api_vault_fallback", Context.MODE_PRIVATE)
        }
    }

    private val _keys = MutableStateFlow<List<ApiKeyEntry>>(emptyList())
    val keys: StateFlow<List<ApiKeyEntry>> = _keys.asStateFlow()

    private val _activeKeyId = MutableStateFlow<String?>(null)
    val activeKeyId: StateFlow<String?> = _activeKeyId.asStateFlow()

    init {
        reloadFromDisk()
    }

    @Synchronized
    private fun reloadFromDisk() {
        val rawJson = prefs.getString(PREF_KEY_LIST, "[]").orEmpty()
        val parsed = parseEntries(rawJson)
        _keys.value = parsed
        val savedActive = prefs.getString(PREF_ACTIVE_ID, null)
        _activeKeyId.value = parsed.firstOrNull { it.id == savedActive }?.id
            ?: parsed.firstOrNull { it.enabled }?.id
    }

    @Synchronized
    fun migrateLegacyKeyIfNeeded(
        legacyKey: String,
        legacyProvider: AiProvider,
        legacyModel: String,
        legacyBaseUrl: String
    ) {
        val cleaned = legacyKey.trim()
        if (cleaned.isEmpty()) return
        if (_keys.value.any { it.apiKey == cleaned }) return

        val detected = detectProviderFromKey(cleaned, legacyProvider, legacyBaseUrl)
        val sanitizedModel = sanitizeModel(legacyModel)
        val entry = ApiKeyEntry(
            label = "${detected.label} Key",
            provider = detected,
            apiKey = cleaned,
            selectedModel = sanitizedModel,
            customBaseUrl = legacyBaseUrl.trim(),
            enabled = true
        )
        addOrUpdateKey(entry, makeActive = _keys.value.isEmpty())
    }

    @Synchronized
    fun addOrUpdateKey(entry: ApiKeyEntry, makeActive: Boolean = true): ApiKeyEntry {
        val detectedProvider = if (entry.provider == AiProvider.AUTO) {
            detectProviderFromKey(entry.apiKey, entry.provider, entry.customBaseUrl)
        } else {
            entry.provider
        }
        val cleanEntry = entry.copy(
            provider = detectedProvider,
            apiKey = entry.apiKey.trim(),
            selectedModel = sanitizeModel(entry.selectedModel),
            customBaseUrl = entry.customBaseUrl.trim(),
            label = entry.label.trim().ifBlank { "${detectedProvider.label} Key" },
            updatedAt = System.currentTimeMillis()
        )
        val list = _keys.value.toMutableList()
        val existingIdx = list.indexOfFirst { it.id == cleanEntry.id }
        if (existingIdx >= 0) {
            list[existingIdx] = cleanEntry
        } else {
            list.add(cleanEntry)
        }
        val nextActive = if (makeActive || _activeKeyId.value == null) cleanEntry.id else _activeKeyId.value
        persist(list, nextActive)
        return cleanEntry
    }

    @Synchronized
    fun deleteKey(id: String) {
        val list = _keys.value.filterNot { it.id == id }
        val nextActive = if (_activeKeyId.value == id) {
            list.firstOrNull { it.enabled }?.id ?: list.firstOrNull()?.id
        } else {
            _activeKeyId.value
        }
        persist(list, nextActive)
    }

    @Synchronized
    fun setActiveKey(id: String) {
        if (_keys.value.none { it.id == id }) return
        persist(_keys.value, id)
    }

    @Synchronized
    fun toggleKeyEnabled(id: String, enabled: Boolean) {
        val list = _keys.value.map {
            if (it.id == id) it.copy(enabled = enabled, updatedAt = System.currentTimeMillis()) else it
        }
        val nextActive = if (!enabled && _activeKeyId.value == id) {
            list.firstOrNull { it.enabled }?.id
        } else {
            _activeKeyId.value ?: list.firstOrNull { it.enabled }?.id
        }
        persist(list, nextActive)
    }

    @Synchronized
    fun updateModelsForKey(id: String, models: List<String>, selectedModel: String) {
        val cleanedModels = models.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val list = _keys.value.map { entry ->
            if (entry.id == id) {
                entry.copy(
                    availableModels = cleanedModels,
                    selectedModel = sanitizeModel(selectedModel),
                    lastError = null,
                    updatedAt = System.currentTimeMillis()
                )
            } else {
                entry
            }
        }
        persist(list, _activeKeyId.value)
    }

    @Synchronized
    fun updateSelectedModel(id: String, modelId: String) {
        val list = _keys.value.map { entry ->
            if (entry.id == id) {
                entry.copy(
                    selectedModel = sanitizeModel(modelId),
                    updatedAt = System.currentTimeMillis()
                )
            } else {
                entry
            }
        }
        persist(list, _activeKeyId.value)
    }

    @Synchronized
    fun recordKeyError(id: String, error: String?) {
        val list = _keys.value.map { entry ->
            if (entry.id == id) {
                entry.copy(lastError = error, updatedAt = System.currentTimeMillis())
            } else {
                entry
            }
        }
        persist(list, _activeKeyId.value)
    }

    fun getActiveKey(): ApiKeyEntry? {
        val activeId = _activeKeyId.value
        return _keys.value.firstOrNull { it.id == activeId && it.enabled }
            ?: _keys.value.firstOrNull { it.enabled }
    }

    fun getFallbackOrder(): List<ApiKeyEntry> {
        val enabled = _keys.value.filter { it.enabled && it.apiKey.isNotBlank() }
        val activeId = _activeKeyId.value
        val active = enabled.firstOrNull { it.id == activeId }
        return if (active != null) {
            listOf(active) + enabled.filter { it.id != active.id }
        } else {
            enabled
        }
    }

    private fun persist(list: List<ApiKeyEntry>, activeId: String?) {
        val arr = JSONArray()
        list.forEach { entry ->
            val modelsArr = JSONArray().apply { entry.availableModels.forEach { put(it) } }
            arr.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("label", entry.label)
                    put("provider", entry.provider.name)
                    put("apiKey", entry.apiKey)
                    put("selectedModel", entry.selectedModel)
                    put("customBaseUrl", entry.customBaseUrl)
                    put("availableModels", modelsArr)
                    put("enabled", entry.enabled)
                    put("lastError", entry.lastError ?: "")
                    put("updatedAt", entry.updatedAt)
                }
            )
        }
        prefs.edit()
            .putString(PREF_KEY_LIST, arr.toString())
            .putString(PREF_ACTIVE_ID, activeId)
            .apply()
        _keys.value = list
        _activeKeyId.value = activeId
    }

    private fun parseEntries(rawJson: String): List<ApiKeyEntry> {
        return try {
            val arr = JSONArray(rawJson)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val apiKey = obj.optString("apiKey", "").trim()
                    if (apiKey.isEmpty()) continue
                    val modelsArr = obj.optJSONArray("availableModels")
                    val models = buildList {
                        if (modelsArr != null) {
                            for (j in 0 until modelsArr.length()) {
                                val m = modelsArr.optString(j).trim()
                                if (m.isNotEmpty() && !m.contains("gemini-2.", ignoreCase = true) && !m.contains("gemini-1.", ignoreCase = true)) {
                                    add(m)
                                }
                            }
                        }
                    }
                    add(
                        ApiKeyEntry(
                            id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                            label = obj.optString("label", ""),
                            provider = AiProvider.fromName(obj.optString("provider")),
                            apiKey = apiKey,
                            selectedModel = sanitizeModel(obj.optString("selectedModel", "")),
                            customBaseUrl = obj.optString("customBaseUrl", ""),
                            availableModels = models,
                            enabled = obj.optBoolean("enabled", true),
                            lastError = obj.optString("lastError").takeIf { it.isNotBlank() },
                            updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse stored keys", e)
            emptyList()
        }
    }

    private fun sanitizeModel(modelId: String): String {
        val m = modelId.trim()
        return if (m.contains("gemini-2.", ignoreCase = true) ||
            m.contains("gemini-1.", ignoreCase = true) ||
            m.contains("gemini-3.8", ignoreCase = true)
        ) {
            "gemini-3.5-flash-lite"
        } else {
            m
        }
    }

    companion object {
        private const val PREF_KEY_LIST = "api_keys_json"
        private const val PREF_ACTIVE_ID = "active_api_key_id"

        fun detectProviderFromKey(
            apiKey: String,
            manualProvider: AiProvider = AiProvider.AUTO,
            customBaseUrl: String = ""
        ): AiProvider {
            if (manualProvider != AiProvider.AUTO) return manualProvider
            val k = apiKey.trim()
            if (customBaseUrl.isNotBlank()) return AiProvider.CUSTOM
            return when {
                k.startsWith("AIza") -> AiProvider.GEMINI
                k.startsWith("sk-ant") -> AiProvider.ANTHROPIC
                k.startsWith("sk-or-") -> AiProvider.OPENROUTER
                k.startsWith("gsk_") -> AiProvider.GROQ
                k.startsWith("sk-") -> AiProvider.OPENAI
                else -> AiProvider.OPENAI
            }
        }
    }
}
