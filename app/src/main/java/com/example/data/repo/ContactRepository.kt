package com.example.data.repo

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.example.ai.TanglishNormalizer
import com.example.data.local.ContactAliasDao
import com.example.data.local.ContactAliasEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

data class ContactMatch(
    val displayName: String,
    val phoneNumber: String,
    val isTrusted: Boolean = false,
    val confidence: Float = 1.0f
)

sealed class ContactResolution {
    data class Exact(val match: ContactMatch) : ContactResolution()
    data class Ambiguous(val candidates: List<ContactMatch>) : ContactResolution()
    data object NotFound : ContactResolution()
}

class ContactRepository(
    private val context: Context,
    private val aliasDao: ContactAliasDao
) {
    val aliases: Flow<List<ContactAliasEntity>> = aliasDao.observeAll()

    suspend fun upsertAlias(
        alias: String,
        displayName: String,
        phoneNumber: String,
        isTrusted: Boolean,
        existingId: Long = 0L
    ) = withContext(Dispatchers.IO) {
        val cleanAlias = alias.trim()
        val cleanPhone = phoneNumber.trim()
        if (cleanAlias.isEmpty() || cleanPhone.isEmpty()) return@withContext
        aliasDao.upsert(
            ContactAliasEntity(
                id = existingId,
                alias = cleanAlias,
                normalizedAlias = cleanAlias.lowercase().trim(),
                displayName = displayName.trim().ifBlank { cleanAlias },
                phoneNumber = cleanPhone,
                isTrusted = isTrusted,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun setAliasTrusted(id: Long, trusted: Boolean) = withContext(Dispatchers.IO) {
        aliasDao.setTrusted(id, trusted)
    }

    suspend fun deleteAlias(id: Long) = withContext(Dispatchers.IO) {
        aliasDao.deleteById(id)
    }

    suspend fun resolveContact(query: String): ContactResolution = withContext(Dispatchers.IO) {
        val cleaned = query.trim()
        if (cleaned.isEmpty()) return@withContext ContactResolution.NotFound

        val digitsOnly = cleaned.filter { it.isDigit() || it == '+' }
        if (digitsOnly.length >= 3 && cleaned.count { it.isLetter() } <= 1) {
            return@withContext ContactResolution.Exact(
                ContactMatch(displayName = digitsOnly, phoneNumber = digitsOnly, isTrusted = false, confidence = 1.0f)
            )
        }

        val expandedQueries = TanglishNormalizer.expandFamilyAliasQuery(cleaned)
            .map { it.lowercase().trim() }
        val phoneticQueries = expandedQueries.map { TanglishNormalizer.phoneticKey(it) }.filter { it.length >= 3 }

        // 1. Check user-defined Contact Aliases first (Appa/Dad, Amma/Mom, Boss, etc.)
        val savedAliases = aliasDao.getAllOnce()
        val exactAliasMatches = savedAliases.filter { a ->
            expandedQueries.any { q -> a.normalizedAlias == q || a.displayName.lowercase() == q }
        }
        if (exactAliasMatches.size == 1) {
            val a = exactAliasMatches.first()
            return@withContext ContactResolution.Exact(
                ContactMatch(a.displayName, a.phoneNumber, a.isTrusted, confidence = 1.0f)
            )
        } else if (exactAliasMatches.size > 1) {
            return@withContext ContactResolution.Ambiguous(
                exactAliasMatches.take(5).map { ContactMatch(it.displayName, it.phoneNumber, it.isTrusted, confidence = 0.8f) }
            )
        }

        val partialAliasMatches = savedAliases.filter { a ->
            expandedQueries.any { q ->
                a.normalizedAlias.contains(q) || q.contains(a.normalizedAlias) || a.displayName.lowercase().contains(q)
            }
        }
        if (partialAliasMatches.size == 1) {
            val a = partialAliasMatches.first()
            return@withContext ContactResolution.Exact(
                ContactMatch(a.displayName, a.phoneNumber, a.isTrusted, confidence = 0.88f)
            )
        } else if (partialAliasMatches.size > 1) {
            return@withContext ContactResolution.Ambiguous(
                partialAliasMatches.take(5).map { ContactMatch(it.displayName, it.phoneNumber, it.isTrusted, confidence = 0.72f) }
            )
        }

        // 2. Check Android ContactsContract if READ_CONTACTS is granted
        val hasContacts = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasContacts) return@withContext ContactResolution.NotFound

        val scored = mutableListOf<ContactMatch>()
        val seenNumbers = mutableSetOf<String>()

        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                null,
                null,
                null
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIdx)?.trim().orEmpty()
                    val number = cursor.getString(numIdx)?.trim().orEmpty()
                    if (name.isEmpty() || number.isEmpty()) continue
                    val normNum = number.filter { it.isDigit() || it == '+' }
                    if (!seenNumbers.add("$name:$normNum")) continue

                    val lower = name.lowercase()
                    val phon = TanglishNormalizer.phoneticKey(lower)
                    val score = when {
                        expandedQueries.any { it == lower } -> 1.0f
                        expandedQueries.any { lower.startsWith(it) } -> 0.88f
                        expandedQueries.any { lower.contains(it) || it.contains(lower) } -> 0.76f
                        phoneticQueries.any { phon.isNotEmpty() && (phon == it || phon.contains(it)) } -> 0.72f
                        else -> 0f
                    }
                    if (score > 0f) {
                        scored.add(
                            ContactMatch(
                                displayName = name,
                                phoneNumber = number,
                                isTrusted = false,
                                confidence = score
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
        }

        val topPool = scored.sortedByDescending { it.confidence }.take(5)
        return@withContext when {
            topPool.isEmpty() -> ContactResolution.NotFound
            topPool.size == 1 -> ContactResolution.Exact(topPool.first())
            else -> ContactResolution.Ambiguous(topPool)
        }
    }
}
