package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AppPackageDao {
    @Query("SELECT * FROM app_package_cache ORDER BY lastLaunchedAt DESC, appLabel ASC")
    fun observeAll(): Flow<List<AppPackageEntity>>

    @Query("SELECT * FROM app_package_cache")
    suspend fun getAllOnce(): List<AppPackageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(apps: List<AppPackageEntity>)

    @Query("UPDATE app_package_cache SET lastLaunchedAt = :timestamp WHERE packageName = :packageName")
    suspend fun markLaunched(packageName: String, timestamp: Long)

    @Query("DELETE FROM app_package_cache")
    suspend fun clearAll()
}

@Dao
interface CommandLogDao {
    @Query("SELECT * FROM command_logs ORDER BY timestamp DESC LIMIT 50")
    fun observeRecent(): Flow<List<CommandLogEntity>>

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
