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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private const val TAG = "ApiKeyVault"

data class ModelCapabilities(
    val supportsVision: Boolean = false,
    val supportsJsonMode: Boolean = false,
    val detectedAt: Long = System.currentTimeMillis()
)

data class ApiKeyEntry(
    val id: String = UUID.randomUUID().toString(),
    val label: String = "",
    val provider: AiProvider = AiProvider.CUSTOM,
    val apiKey: String = "",
    val selectedModel: String = "",
    val customBaseUrl: String = "",
    val authStyle: AuthStyle = provider.defaultAuthStyle,
    val tier: KeyTier = provider.defaultTier,
    val priority: Int = 10,
    val availableModels: List<String> = emptyList(),
    val modelCapabilities: Map<String, ModelCapabilities> = emptyMap(),
    val enabled: Boolean = true,
    val needsBilling: Boolean = false,
    val cooldownUntilMs: Long = 0L,
    val todayUsageDate: String = "",
    val todayUsageCount: Int = 0,
    val lastError: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun maskedKey(): String = maskSecretKey(apiKey)

    fun isCoolingDown(nowMs: Long = System.currentTimeMillis()): Boolean = cooldownUntilMs > nowMs

    fun usageForToday(today: String = currentDayStamp()): Int {
        return if (todayUsageDate == today) todayUsageCount else 0
    }

    fun resolvedBaseUrl(): String {
        val custom = customBaseUrl.trim().trimEnd('/')
        if (custom.isNotEmpty()) return custom
        return provider.defaultBaseUrl.trimEnd('/')
    }

    companion object {
        fun maskSecretKey(secret: String): String {
            val k = secret.trim()
            return if (k.length <= 8) "••••••••" else "${k.take(5)}••••••${k.takeLast(4)}"
        }

        fun currentDayStamp(): String =
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }
}

/**
 * Multi-key AES-256 EncryptedSharedPreferences vault supporting:
 * - Strict key-prefix provider detection (never defaults unknown prefixes to OpenAI)
 * - Per-key tier (FREE / PAID / UNKNOWN), priority, auth style, base URL, cooldown, and billing status
 * - Cached per-model Vision & JSON capability flags
 * - Daily call counters for Cost Guard enforcement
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

        val matched = matchPrefixPreset(cleaned)
        val provider = when {
            matched != null -> matched
            legacyBaseUrl.isNotBlank() -> AiProvider.CUSTOM
            legacyProvider != AiProvider.AUTO -> legacyProvider
            else -> AiProvider.CUSTOM
        }
        val baseUrl = legacyBaseUrl.trim().ifBlank { provider.defaultBaseUrl }
        val nextPriority = (_keys.value.maxOfOrNull { it.priority } ?: 0) + 1
        addOrUpdateKey(
            ApiKeyEntry(
                label = "${provider.label} Key",
                provider = provider,
                apiKey = cleaned,
                selectedModel = sanitizeModel(legacyModel),
                customBaseUrl = baseUrl,
                authStyle = provider.defaultAuthStyle,
                tier = provider.defaultTier,
                priority = nextPriority,
                enabled = true
            ),
            makeActive = _keys.value.isEmpty()
        )
    }

    @Synchronized
    fun addOrUpdateKey(entry: ApiKeyEntry, makeActive: Boolean = false): ApiKeyEntry {
        val existing = _keys.value.firstOrNull { it.id == entry.id }
        val matchedPrefix = matchPrefixPreset(entry.apiKey)
        val finalProvider = when {
            entry.provider == AiProvider.AUTO && matchedPrefix != null -> matchedPrefix
            entry.provider == AiProvider.AUTO && entry.customBaseUrl.isNotBlank() -> AiProvider.CUSTOM
            entry.provider == AiProvider.AUTO -> AiProvider.CUSTOM
            else -> entry.provider
        }
        val finalBaseUrl = entry.customBaseUrl.trim().ifBlank { finalProvider.defaultBaseUrl }
        val defaultPriority = existing?.priority ?: ((_keys.value.maxOfOrNull { it.priority } ?: 0) + 1)
        val finalPriority = if (entry.priority > 0) entry.priority else defaultPriority

        val cleanEntry = entry.copy(
            provider = finalProvider,
            apiKey = entry.apiKey.trim(),
            selectedModel = sanitizeModel(entry.selectedModel),
            customBaseUrl = finalBaseUrl,
            label = entry.label.trim().ifBlank { "${finalProvider.label} Key" },
            priority = finalPriority,
            needsBilling = entry.needsBilling,
            cooldownUntilMs = entry.cooldownUntilMs,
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
        persist(list.sortedBy { it.priority }, nextActive)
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
        persist(list, _activeKeyId.value)
    }

    @Synchronized
    fun updateKeyTier(id: String, tier: KeyTier) {
        val list = _keys.value.map {
            if (it.id == id) it.copy(tier = tier, updatedAt = System.currentTimeMillis()) else it
        }
        persist(list, _activeKeyId.value)
    }

    @Synchronized
    fun updateKeyPriority(id: String, priority: Int) {
        val bounded = priority.coerceIn(1, 99)
        val list = _keys.value.map {
            if (it.id == id) it.copy(priority = bounded, updatedAt = System.currentTimeMillis()) else it
        }.sortedBy { it.priority }
        persist(list, _activeKeyId.value)
    }

    @Synchronized
    fun updateModelsForKey(
        id: String,
        models: List<String>,
        selectedModel: String,
        capabilities: Map<String, ModelCapabilities> = emptyMap()
    ) {
        val cleanedModels = models.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val list = _keys.value.map { entry ->
            if (entry.id == id) {
                val mergedCaps = entry.modelCapabilities + capabilities
                entry.copy(
                    availableModels = cleanedModels,
                    selectedModel = sanitizeModel(selectedModel),
                    modelCapabilities = mergedCaps,
                    needsBilling = false,
                    cooldownUntilMs = 0L,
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
    fun updateModelCapabilities(id: String, modelId: String, caps: ModelCapabilities) {
        val list = _keys.value.map { entry ->
            if (entry.id == id) {
                entry.copy(
                    modelCapabilities = entry.modelCapabilities + (modelId to caps),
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
    fun incrementUsageToday(id: String) {
        val today = ApiKeyEntry.currentDayStamp()
        val list = _keys.value.map { entry ->
            if (entry.id == id) {
                val count = entry.usageForToday(today) + 1
                entry.copy(todayUsageDate = today, todayUsageCount = count)
            } else {
                entry
            }
        }
        persist(list, _activeKeyId.value)
    }

    @Synchronized
    fun markCooldown(id: String, cooldownDurationMs: Long, reason: String) {
        val until = System.currentTimeMillis() + cooldownDurationMs.coerceIn(5_000L, 3_600_000L)
        val list = _keys.value.map { entry ->
            if (entry.id == id) {
                entry.copy(
                    cooldownUntilMs = until,
                    lastError = reason,
                    updatedAt = System.currentTimeMillis()
                )
            } else {
                entry
            }
        }
        persist(list, _activeKeyId.value)
    }

    @Synchronized
    fun markNeedsBilling(id: String, reason: String) {
        val list = _keys.value.map { entry ->
            if (entry.id == id) {
                entry.copy(
                    needsBilling = true,
                    lastError = "Needs billing: $reason",
                    updatedAt = System.currentTimeMillis()
                )
            } else {
                entry
            }
        }
        persist(list, _activeKeyId.value)
    }

    @Synchronized
    fun clearStatusFlags(id: String) {
        val list = _keys.value.map { entry ->
            if (entry.id == id) {
                entry.copy(
                    needsBilling = false,
                    cooldownUntilMs = 0L,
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

    fun getTotalCallsToday(): Int {
        val today = ApiKeyEntry.currentDayStamp()
        return _keys.value.sumOf { it.usageForToday(today) }
    }

    fun getPaidCallsToday(): Int {
        val today = ApiKeyEntry.currentDayStamp()
        return _keys.value.filter { it.tier == KeyTier.PAID }.sumOf { it.usageForToday(today) }
    }

    /**
     * Free-First Routing Order:
     * 1. FREE keys sorted by priority (ascending), skipping cooldown, needsBilling, and daily-cap exhausted.
     * 2. UNKNOWN keys sorted by priority.
     * 3. PAID keys sorted by priority (included ONLY when allowPaidApis == true and under dailyPaidCallCap).
     */
    fun getFreeFirstRoutingOrder(
        allowPaidApis: Boolean,
        dailyCallCap: Int,
        dailyPaidCallCap: Int
    ): RoutingSelection {
        val now = System.currentTimeMillis()
        val today = ApiKeyEntry.currentDayStamp()
        val enabledKeys = _keys.value.filter { it.enabled && it.apiKey.isNotBlank() }

        val totalToday = enabledKeys.sumOf { it.usageForToday(today) }
        if (enabledKeys.isNotEmpty() && totalToday >= dailyCallCap) {
            return RoutingSelection(
                eligibleKeys = emptyList(),
                allFreeOnCooldown = false,
                blockedReason = "Daily call cap reached ($totalToday/$dailyCallCap calls today)."
            )
        }

        val freeCandidates = enabledKeys.filter { it.tier == KeyTier.FREE && !it.needsBilling }
        val eligibleFree = freeCandidates.filter { !it.isCoolingDown(now) }.sortedBy { it.priority }
        val eligibleUnknown = enabledKeys.filter {
            it.tier == KeyTier.UNKNOWN && !it.needsBilling && !it.isCoolingDown(now)
        }.sortedBy { it.priority }

        val paidToday = getPaidCallsToday()
        val eligiblePaid = if (allowPaidApis && paidToday < dailyPaidCallCap) {
            enabledKeys.filter {
                it.tier == KeyTier.PAID && !it.needsBilling && !it.isCoolingDown(now)
            }.sortedBy { it.priority }
        } else {
            emptyList()
        }

        val ordered = eligibleFree + eligibleUnknown + eligiblePaid
        val allFreeCoolingDown = freeCandidates.isNotEmpty() && eligibleFree.isEmpty()

        val reason = when {
            ordered.isNotEmpty() -> null
            allFreeCoolingDown -> "All FREE API keys are on rate-limit cooldown."
            enabledKeys.any { it.needsBilling } -> "Available keys need billing / quota top-up."
            enabledKeys.any { it.tier == KeyTier.PAID } && !allowPaidApis ->
                "Only PAID API keys configured and \"Allow paid APIs\" is OFF."
            enabledKeys.any { it.tier == KeyTier.PAID } && paidToday >= dailyPaidCallCap ->
                "Daily PAID call cap reached ($paidToday/$dailyPaidCallCap)."
            else -> null
        }

        return RoutingSelection(
            eligibleKeys = ordered,
            allFreeOnCooldown = allFreeCoolingDown,
            blockedReason = reason
        )
    }

    fun getPrimaryOrFirstEnabled(): ApiKeyEntry? {
        val activeId = _activeKeyId.value
        return _keys.value.firstOrNull { it.id == activeId && it.enabled }
            ?: _keys.value.sortedBy { it.priority }.firstOrNull { it.enabled }
    }

    private fun persist(list: List<ApiKeyEntry>, activeId: String?) {
        val arr = JSONArray()
        list.forEach { entry ->
            val modelsArr = JSONArray().apply { entry.availableModels.forEach { put(it) } }
            val capsObj = JSONObject()
            entry.modelCapabilities.forEach { (modelId, caps) ->
                capsObj.put(
                    modelId,
                    JSONObject()
                        .put("vision", caps.supportsVision)
                        .put("json", caps.supportsJsonMode)
                        .put("ts", caps.detectedAt)
                )
            }
            arr.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("label", entry.label)
                    put("provider", entry.provider.name)
                    put("apiKey", entry.apiKey)
                    put("selectedModel", entry.selectedModel)
                    put("customBaseUrl", entry.customBaseUrl)
                    put("authStyle", entry.authStyle.name)
                    put("tier", entry.tier.name)
                    put("priority", entry.priority)
                    put("availableModels", modelsArr)
                    put("modelCapabilities", capsObj)
                    put("enabled", entry.enabled)
                    put("needsBilling", entry.needsBilling)
                    put("cooldownUntilMs", entry.cooldownUntilMs)
                    put("todayUsageDate", entry.todayUsageDate)
                    put("todayUsageCount", entry.todayUsageCount)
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
                    val provider = AiProvider.fromName(obj.optString("provider"))
                    val modelsArr = obj.optJSONArray("availableModels")
                    val models = buildList {
                        if (modelsArr != null) {
                            for (j in 0 until modelsArr.length()) {
                                val m = modelsArr.optString(j).trim()
                                if (m.isNotEmpty() &&
                                    !m.contains("gemini-2.", ignoreCase = true) &&
                                    !m.contains("gemini-1.", ignoreCase = true)
                                ) {
                                    add(m)
                                }
                            }
                        }
                    }
                    val capsObj = obj.optJSONObject("modelCapabilities")
                    val capsMap = buildMap {
                        if (capsObj != null) {
                            val keys = capsObj.keys()
                            while (keys.hasNext()) {
                                val modelKey = keys.next()
                                val item = capsObj.optJSONObject(modelKey) ?: continue
                                put(
                                    modelKey,
                                    ModelCapabilities(
                                        supportsVision = item.optBoolean("vision", false),
                                        supportsJsonMode = item.optBoolean("json", false),
                                        detectedAt = item.optLong("ts", System.currentTimeMillis())
                                    )
                                )
                            }
                        }
                    }
                    val parsedTier = obj.optString("tier", "").takeIf { it.isNotBlank() }
                        ?.let { KeyTier.fromName(it) } ?: provider.defaultTier
                    val parsedAuth = obj.optString("authStyle", "").takeIf { it.isNotBlank() }
                        ?.let { AuthStyle.fromName(it) } ?: provider.defaultAuthStyle

                    add(
                        ApiKeyEntry(
                            id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                            label = obj.optString("label", ""),
                            provider = provider,
                            apiKey = apiKey,
                            selectedModel = sanitizeModel(obj.optString("selectedModel", "")),
                            customBaseUrl = obj.optString("customBaseUrl", ""),
                            authStyle = parsedAuth,
                            tier = parsedTier,
                            priority = obj.optInt("priority", i + 1).coerceIn(1, 99),
                            availableModels = models,
                            modelCapabilities = capsMap,
                            enabled = obj.optBoolean("enabled", true),
                            needsBilling = obj.optBoolean("needsBilling", false),
                            cooldownUntilMs = obj.optLong("cooldownUntilMs", 0L),
                            todayUsageDate = obj.optString("todayUsageDate", ""),
                            todayUsageCount = obj.optInt("todayUsageCount", 0),
                            lastError = obj.optString("lastError").takeIf { it.isNotBlank() },
                            updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                        )
                    )
                }
            }.sortedBy { it.priority }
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

        /**
         * Matches known key prefixes uniquely (longest/most specific prefixes checked before `sk-`).
         * Returns null when unknown (NEVER defaults to OpenAI).
         */
        fun matchPrefixPreset(apiKey: String): AiProvider? {
            val k = apiKey.trim()
            if (k.isEmpty()) return null
            return when {
                k.startsWith("AIza") || k.startsWith("AQ.") -> AiProvider.GEMINI
                k.startsWith("sk-ant-") || k.startsWith("sk-ant") -> AiProvider.ANTHROPIC
                k.startsWith("sk-or-") -> AiProvider.OPENROUTER
                k.startsWith("gsk_") -> AiProvider.GROQ
                k.startsWith("csk-") -> AiProvider.CEREBRAS
                k.startsWith("nvapi-") -> AiProvider.NVIDIA_NIM
                k.startsWith("hf_") -> AiProvider.HUGGING_FACE
                k.startsWith("ghp_") || k.startsWith("github_pat_") -> AiProvider.GITHUB_MODELS
                k.startsWith("sk-") -> AiProvider.OPENAI
                else -> null
            }
        }

        /**
         * Guards against accidentally sending a key to another built-in provider whose prefix
         * does not match (e.g., never send an OpenRouter/Groq/Gemini key to OpenAI).
         */
        fun detectConflictingPrefixProvider(apiKey: String, targetProvider: AiProvider): AiProvider? {
            if (targetProvider == AiProvider.AUTO || targetProvider == AiProvider.CUSTOM) return null
            val matched = matchPrefixPreset(apiKey) ?: return null
            return if (matched != targetProvider) matched else null
        }

        /**
         * Masks any occurrence of the raw key inside error messages or logs.
         */
        fun maskKeyInText(text: String, rawKey: String): String {
            val k = rawKey.trim()
            if (k.length < 6) return text
            return text.replace(k, ApiKeyEntry.maskSecretKey(k))
        }
    }
}

data class RoutingSelection(
    val eligibleKeys: List<ApiKeyEntry>,
    val allFreeOnCooldown: Boolean,
    val blockedReason: String?
)
