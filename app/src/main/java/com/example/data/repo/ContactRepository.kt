package com.example.data.repo

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.example.data.local.ContactAliasDao
import com.example.data.local.ContactAliasEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

data class ContactMatch(
    val displayName: String,
    val phoneNumber: String,
    val isTrusted: Boolean = false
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
                ContactMatch(displayName = digitsOnly, phoneNumber = digitsOnly, isTrusted = false)
            )
        }

        val normQuery = cleaned.lowercase().trim()

        // 1. Check user-defined Contact Aliases first (Dad, Amma, Boss, etc.)
        val savedAliases = aliasDao.getAllOnce()
        val exactAliasMatches = savedAliases.filter { it.normalizedAlias == normQuery }
        if (exactAliasMatches.size == 1) {
            val a = exactAliasMatches.first()
            return@withContext ContactResolution.Exact(
                ContactMatch(a.displayName, a.phoneNumber, a.isTrusted)
            )
        } else if (exactAliasMatches.size > 1) {
            return@withContext ContactResolution.Ambiguous(
                exactAliasMatches.map { ContactMatch(it.displayName, it.phoneNumber, it.isTrusted) }
            )
        }

        val partialAliasMatches = savedAliases.filter {
            it.normalizedAlias.contains(normQuery) ||
                normQuery.contains(it.normalizedAlias) ||
                it.displayName.lowercase().contains(normQuery)
        }
        if (partialAliasMatches.size == 1) {
            val a = partialAliasMatches.first()
            return@withContext ContactResolution.Exact(
                ContactMatch(a.displayName, a.phoneNumber, a.isTrusted)
            )
        } else if (partialAliasMatches.size > 1) {
            return@withContext ContactResolution.Ambiguous(
                partialAliasMatches.map { ContactMatch(it.displayName, it.phoneNumber, it.isTrusted) }
            )
        }

        // 2. Check Android ContactsContract if READ_CONTACTS is granted
        val hasContacts = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasContacts) return@withContext ContactResolution.NotFound

        val exactMatches = mutableListOf<ContactMatch>()
        val partialMatches = mutableListOf<ContactMatch>()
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
                    val match = ContactMatch(displayName = name, phoneNumber = number, isTrusted = false)
                    if (lower == normQuery) {
                        exactMatches.add(match)
                    } else if (lower.contains(normQuery) || normQuery.contains(lower)) {
                        partialMatches.add(match)
                    }
                }
            }
        } catch (_: Exception) {
        }

        val finalPool = if (exactMatches.isNotEmpty()) exactMatches else partialMatches
        return@withContext when {
            finalPool.isEmpty() -> ContactResolution.NotFound
            finalPool.size == 1 -> ContactResolution.Exact(finalPool.first())
            else -> ContactResolution.Ambiguous(finalPool.take(4))
        }
    }
}
