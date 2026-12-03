package com.example.data.repo

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.example.ai.TanglishNormalizer
import com.example.data.local.AppPackageDao
import com.example.data.local.AppPackageEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

data class AppMatchCandidate(
    val packageName: String,
    val label: String,
    val confidence: Float
)

class AppPackageRepository(
    private val context: Context,
    private val dao: AppPackageDao
) {
    private val labelToPackage = ConcurrentHashMap<String, String>()
    private val packageToLabel = ConcurrentHashMap<String, String>()
    private val packageAllowed = ConcurrentHashMap<String, Boolean>()
    private val packageTrusted = ConcurrentHashMap<String, Boolean>()

    val cachedApps: Flow<List<AppPackageEntity>> = dao.observeAll()

    suspend fun ensureIndexed() = withContext(Dispatchers.IO) {
        val existing = dao.getAllOnce()
        if (existing.isEmpty()) {
            refreshAppIndex()
        } else {
            populateMemoryCache(existing)
        }
    }

    suspend fun refreshAppIndex(): Int = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launcherIntent, 0)
        }

        val existingMap = dao.getAllOnce().associateBy { it.packageName }
        val entities = resolveInfos
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null
                val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
                if (label.isEmpty()) return@mapNotNull null

                val prev = existingMap[pkg]
                val sensitive = isSensitiveFinanceOrBankingApp(pkg, label)
                AppPackageEntity(
                    packageName = pkg,
                    appLabel = label,
                    normalizedLabel = normalize(label),
                    lastLaunchedAt = prev?.lastLaunchedAt ?: 0L,
                    isAllowed = prev?.isAllowed ?: !sensitive,
                    isSensitiveCategory = sensitive,
                    isTrusted = prev?.isTrusted ?: false
                )
            }
            .distinctBy { it.packageName }
            .sortedWith(compareBy<AppPackageEntity> { !it.isSensitiveCategory }.thenBy { it.appLabel.lowercase() })

        dao.clearAll()
        dao.upsertAll(entities)
        populateMemoryCache(entities)
        entities.size
    }

    private fun populateMemoryCache(items: List<AppPackageEntity>) {
        labelToPackage.clear()
        packageToLabel.clear()
        packageAllowed.clear()
        packageTrusted.clear()
        items.forEach { entity ->
            labelToPackage[entity.normalizedLabel] = entity.packageName
            packageToLabel[entity.packageName] = entity.appLabel
            packageAllowed[entity.packageName] = entity.isAllowed
            packageTrusted[entity.packageName] = entity.isTrusted
        }
    }

    fun isPackageAllowed(packageName: String): Boolean {
        if (packageName.isBlank() || packageName == "unknown" || packageName == context.packageName) {
            return true
        }
        val cached = packageAllowed[packageName]
        if (cached != null) return cached
        return !isSensitiveFinanceOrBankingApp(packageName, packageToLabel[packageName].orEmpty())
    }

    fun isPackageTrusted(packageName: String): Boolean {
        return packageTrusted[packageName] == true
    }

    suspend fun setAppAllowed(packageName: String, allowed: Boolean) = withContext(Dispatchers.IO) {
        packageAllowed[packageName] = allowed
        dao.setAllowed(packageName, allowed)
    }

    suspend fun setAppTrusted(packageName: String, trusted: Boolean) = withContext(Dispatchers.IO) {
        packageTrusted[packageName] = trusted
        dao.setTrusted(packageName, trusted)
    }

    suspend fun findCandidatePackages(query: String, limit: Int = 5): List<AppMatchCandidate> {
        if (labelToPackage.isEmpty()) {
            ensureIndexed()
        }
        val trimmed = TanglishNormalizer.normalize(query).normalizedText
            .removePrefix("open ")
            .trim()
        if (trimmed.isEmpty()) return emptyList()

        if (packageToLabel.containsKey(trimmed)) {
            return listOf(AppMatchCandidate(trimmed, packageToLabel[trimmed] ?: trimmed, 1.0f))
        }

        val mappedAlias = APP_ALIAS_MAP[trimmed.lowercase()] ?: trimmed
        val normQuery = normalize(mappedAlias)
        if (normQuery.isEmpty()) return emptyList()
        val phoneticQuery = TanglishNormalizer.phoneticKey(normQuery)

        val scored = mutableListOf<AppMatchCandidate>()
        for ((normLabel, pkg) in labelToPackage) {
            val label = packageToLabel[pkg] ?: pkg
            val conf = when {
                normLabel == normQuery -> 1.0f
                normLabel.startsWith(normQuery) || normQuery.startsWith(normLabel) -> 0.90f
                normLabel.contains(normQuery) || normQuery.contains(normLabel) -> 0.80f
                TanglishNormalizer.phoneticKey(normLabel) == phoneticQuery && phoneticQuery.length >= 3 -> 0.86f
                else -> {
                    val dist = TanglishNormalizer.levenshtein(normQuery, normLabel)
                    when {
                        dist <= 1 && normQuery.length >= 4 -> 0.78f
                        dist == 2 && normQuery.length >= 6 -> 0.62f
                        else -> 0f
                    }
                }
            }
            if (conf >= 0.60f) {
                scored.add(AppMatchCandidate(pkg, label, conf))
            }
        }
        return scored.sortedByDescending { it.confidence }.distinctBy { it.packageName }.take(limit)
    }

    suspend fun findBestPackage(query: String): Pair<String, String>? {
        val top = findCandidatePackages(query, limit = 1).firstOrNull() ?: return null
        return top.packageName to top.label
    }

    suspend fun launchApp(query: String): Pair<Boolean, String> {
        val match = findBestPackage(query)
            ?: return false to "Could not find installed app matching \"$query\""
        return launchExactPackage(match.first, match.second)
    }

    suspend fun launchExactPackage(pkg: String, label: String): Pair<Boolean, String> {
        if (!isPackageAllowed(pkg)) {
            return false to "$label is blocked in Apps Access Manager (protected banking/payment app)."
        }
        val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
            ?: return false to "$label ($pkg) has no launchable activity"

        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return try {
            context.startActivity(launchIntent)
            withContext(Dispatchers.IO) {
                dao.markLaunched(pkg, System.currentTimeMillis())
            }
            true to "Opened $label"
        } catch (e: Exception) {
            false to "Failed to open $label: ${e.localizedMessage}"
        }
    }

    fun getTopAppHints(limit: Int = 40): String {
        return packageToLabel.entries
            .filter { packageAllowed[it.key] != false }
            .take(limit)
            .joinToString(", ") { it.value }
    }

    private fun normalize(text: String): String {
        return text.lowercase().replace(Regex("[^a-z0-9]"), "")
    }

    companion object {
        private val APP_ALIAS_MAP = mapOf(
            "yt" to "youtube",
            "you tube" to "youtube",
            "insta" to "instagram",
            "ig" to "instagram",
            "wa" to "whatsapp",
            "whats app" to "whatsapp",
            "fb" to "facebook",
            "tg" to "telegram",
            "mail" to "gmail",
            "email" to "gmail",
            "browser" to "chrome",
            "google chrome" to "chrome",
            "play store" to "google play store",
            "playstore" to "google play store",
            "maps" to "maps",
            "google maps" to "maps",
            "gallery" to "photos",
            "google photos" to "photos",
            "dialer" to "phone",
            "messages" to "messages",
            "sms" to "messages",
            "clock" to "clock",
            "alarm" to "clock",
            "calc" to "calculator",
            "cal" to "calendar",
            "music" to "spotify",
            "yt music" to "youtube music"
        )

        private val SENSITIVE_KEYWORDS = listOf(
            "bank", "banking", "upi", "gpay", "paisa", "phonepe", "paytm", "bhim",
            "cred", "paypal", "venmo", "stripe", "razorpay", "yono", "hdfc", "icici",
            "sbi", "axis", "kotak", "indusind", "canara", "bobworld", "idfc", "yesbank",
            "wallet", "cashapp", "zelle", "revolut", "wise", "binance", "coinbase",
            "metamask", "trustwallet", "mobikwik", "freecharge", "bharatpe", "jupiter",
            "groww", "zerodha", "kite", "upstox", "angelone", "amazonpay", "slice",
            "lazypay", "simpl", "authenticator", "bitwarden", "1password", "lastpass"
        )

        fun isSensitiveFinanceOrBankingApp(packageName: String, label: String): Boolean {
            val hay = "${packageName.lowercase()} ${label.lowercase()}"
            return SENSITIVE_KEYWORDS.any { kw ->
                Regex("(^|[^a-z0-9])${Regex.escape(kw)}([^a-z0-9]|$)").containsMatchIn(hay) ||
                    packageName.lowercase().contains(kw)
            }
        }
    }
}
