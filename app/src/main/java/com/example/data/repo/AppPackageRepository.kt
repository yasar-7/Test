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
    // Lightweight in-memory lookup table: normalizedLabel -> packageName
    private val labelToPackage = ConcurrentHashMap<String, String>()
    private val packageToLabel = ConcurrentHashMap<String, String>()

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

        val existingTimestamps = dao.getAllOnce().associate { it.packageName to it.lastLaunchedAt }
        val entities = resolveInfos
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null
                val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
                if (label.isEmpty()) return@mapNotNull null
                AppPackageEntity(
                    packageName = pkg,
                    appLabel = label,
                    normalizedLabel = normalize(label),
                    lastLaunchedAt = existingTimestamps[pkg] ?: 0L
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.appLabel.lowercase() }

        dao.clearAll()
        dao.upsertAll(entities)
        populateMemoryCache(entities)
        entities.size
    }

    private fun populateMemoryCache(items: List<AppPackageEntity>) {
        labelToPackage.clear()
        packageToLabel.clear()
        items.forEach { entity ->
            labelToPackage[entity.normalizedLabel] = entity.packageName
            packageToLabel[entity.packageName] = entity.appLabel
        }
    }

    suspend fun findBestPackage(query: String): Pair<String, String>? {
        if (labelToPackage.isEmpty()) {
            ensureIndexed()
        }
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return null

        // Direct package name match
        if (packageToLabel.containsKey(trimmed)) {
            return trimmed to (packageToLabel[trimmed] ?: trimmed)
        }

        val normQuery = normalize(trimmed)
        if (normQuery.isEmpty()) return null

        // 1. Exact normalized match
        labelToPackage[normQuery]?.let { pkg ->
            return pkg to (packageToLabel[pkg] ?: trimmed)
        }

        // 2. Prefix or substring match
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

        // 3. Fallback fuzzy edit-distance match for short app names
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

    fun getTopAppHints(limit: Int = 24): String {
        return packageToLabel.values.take(limit).joinToString(", ")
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
}
