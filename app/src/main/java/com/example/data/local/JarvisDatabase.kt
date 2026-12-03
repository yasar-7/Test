package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        AppPackageEntity::class,
        CommandLogEntity::class,
        MemoryNoteEntity::class,
        ContactAliasEntity::class,
        ChoiceMemoryEntity::class,
        AppUiKnowledgeEntity::class
    ],
    version = 5,
    exportSchema = false
)
abstract class JarvisDatabase : RoomDatabase() {
    abstract fun appPackageDao(): AppPackageDao
    abstract fun commandLogDao(): CommandLogDao
    abstract fun memoryNoteDao(): MemoryNoteDao
    abstract fun contactAliasDao(): ContactAliasDao
    abstract fun choiceMemoryDao(): ChoiceMemoryDao
    abstract fun appUiKnowledgeDao(): AppUiKnowledgeDao

    companion object {
        @Volatile
        private var INSTANCE: JarvisDatabase? = null

        fun getInstance(context: Context): JarvisDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    JarvisDatabase::class.java,
                    "jarvis_local.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
