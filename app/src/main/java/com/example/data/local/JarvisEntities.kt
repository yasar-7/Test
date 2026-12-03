package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "app_package_cache")
data class AppPackageEntity(
    @PrimaryKey val packageName: String,
    val appLabel: String,
    val normalizedLabel: String,
    val lastLaunchedAt: Long = 0L,
    val isAllowed: Boolean = true,
    val isSensitiveCategory: Boolean = false,
    val isTrusted: Boolean = false
)

@Entity(tableName = "command_logs")
data class CommandLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestamp: Long = System.currentTimeMillis(),
    val commandText: String,
    val rawRecognizedText: String = "",
    val detectedLanguage: String = "en",
    val normalizedText: String = "",
    val activePackage: String,
    val filteredNodeTree: String = "",
    val sentPromptJson: String = "",
    val planJson: String = "",
    val actionsJson: String,
    val stepResultsText: String = "",
    val stepTimelineText: String = "",
    val engineUsed: String = "",
    val keyUsedLabel: String = "",
    val modelUsed: String = "",
    val candidatesSummary: String = "",
    val userChoice: String = "",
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

@Entity(tableName = "contact_aliases")
data class ContactAliasEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val alias: String,
    val normalizedAlias: String,
    val displayName: String,
    val phoneNumber: String,
    val isTrusted: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "choice_memory",
    indices = [Index(value = ["queryKey", "scope"], unique = true)]
)
data class ChoiceMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val queryKey: String,
    val scope: String,
    val chosenLabel: String,
    val chosenDetail: String = "",
    val hitCount: Int = 1,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "app_ui_knowledge",
    indices = [Index(value = ["packageName", "featureKey"], unique = true)]
)
data class AppUiKnowledgeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val packageName: String,
    val featureKey: String,
    val targetLabel: String,
    val viewId: String = "",
    val centerX: Int = 0,
    val centerY: Int = 0,
    val layoutHint: String = "",
    val hitCount: Int = 1,
    val updatedAt: Long = System.currentTimeMillis()
)
