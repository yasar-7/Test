package com.example.data.repo

import com.example.data.local.CommandLogDao
import com.example.data.local.CommandLogEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

class CommandHistoryRepository(private val dao: CommandLogDao) {
    val recentLogs: Flow<List<CommandLogEntity>> = dao.observeRecent()

    suspend fun record(log: CommandLogEntity) = withContext(Dispatchers.IO) {
        dao.insert(log)
        dao.trimOldLogs()
    }

    suspend fun getRecentSnapshot(): List<CommandLogEntity> = withContext(Dispatchers.IO) {
        dao.getRecentOnce()
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        dao.clearAll()
    }
}
