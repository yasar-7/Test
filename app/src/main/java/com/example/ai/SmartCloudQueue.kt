package com.example.ai

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

enum class CloudRequestPriority {
    USER_COMMAND,
    BACKGROUND
}

data class QueuedCloudCommand(
    val id: String = java.util.UUID.randomUUID().toString(),
    val commandText: String,
    val enqueuedAtMs: Long = System.currentTimeMillis(),
    val nextRetryAtMs: Long,
    val attemptCount: Int = 1
)

/**
 * Single Cloud Request Queue enforcing:
 * - At most 2 cloud calls in flight simultaneously (Semaphore(2))
 * - Priority gate: delays/skips LOW background calls when the key pool is near budget (>= 60%)
 * - Pending Tier 3 command retry queue that automatically wakes and retries when the earliest key resets.
 */
class SmartCloudQueue {
    private val concurrencyGate = Semaphore(MAX_CONCURRENT_CLOUD_CALLS)
    private val queueScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _inFlightCount = MutableStateFlow(0)
    val inFlightCount: StateFlow<Int> = _inFlightCount.asStateFlow()

    private val _pendingRetryCommands = MutableStateFlow<List<QueuedCloudCommand>>(emptyList())
    val pendingRetryCommands: StateFlow<List<QueuedCloudCommand>> = _pendingRetryCommands.asStateFlow()

    private var retryTimerJob: Job? = null

    @Volatile
    private var retryExecutor: (suspend (String) -> Unit)? = null

    fun attachRetryExecutor(executor: suspend (String) -> Unit) {
        retryExecutor = executor
    }

    /**
     * Runs a cloud operation inside the Semaphore(2) gate.
     * If priority == BACKGROUND and poolIsNearBudget == true, skips/delays immediately so user commands retain budget.
     */
    suspend fun <T> execute(
        priority: CloudRequestPriority,
        poolIsNearBudget: Boolean,
        block: suspend () -> Result<T>
    ): Result<T> {
        if (priority == CloudRequestPriority.BACKGROUND && poolIsNearBudget) {
            return Result.failure(IllegalStateException("Background cloud check deferred: key pool near budget."))
        }
        return concurrencyGate.withPermit {
            _inFlightCount.value = (_inFlightCount.value + 1).coerceAtLeast(1)
            try {
                block()
            } finally {
                _inFlightCount.value = (_inFlightCount.value - 1).coerceAtLeast(0)
            }
        }
    }

    @Synchronized
    fun enqueueRetryWhenReset(
        commandText: String,
        earliestResetMs: Long?,
        nowMs: Long = System.currentTimeMillis()
    ): QueuedCloudCommand {
        val clean = commandText.trim()
        val retryAt = (earliestResetMs ?: (nowMs + 60_000L)).coerceAtLeast(nowMs + 5_000L)
        val existing = _pendingRetryCommands.value.firstOrNull { it.commandText.equals(clean, ignoreCase = true) }
        val entry = if (existing != null) {
            existing.copy(nextRetryAtMs = retryAt, attemptCount = existing.attemptCount + 1)
        } else {
            QueuedCloudCommand(commandText = clean, nextRetryAtMs = retryAt)
        }
        val filtered = _pendingRetryCommands.value.filterNot { it.commandText.equals(clean, ignoreCase = true) }
        _pendingRetryCommands.value = (filtered + entry).take(10)
        scheduleNextRetryTimer()
        return entry
    }

    @Synchronized
    fun clearPendingRetries() {
        _pendingRetryCommands.value = emptyList()
        retryTimerJob?.cancel()
        retryTimerJob = null
    }

    @Synchronized
    fun triggerRetriesNowIfQueued() {
        if (_pendingRetryCommands.value.isEmpty()) return
        retryTimerJob?.cancel()
        retryTimerJob = queueScope.launch {
            drainReadyRetries(forceAll = true)
        }
    }

    @Synchronized
    private fun scheduleNextRetryTimer() {
        retryTimerJob?.cancel()
        val earliest = _pendingRetryCommands.value.minOfOrNull { it.nextRetryAtMs } ?: return
        retryTimerJob = queueScope.launch {
            val waitMs = (earliest - System.currentTimeMillis()).coerceIn(3_000L, 60L * 60L * 1000L)
            delay(waitMs)
            drainReadyRetries(forceAll = false)
        }
    }

    private suspend fun drainReadyRetries(forceAll: Boolean) {
        val now = System.currentTimeMillis()
        val list = _pendingRetryCommands.value
        val (ready, remaining) = if (forceAll) {
            list to emptyList()
        } else {
            list.partition { it.nextRetryAtMs <= now + 500L }
        }
        _pendingRetryCommands.value = remaining
        val exec = retryExecutor
        if (exec != null) {
            for (item in ready) {
                runCatching { exec(item.commandText) }
            }
        }
        if (_pendingRetryCommands.value.isNotEmpty()) {
            scheduleNextRetryTimer()
        }
    }

    companion object {
        const val MAX_CONCURRENT_CLOUD_CALLS = 2
    }
}
