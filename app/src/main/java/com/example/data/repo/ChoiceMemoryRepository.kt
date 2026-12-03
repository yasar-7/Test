package com.example.data.repo

import com.example.data.local.ChoiceMemoryDao
import com.example.data.local.ChoiceMemoryEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ChoiceMemoryRepository(private val dao: ChoiceMemoryDao) {

    suspend fun findRememberedChoice(query: String, scope: String): ChoiceMemoryEntity? =
        withContext(Dispatchers.IO) {
            val cleanQuery = normalizeKey(query)
            val cleanScope = normalizeKey(scope)
            if (cleanQuery.isEmpty()) return@withContext null
            dao.findChoice(cleanQuery, cleanScope)
        }

    suspend fun rememberChoice(
        query: String,
        scope: String,
        chosenLabel: String,
        chosenDetail: String
    ) = withContext(Dispatchers.IO) {
        val cleanQuery = normalizeKey(query)
        val cleanScope = normalizeKey(scope)
        if (cleanQuery.isEmpty() || chosenLabel.isBlank()) return@withContext
        val existing = dao.findChoice(cleanQuery, cleanScope)
        dao.upsert(
            ChoiceMemoryEntity(
                id = existing?.id ?: 0L,
                queryKey = cleanQuery,
                scope = cleanScope,
                chosenLabel = chosenLabel.trim(),
                chosenDetail = chosenDetail.trim(),
                hitCount = (existing?.hitCount ?: 0) + 1,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        dao.clearAll()
    }

    private fun normalizeKey(raw: String): String =
        raw.lowercase().trim().replace(Regex("\\s+"), " ")
}
