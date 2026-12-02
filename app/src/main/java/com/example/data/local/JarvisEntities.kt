package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "app_package_cache")
data class AppPackageEntity(
    @PrimaryKey val packageName: String,
    val appLabel: String,
    val normalizedLabel: String,
    val lastLaunchedAt: Long = 0L
)

@Entity(tableName = "command_logs")
data class CommandLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestamp: Long = System.currentTimeMillis(),
    val commandText: String,
    val activePackage: String,
    val actionsJson: String,
    val spokenReply: String,
    val succeeded: Boolean,
    val durationMs: Long,
    val usedScreenshot: Boolean = false,
    val errorMessage: String? = null
)

@Entity(tableName = "memory_notes")
data class MemoryNoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val content: String,
    val createdAt: Long = System.currentTimeMillis()
)
