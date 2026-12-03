package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AppPackageDao {
    @Query("SELECT * FROM app_package_cache ORDER BY isSensitiveCategory ASC, lastLaunchedAt DESC, appLabel ASC")
    fun observeAll(): Flow<List<AppPackageEntity>>

    @Query("SELECT * FROM app_package_cache")
    suspend fun getAllOnce(): List<AppPackageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(apps: List<AppPackageEntity>)

    @Query("UPDATE app_package_cache SET lastLaunchedAt = :timestamp WHERE packageName = :packageName")
    suspend fun markLaunched(packageName: String, timestamp: Long)

    @Query("UPDATE app_package_cache SET isAllowed = :allowed WHERE packageName = :packageName")
    suspend fun setAllowed(packageName: String, allowed: Boolean)

    @Query("UPDATE app_package_cache SET isTrusted = :trusted WHERE packageName = :packageName")
    suspend fun setTrusted(packageName: String, trusted: Boolean)

    @Query("DELETE FROM app_package_cache")
    suspend fun clearAll()
}

@Dao
interface CommandLogDao {
    @Query("SELECT * FROM command_logs ORDER BY timestamp DESC LIMIT 100")
    fun observeRecent(): Flow<List<CommandLogEntity>>

    @Query("SELECT * FROM command_logs ORDER BY timestamp DESC LIMIT 100")
    suspend fun getRecentOnce(): List<CommandLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: CommandLogEntity)

    @Query("DELETE FROM command_logs WHERE id NOT IN (SELECT id FROM command_logs ORDER BY timestamp DESC LIMIT 100)")
    suspend fun trimOldLogs()

    @Query("DELETE FROM command_logs")
    suspend fun clearAll()
}

@Dao
interface MemoryNoteDao {
    @Query("SELECT * FROM memory_notes ORDER BY createdAt DESC LIMIT 30")
    suspend fun getRecentOnce(): List<MemoryNoteEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(note: MemoryNoteEntity)

    @Query("DELETE FROM memory_notes")
    suspend fun clearAll()
}

@Dao
interface ContactAliasDao {
    @Query("SELECT * FROM contact_aliases ORDER BY alias ASC")
    fun observeAll(): Flow<List<ContactAliasEntity>>

    @Query("SELECT * FROM contact_aliases")
    suspend fun getAllOnce(): List<ContactAliasEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(alias: ContactAliasEntity)

    @Query("UPDATE contact_aliases SET isTrusted = :trusted WHERE id = :id")
    suspend fun setTrusted(id: Long, trusted: Boolean)

    @Query("DELETE FROM contact_aliases WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface ChoiceMemoryDao {
    @Query("SELECT * FROM choice_memory WHERE queryKey = :queryKey AND scope = :scope LIMIT 1")
    suspend fun findChoice(queryKey: String, scope: String): ChoiceMemoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(choice: ChoiceMemoryEntity)

    @Query("DELETE FROM choice_memory")
    suspend fun clearAll()
}

@Dao
interface AppUiKnowledgeDao {
    @Query("SELECT * FROM app_ui_knowledge WHERE packageName = :packageName ORDER BY hitCount DESC, updatedAt DESC")
    suspend fun findForApp(packageName: String): List<AppUiKnowledgeEntity>

    @Query("SELECT * FROM app_ui_knowledge WHERE packageName = :packageName AND featureKey = :featureKey LIMIT 1")
    suspend fun findFeature(packageName: String, featureKey: String): AppUiKnowledgeEntity?

    @Query("SELECT * FROM app_ui_knowledge ORDER BY updatedAt DESC")
    suspend fun getAll(): List<AppUiKnowledgeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: AppUiKnowledgeEntity)

    @Query("DELETE FROM app_ui_knowledge")
    suspend fun clearAll()
}
