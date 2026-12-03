package com.example.ai

import android.content.SharedPreferences
import com.example.data.prefs.AiProvider
import com.example.data.prefs.ApiKeyEntry
import com.example.data.prefs.KeyTier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.floor

data class KeyQuotaSnapshot(
    val keyId: String,
    val modelId: String,
    val rpmUsed: Int,
    val rpmLimit: Int,
    val rpmCutoff: Int,
    val tpmUsed: Int,
    val tpmLimit: Int,
    val rpdUsed: Int,
    val rpdLimit: Int,
    val rpdCutoff: Int,
    val minuteResetSeconds: Int,
    val nextResetCountdown: String,
    val nextResetLocalIst: String,
    val noFreeQuotaUntilMs: Long,
    val isWithinBudget: Boolean,
    val blockReason: String?
) {
    val rpmRemainingBeforeCutoff: Int get() = (rpmCutoff - rpmUsed).coerceAtLeast(0)
    val rpdRemainingBeforeCutoff: Int get() = (rpdCutoff - rpdUsed).coerceAtLeast(0)
    val minuteUtilization: Float get() = if (rpmLimit > 0) (rpmUsed.toFloat() / rpmLimit.toFloat()).coerceIn(0f, 1f) else 0f
    val dayUtilization: Float get() = if (rpdLimit > 0) (rpdUsed.toFloat() / rpdLimit.toFloat()).coerceIn(0f, 1f) else 0f
    fun isNoFreeQuota(nowMs: Long = System.currentTimeMillis()): Boolean = noFreeQuotaUntilMs > nowMs
}

data class DailyResetInfo(
    val countdownText: String,
    val istClockText: String,
    val resetAtEpochMs: Long,
    val dayAnchorStamp: String
)

data class LimitProofScoreReport(
    val score: Int,
    val healthyFreeKeyCount: Int,
    val distinctHealthyProviderCount: Int,
    val localModelInstalled: Boolean,
    val showLowKeysWarning: Boolean,
    val warningMessage: String?,
    val tips: List<String>
)

data class CloudCallLogEntry(
    val id: String = java.util.UUID.randomUUID().toString(),
    val timestampMs: Long = System.currentTimeMillis(),
    val keyId: String,
    val keyLabel: String,
    val providerLabel: String,
    val modelId: String,
    val tokensIn: Int,
    val tokensOut: Int,
    val status: String,
    val latencyMs: Long,
    val remainingRpm: Int,
    val remainingRpd: Int
) {
    val totalTokens: Int get() = tokensIn + tokensOut
}

data class QuotaPoolSelection(
    val orderedKeys: List<ApiKeyEntry>,
    val snapshotsByKeyId: Map<String, KeyQuotaSnapshot>,
    val nearBudget: Boolean,
    val blockedReason: String?,
    val earliestResetMs: Long?
)

/**
 * Pure Kotlin + java.time local quota budget engine, 80% pre-429 cutoff guard,
 * round-robin multi-provider key pool rotator, 24h "limit: 0" lockout tracker,
 * Pacific -> IST midnight reset awareness, Limit-Proof Score calculator,
 * and Cloud Call Ledger.
 */
class LimitProofQuotaEngine(
    private val backingPrefs: SharedPreferences? = null
) {
    private data class MutableKeyModelUsage(
        val rpmTimestampsMs: MutableList<Long> = mutableListOf(),
        val tpmEvents: MutableList<Pair<Long, Int>> = mutableListOf(),
        var dayAnchorStamp: String = "",
        var dayRequestCount: Int = 0,
        var dayTokenCount: Int = 0,
        var noFreeQuotaUntilMs: Long = 0L
    )

    private val records = linkedMapOf<String, MutableKeyModelUsage>()
    private val perKeyRpmOverrides = linkedMapOf<String, Int>()
    private val perKeyRpdOverrides = linkedMapOf<String, Int>()
    private var roundRobinCursor: Int = 0

    private val _ledger = MutableStateFlow<List<CloudCallLogEntry>>(emptyList())
    val ledger: StateFlow<List<CloudCallLogEntry>> = _ledger.asStateFlow()

    private val _quotaVersion = MutableStateFlow(0L)
    val quotaVersion: StateFlow<Long> = _quotaVersion.asStateFlow()

    init {
        loadFromPrefs()
    }

    private fun recordKey(keyId: String, modelId: String): String {
        val m = modelId.trim().ifBlank { "_default_" }
        return "$keyId::$m"
    }

    @Synchronized
    fun setKeyCustomLimits(keyId: String, maxRpm: Int?, maxRpd: Int?) {
        if (maxRpm != null && maxRpm > 0) perKeyRpmOverrides[keyId] = maxRpm else perKeyRpmOverrides.remove(keyId)
        if (maxRpd != null && maxRpd > 0) perKeyRpdOverrides[keyId] = maxRpd else perKeyRpdOverrides.remove(keyId)
        persistToPrefs()
        bumpVersion()
    }

    @Synchronized
    fun recordCloudAttempt(
        entry: ApiKeyEntry,
        modelId: String,
        tokensIn: Int,
        tokensOut: Int,
        status: String,
        latencyMs: Long,
        defaultMaxRpm: Int = 5,
        defaultMaxRpd: Int = 100,
        defaultMaxTpm: Int = 12_000,
        cutoffRatio: Float = 0.80f,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val k = recordKey(entry.id, modelId)
        val rec = getOrPruneRecord(k, entry.provider, nowMs)
        rec.rpmTimestampsMs.add(nowMs)
        val totalTokens = (tokensIn + tokensOut).coerceAtLeast(1)
        rec.tpmEvents.add(nowMs to totalTokens)
        rec.dayRequestCount += 1
        rec.dayTokenCount += totalTokens

        val snap = inspectKeyBudgetLocked(
            entry = entry,
            modelId = modelId,
            defaultMaxRpm = defaultMaxRpm,
            defaultMaxRpd = defaultMaxRpd,
            defaultMaxTpm = defaultMaxTpm,
            cutoffRatio = cutoffRatio,
            nowMs = nowMs
        )

        val logItem = CloudCallLogEntry(
            timestampMs = nowMs,
            keyId = entry.id,
            keyLabel = entry.label,
            providerLabel = entry.provider.label,
            modelId = modelId,
            tokensIn = tokensIn.coerceAtLeast(0),
            tokensOut = tokensOut.coerceAtLeast(0),
            status = status,
            latencyMs = latencyMs,
            remainingRpm = snap.rpmRemainingBeforeCutoff,
            remainingRpd = snap.rpdRemainingBeforeCutoff
        )
        _ledger.value = (listOf(logItem) + _ledger.value).take(80)
        persistToPrefs()
        bumpVersion()
    }

    @Synchronized
    fun recordZeroFreeQuotaLockout(
        keyId: String,
        modelId: String,
        provider: AiProvider,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val k = recordKey(keyId, modelId)
        val rec = getOrPruneRecord(k, provider, nowMs)
        rec.noFreeQuotaUntilMs = nowMs + TWENTY_FOUR_HOURS_MS
        persistToPrefs()
        bumpVersion()
    }

    @Synchronized
    fun isModelLockedNoFreeQuota(
        keyId: String,
        modelId: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val rec = records[recordKey(keyId, modelId)] ?: return false
        return rec.noFreeQuotaUntilMs > nowMs
    }

    @Synchronized
    fun resetAllCounters() {
        records.clear()
        roundRobinCursor = 0
        _ledger.value = emptyList()
        persistToPrefs()
        bumpVersion()
    }

    @Synchronized
    fun inspectAllKeys(
        keys: List<ApiKeyEntry>,
        defaultMaxRpm: Int = 5,
        defaultMaxRpd: Int = 100,
        defaultMaxTpm: Int = 12_000,
        cutoffRatio: Float = 0.80f,
        limitProofEnabled: Boolean = true,
        nowMs: Long = System.currentTimeMillis()
    ): Map<String, KeyQuotaSnapshot> {
        return keys.associate { entry ->
            val model = entry.selectedModel.ifBlank { entry.provider.defaultModel }
            entry.id to inspectKeyBudgetLocked(
                entry = entry,
                modelId = model,
                defaultMaxRpm = defaultMaxRpm,
                defaultMaxRpd = defaultMaxRpd,
                defaultMaxTpm = defaultMaxTpm,
                cutoffRatio = if (limitProofEnabled) cutoffRatio else 1.0f,
                nowMs = nowMs
            )
        }
    }

    /**
     * Unified Key Pool Round-Robin Selection:
     * - Treats all FREE keys across all providers (multiple Gemini GCP keys, Groq, Cerebras, OpenRouter, etc.)
     *   as ONE pool and rotates start cursor on each selection so no single key is drained.
     * - Enforces 80% pre-429 cutoff on RPM, RPD, and TPM.
     * - Skips any key+model locked by "limit: 0" / "free tier" 24h guard.
     * - Puts UNKNOWN after FREE and PAID last (only if allowPaidApis).
     */
    @Synchronized
    fun selectRoundRobinPool(
        keys: List<ApiKeyEntry>,
        allowPaidApis: Boolean,
        dailyGlobalCallCap: Int,
        dailyPaidCallCap: Int,
        defaultMaxRpm: Int = 5,
        defaultMaxRpd: Int = 100,
        defaultMaxTpm: Int = 12_000,
        cutoffRatio: Float = 0.80f,
        limitProofEnabled: Boolean = true,
        advanceCursor: Boolean = true,
        nowMs: Long = System.currentTimeMillis()
    ): QuotaPoolSelection {
        val enabled = keys.filter { it.enabled && it.apiKey.isNotBlank() }
        val effectiveCutoff = if (limitProofEnabled) cutoffRatio else 1.0f
        val snapshots = enabled.associate { entry ->
            val model = entry.selectedModel.ifBlank { entry.provider.defaultModel }
            entry.id to inspectKeyBudgetLocked(
                entry = entry,
                modelId = model,
                defaultMaxRpm = defaultMaxRpm,
                defaultMaxRpd = defaultMaxRpd,
                defaultMaxTpm = defaultMaxTpm,
                cutoffRatio = effectiveCutoff,
                nowMs = nowMs
            )
        }

        val totalTodayAll = snapshots.values.sumOf { it.rpdUsed }
        if (enabled.isNotEmpty() && totalTodayAll >= dailyGlobalCallCap) {
            return QuotaPoolSelection(
                orderedKeys = emptyList(),
                snapshotsByKeyId = snapshots,
                nearBudget = true,
                blockedReason = "Global daily call cap reached ($totalTodayAll/$dailyGlobalCallCap).",
                earliestResetMs = enabled.minOfOrNull { computeDailyResetInfo(it.provider, nowMs).resetAtEpochMs }
            )
        }

        val paidToday = enabled.filter { it.tier == KeyTier.PAID }
            .sumOf { snapshots[it.id]?.rpdUsed ?: 0 }

        val eligibleFree = enabled.filter {
            it.tier == KeyTier.FREE && snapshots[it.id]?.isWithinBudget == true
        }.sortedWith(compareBy<ApiKeyEntry> { it.priority }.thenBy { snapshots[it.id]?.rpmUsed ?: 0 })

        val eligibleUnknown = enabled.filter {
            it.tier == KeyTier.UNKNOWN && snapshots[it.id]?.isWithinBudget == true
        }.sortedBy { it.priority }

        val eligiblePaid = if (allowPaidApis && paidToday < dailyPaidCallCap) {
            enabled.filter {
                it.tier == KeyTier.PAID && snapshots[it.id]?.isWithinBudget == true
            }.sortedBy { it.priority }
        } else {
            emptyList()
        }

        val rotatedFree = if (eligibleFree.size > 1) {
            val start = ((roundRobinCursor % eligibleFree.size) + eligibleFree.size) % eligibleFree.size
            if (advanceCursor) {
                roundRobinCursor = (roundRobinCursor + 1) % eligibleFree.size
                persistToPrefs()
            }
            eligibleFree.drop(start) + eligibleFree.take(start)
        } else {
            eligibleFree
        }

        val ordered = rotatedFree + eligibleUnknown + eligiblePaid

        // Compute whether pool is >= 60% utilized or low on healthy budget so low-priority background work delays cleanly
        val avgMinUtil = if (ordered.isNotEmpty()) {
            ordered.map { snapshots[it.id]?.minuteUtilization ?: 0f }.average().toFloat()
        } else {
            1f
        }
        val avgDayUtil = if (ordered.isNotEmpty()) {
            ordered.map { snapshots[it.id]?.dayUtilization ?: 0f }.average().toFloat()
        } else {
            1f
        }
        val nearBudget = ordered.isEmpty() || avgMinUtil >= 0.60f || avgDayUtil >= 0.70f

        val earliestReset = computeEarliestResetMsLocked(enabled, snapshots, nowMs)
        val blockedReason = if (ordered.isEmpty() && enabled.isNotEmpty()) {
            val firstReason = snapshots.values.firstOrNull { !it.blockReason.isNullOrBlank() }?.blockReason
            firstReason ?: "All keys at 80% limit-proof budget or cooling down."
        } else {
            null
        }

        return QuotaPoolSelection(
            orderedKeys = ordered,
            snapshotsByKeyId = snapshots,
            nearBudget = nearBudget,
            blockedReason = blockedReason,
            earliestResetMs = earliestReset
        )
    }

    @Synchronized
    fun computeEarliestResetMs(keys: List<ApiKeyEntry>, nowMs: Long = System.currentTimeMillis()): Long? {
        val snaps = inspectAllKeys(keys, nowMs = nowMs)
        return computeEarliestResetMsLocked(keys, snaps, nowMs)
    }

    private fun computeEarliestResetMsLocked(
        keys: List<ApiKeyEntry>,
        snapshots: Map<String, KeyQuotaSnapshot>,
        nowMs: Long
    ): Long? {
        val resetCandidates = mutableListOf<Long>()
        for (entry in keys) {
            if (!entry.enabled || entry.invalidKey || entry.needsBilling) continue
            if (entry.cooldownUntilMs > nowMs) {
                resetCandidates.add(entry.cooldownUntilMs)
            }
            val model = entry.selectedModel.ifBlank { entry.provider.defaultModel }
            val snap = snapshots[entry.id] ?: continue
            if (snap.isNoFreeQuota(nowMs)) {
                resetCandidates.add(snap.noFreeQuotaUntilMs)
            } else if (snap.rpmUsed >= snap.rpmCutoff && snap.minuteResetSeconds > 0) {
                resetCandidates.add(nowMs + snap.minuteResetSeconds * 1000L)
            } else if (snap.rpdUsed >= snap.rpdCutoff) {
                resetCandidates.add(computeDailyResetInfo(entry.provider, nowMs).resetAtEpochMs)
            }
        }
        return resetCandidates.minOrNull()
    }

    private fun inspectKeyBudgetLocked(
        entry: ApiKeyEntry,
        modelId: String,
        defaultMaxRpm: Int,
        defaultMaxRpd: Int,
        defaultMaxTpm: Int,
        cutoffRatio: Float,
        nowMs: Long
    ): KeyQuotaSnapshot {
        val rec = getOrPruneRecord(recordKey(entry.id, modelId), entry.provider, nowMs)
        val rpmLimit = (perKeyRpmOverrides[entry.id] ?: defaultMaxRpm).coerceIn(1, 120)
        val rpdLimit = (perKeyRpdOverrides[entry.id] ?: defaultMaxRpd).coerceIn(5, 10_000)
        val tpmLimit = defaultMaxTpm.coerceIn(1000, 300_000)

        val rpmCutoff = computeCutoff(rpmLimit, cutoffRatio)
        val rpdCutoff = computeCutoff(rpdLimit, cutoffRatio)
        val tpmCutoff = computeCutoff(tpmLimit, cutoffRatio)

        val rpmUsed = rec.rpmTimestampsMs.size
        val tpmUsed = rec.tpmEvents.sumOf { it.second }
        val rpdUsed = rec.dayRequestCount

        val minuteResetSec = if (rec.rpmTimestampsMs.isNotEmpty() && rpmUsed >= rpmCutoff) {
            val oldest = rec.rpmTimestampsMs.minOrNull() ?: nowMs
            (((oldest + ONE_MINUTE_MS) - nowMs) / 1000L).toInt().coerceIn(1, 60)
        } else if (rec.rpmTimestampsMs.isNotEmpty()) {
            val oldest = rec.rpmTimestampsMs.minOrNull() ?: nowMs
            (((oldest + ONE_MINUTE_MS) - nowMs) / 1000L).toInt().coerceIn(0, 60)
        } else {
            0
        }

        val dailyReset = computeDailyResetInfo(entry.provider, nowMs)

        val blockReason = when {
            !entry.enabled -> "Disabled"
            entry.invalidKey -> "Invalid key"
            entry.needsBilling -> "Needs billing"
            rec.noFreeQuotaUntilMs > nowMs -> "No free quota (24h lock)"
            entry.isCoolingDown(nowMs) -> "Cooling (${((entry.cooldownUntilMs - nowMs) / 1000L).coerceAtLeast(1L)}s)"
            rpdUsed >= rpdCutoff -> "Daily 80% budget reached ($rpdUsed/$rpdLimit RPD)"
            rpmUsed >= rpmCutoff -> "Minute 80% budget reached ($rpmUsed/$rpmLimit RPM, ${minuteResetSec}s)"
            tpmUsed >= tpmCutoff -> "TPM 80% budget reached ($tpmUsed/$tpmLimit)"
            else -> null
        }

        return KeyQuotaSnapshot(
            keyId = entry.id,
            modelId = modelId,
            rpmUsed = rpmUsed,
            rpmLimit = rpmLimit,
            rpmCutoff = rpmCutoff,
            tpmUsed = tpmUsed,
            tpmLimit = tpmLimit,
            rpdUsed = rpdUsed,
            rpdLimit = rpdLimit,
            rpdCutoff = rpdCutoff,
            minuteResetSeconds = minuteResetSec,
            nextResetCountdown = dailyReset.countdownText,
            nextResetLocalIst = dailyReset.istClockText,
            noFreeQuotaUntilMs = rec.noFreeQuotaUntilMs,
            isWithinBudget = blockReason == null,
            blockReason = blockReason
        )
    }

    private fun getOrPruneRecord(
        keyModelId: String,
        provider: AiProvider,
        nowMs: Long
    ): MutableKeyModelUsage {
        val anchor = computeDayAnchorStamp(provider, nowMs)
        val existing = records.getOrPut(keyModelId) {
            MutableKeyModelUsage(dayAnchorStamp = anchor)
        }
        val cutoffMinute = nowMs - ONE_MINUTE_MS
        existing.rpmTimestampsMs.removeAll { it <= cutoffMinute }
        existing.tpmEvents.removeAll { it.first <= cutoffMinute }
        if (existing.dayAnchorStamp != anchor) {
            existing.dayAnchorStamp = anchor
            existing.dayRequestCount = 0
            existing.dayTokenCount = 0
        }
        if (existing.noFreeQuotaUntilMs in 1L..nowMs) {
            existing.noFreeQuotaUntilMs = 0L
        }
        return existing
    }

    private fun bumpVersion() {
        _quotaVersion.value = _quotaVersion.value + 1L
    }

    private fun persistToPrefs() {
        val prefs = backingPrefs ?: return
        try {
            val recsJson = JSONObject()
            records.forEach { (k, u) ->
                val rpmArr = JSONArray().apply { u.rpmTimestampsMs.forEach { put(it) } }
                val tpmArr = JSONArray().apply {
                    u.tpmEvents.forEach { (ts, tok) ->
                        put(JSONObject().put("t", ts).put("k", tok))
                    }
                }
                recsJson.put(
                    k,
                    JSONObject()
                        .put("rpm", rpmArr)
                        .put("tpm", tpmArr)
                        .put("anchor", u.dayAnchorStamp)
                        .put("rpd", u.dayRequestCount)
                        .put("dayTok", u.dayTokenCount)
                        .put("noQuota", u.noFreeQuotaUntilMs)
                )
            }
            val rpmOvJson = JSONObject().apply { perKeyRpmOverrides.forEach { (k, v) -> put(k, v) } }
            val rpdOvJson = JSONObject().apply { perKeyRpdOverrides.forEach { (k, v) -> put(k, v) } }
            prefs.edit()
                .putString(PREF_QUOTA_RECORDS, recsJson.toString())
                .putString(PREF_RPM_OVERRIDES, rpmOvJson.toString())
                .putString(PREF_RPD_OVERRIDES, rpdOvJson.toString())
                .putInt(PREF_RR_CURSOR, roundRobinCursor)
                .apply()
        } catch (_: Exception) {
        }
    }

    private fun loadFromPrefs() {
        val prefs = backingPrefs ?: return
        try {
            roundRobinCursor = prefs.getInt(PREF_RR_CURSOR, 0)
            val rawRpmOv = prefs.getString(PREF_RPM_OVERRIDES, "{}") ?: "{}"
            val rpmObj = JSONObject(rawRpmOv)
            rpmObj.keys().forEach { k -> perKeyRpmOverrides[k] = rpmObj.optInt(k, 5) }

            val rawRpdOv = prefs.getString(PREF_RPD_OVERRIDES, "{}") ?: "{}"
            val rpdObj = JSONObject(rawRpdOv)
            rpdObj.keys().forEach { k -> perKeyRpdOverrides[k] = rpdObj.optInt(k, 100) }

            val rawRecs = prefs.getString(PREF_QUOTA_RECORDS, "{}") ?: "{}"
            val root = JSONObject(rawRecs)
            val nowMs = System.currentTimeMillis()
            val minCutoff = nowMs - ONE_MINUTE_MS
            root.keys().forEach { k ->
                val o = root.optJSONObject(k) ?: return@forEach
                val rpmList = mutableListOf<Long>()
                o.optJSONArray("rpm")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val ts = arr.optLong(i, 0L)
                        if (ts > minCutoff) rpmList.add(ts)
                    }
                }
                val tpmList = mutableListOf<Pair<Long, Int>>()
                o.optJSONArray("tpm")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val ts = item.optLong("t", 0L)
                        val tok = item.optInt("k", 0)
                        if (ts > minCutoff && tok > 0) tpmList.add(ts to tok)
                    }
                }
                records[k] = MutableKeyModelUsage(
                    rpmTimestampsMs = rpmList,
                    tpmEvents = tpmList,
                    dayAnchorStamp = o.optString("anchor", ""),
                    dayRequestCount = o.optInt("rpd", 0),
                    dayTokenCount = o.optInt("dayTok", 0),
                    noFreeQuotaUntilMs = o.optLong("noQuota", 0L).takeIf { it > nowMs } ?: 0L
                )
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        const val ONE_MINUTE_MS = 60_000L
        const val TWENTY_FOUR_HOURS_MS = 24L * 60L * 60L * 1000L
        private const val PREF_QUOTA_RECORDS = "limit_proof_quota_records_v1"
        private const val PREF_RPM_OVERRIDES = "limit_proof_rpm_overrides_v1"
        private const val PREF_RPD_OVERRIDES = "limit_proof_rpd_overrides_v1"
        private const val PREF_RR_CURSOR = "limit_proof_rr_cursor_v1"

        private val PACIFIC_ZONE: ZoneId = ZoneId.of("America/Los_Angeles")
        private val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
        private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE
        private val IST_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a 'IST'", Locale.US)

        fun computeCutoff(limit: Int, cutoffRatio: Float = 0.80f): Int {
            if (limit <= 1) return 1
            return floor(limit * cutoffRatio.toDouble()).toInt().coerceIn(1, limit)
        }

        fun computeDayAnchorStamp(provider: AiProvider, nowMs: Long = System.currentTimeMillis()): String {
            val zone = if (provider == AiProvider.GEMINI) PACIFIC_ZONE else IST_ZONE
            return Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().format(DATE_FMT)
        }

        /**
         * Google Gemini resets at midnight Pacific Time (PT). Show both countdown & exact IST clock!
         * Other providers reset at midnight IST/local.
         */
        fun computeDailyResetInfo(provider: AiProvider, nowMs: Long = System.currentTimeMillis()): DailyResetInfo {
            val nowInstant = Instant.ofEpochMilli(nowMs)
            val resetZone = if (provider == AiProvider.GEMINI) PACIFIC_ZONE else IST_ZONE
            val zonedNow = nowInstant.atZone(resetZone)
            val nextMidnight: ZonedDateTime = LocalDate.from(zonedNow).plusDays(1).atStartOfDay(resetZone)
            val resetEpoch = nextMidnight.toInstant().toEpochMilli()
            val dur = Duration.between(nowInstant, nextMidnight.toInstant()).coerceAtLeast(Duration.ZERO)
            val hours = dur.toHours()
            val minutes = (dur.toMinutes() % 60L)
            val countdown = if (hours > 0L) "${hours}h ${minutes}m" else "${minutes}m"
            val istZoned = nextMidnight.withZoneSameInstant(IST_ZONE)
            val istClock = istZoned.format(IST_TIME_FMT) + if (provider == AiProvider.GEMINI) " (Midnight PT)" else ""
            val anchor = zonedNow.toLocalDate().format(DATE_FMT)
            return DailyResetInfo(
                countdownText = countdown,
                istClockText = istClock,
                resetAtEpochMs = resetEpoch,
                dayAnchorStamp = anchor
            )
        }

        /**
         * Calculates Limit-Proof Score (0..100) from active healthy keys, provider diversity, and local model.
         */
        fun calculateLimitProofScore(
            keys: List<ApiKeyEntry>,
            localModelInstalled: Boolean,
            quotaSnapshots: Map<String, KeyQuotaSnapshot> = emptyMap(),
            nowMs: Long = System.currentTimeMillis()
        ): LimitProofScoreReport {
            val healthyWorking = keys.filter { entry ->
                entry.enabled &&
                    !entry.invalidKey &&
                    !entry.needsBilling &&
                    !(quotaSnapshots[entry.id]?.isNoFreeQuota(nowMs) == true)
            }
            val freeOrUnknownHealthy = healthyWorking.filter { it.tier != KeyTier.PAID }
            val distinctProviders = healthyWorking.map { it.provider }.distinct().size

            val keyPoints = (freeOrUnknownHealthy.size.coerceAtMost(4) * 11).coerceAtMost(45)
            val providerPoints = (distinctProviders.coerceAtMost(3) * 10).coerceAtMost(30)
            val localPoints = if (localModelInstalled) 25 else 0
            val score = (keyPoints + providerPoints + localPoints).coerceIn(0, 100)

            val showLowKeysWarning = healthyWorking.size < 3
            val warning = if (showLowKeysWarning) {
                "Add more free keys for a limit-proof setup."
            } else {
                null
            }

            val tips = buildList {
                if (freeOrUnknownHealthy.size < 4) {
                    val need = 4 - freeOrUnknownHealthy.size
                    add("Add $need more free key(s) (Gemini projects / Groq / Cerebras / OpenRouter) for +${(45 - keyPoints).coerceAtLeast(0)} pts.")
                }
                if (distinctProviders < 3) {
                    add("Use at least 3 distinct free providers so RPM resets never collide (+${(30 - providerPoints).coerceAtLeast(0)} pts).")
                }
                if (!localModelInstalled) {
                    add("Download an int4 .litertlm model for true 100% offline Tier 2 fallback (+25 pts).")
                }
            }

            return LimitProofScoreReport(
                score = score,
                healthyFreeKeyCount = healthyWorking.size,
                distinctHealthyProviderCount = distinctProviders,
                localModelInstalled = localModelInstalled,
                showLowKeysWarning = showLowKeysWarning,
                warningMessage = warning,
                tips = tips
            )
        }
    }
}
