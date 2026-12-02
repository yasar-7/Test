package com.example.data.repo

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.example.data.local.AppPackageDao
import com.example.data.local.AppPackageEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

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

    /**
     * Synchronous check used inside JarvisAccessibilityService before reading ANY node tree or screenshot.
     * Unindexed finance/banking/UPI packages are also blocked immediately as a safeguard.
     */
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

    suspend fun findBestPackage(query: String): Pair<String, String>? {
        if (labelToPackage.isEmpty()) {
            ensureIndexed()
        }
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return null

        if (packageToLabel.containsKey(trimmed)) {
            return trimmed to (packageToLabel[trimmed] ?: trimmed)
        }

        val normQuery = normalize(trimmed)
        if (normQuery.isEmpty()) return null

        labelToPackage[normQuery]?.let { pkg ->
            return pkg to (packageToLabel[pkg] ?: trimmed)
        }

        val candidates = labelToPackage.entries
        val startsWith = candidates.firstOrNull { it.key.startsWith(normQuery) }
            ?: candidates.firstOrNull { normQuery.startsWith(it.key) }
        if (startsWith != null) {
            return startsWith.value to (packageToLabel[startsWith.value] ?: trimmed)
        }

        val contains = candidates.firstOrNull { it.key.contains(normQuery) || normQuery.contains(it.key) }
        if (contains != null) {
            return contains.value to (packageToLabel[contains.value] ?: trimmed)
        }

        var bestEntry: Map.Entry<String, String>? = null
        var bestScore = Int.MAX_VALUE
        for (entry in candidates) {
            val dist = levenshtein(normQuery, entry.key)
            if (dist < bestScore && dist <= 2) {
                bestScore = dist
                bestEntry = entry
            }
        }
        return bestEntry?.let { it.value to (packageToLabel[it.value] ?: trimmed) }
    }

    suspend fun launchApp(query: String): Pair<Boolean, String> {
        val match = findBestPackage(query)
            ?: return false to "Could not find installed app matching \"$query\""
        val (pkg, label) = match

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

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in a.indices) {
            curr[0] = i + 1
            for (j in b.indices) {
                val cost = if (a[i] == b[j]) 0 else 1
                curr[j + 1] = minOf(curr[j] + 1, prev[j + 1] + 1, prev[j] + cost)
            }
            curr.copyInto(prev)
        }
        return prev[b.length]
    }

    companion object {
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
