package com.coreinsight.drone.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Shared drain engine for the offline photo queues (cleaning, hoist-cert).
 *
 * Owns the loop that every queue had copied verbatim: wait for network, weak-network probe,
 * batch + retryable fetch, throttling, stall detection with hand-off to WorkManager, the
 * "sync now" wake-up ([forceSync]) and the retry backoff. Each queue only supplies its DAO
 * access and the domain-specific [processItem].
 *
 * Subclasses MUST call [startAutoDrain] from their own `init` block (after their properties
 * are initialized), never rely on this class's constructor to do it.
 */
abstract class OfflineQueueProcessor<T : Any>(
    private val networkMonitor: NetworkMonitor,
    ioDispatcher: CoroutineDispatcher
) {
    private val _state = MutableStateFlow(UploadState.IDLE)
    val state: StateFlow<UploadState> = _state.asStateFlow()

    private var job: Job? = null
    private val scope = CoroutineScope(ioDispatcher + SupervisorJob())

    /** One-shot wake-up for a drain that is sleeping (retry backoff / probe wait). See [forceSync]. */
    private val kick = Channel<Unit>(Channel.CONFLATED)

    /**
     * Set by a manual sync: for the current pass, skip the weak-network probe and the retry
     * pauses so every pending item is attempted right now. Cleared when the pass ends.
     */
    @Volatile private var forceRetry = false

    /** Rows left in 'uploading' by a dead session → back to 'pending'. */
    protected abstract suspend fun resetStuckUploading()
    protected abstract suspend fun pendingBatch(limit: Int): List<T>
    protected abstract suspend fun retryable(): List<T>
    protected abstract suspend fun pendingCount(): Int
    protected abstract fun idOf(item: T): Long

    /** Processes one queue row. @return true when the item completed successfully. */
    protected abstract suspend fun processItem(item: T): Boolean

    /** OS-level safety net (WorkManager, CONNECTED constraint). */
    protected abstract fun handOffToWorkManager()

    /** Drain right away if online with pending rows, and again on every reconnection. */
    protected fun startAutoDrain() {
        scope.launch {
            if (networkMonitor.isOnline.value && pendingCount() > 0) startProcessing()
            networkMonitor.isOnline.collect { online ->
                if (online) startProcessing()
            }
        }
    }

    /** Start draining the queue. No-op if already running. */
    fun startProcessing() {
        if (job?.isActive == true) return
        job = scope.launch {
            kick.tryReceive() // drop a stale wake-up from a previous run
            _state.value = UploadState.UPLOADING
            try {
                processQueue()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = UploadState.ERROR
            } finally {
                forceRetry = false
                if (_state.value == UploadState.UPLOADING) _state.value = UploadState.IDLE
            }
        }
    }

    /**
     * Manual "sync now" (the sync button). If no drain is running, start one. If one is already
     * running but sleeping (retry backoff, weak-network probe wait), wake it so it retries right
     * away, skipping the probe and the retry pauses for that pass. A transfer already in
     * progress is never interrupted.
     */
    fun forceSync() {
        forceRetry = true
        if (job?.isActive == true) kick.trySend(Unit) else startProcessing()
    }

    fun stopProcessing() {
        job?.cancel()
        job = null
        _state.value = UploadState.IDLE
    }

    /** Sleep up to [ms], waking early when the user presses "sync now". */
    protected suspend fun pause(ms: Long) {
        if (forceRetry) return
        withTimeoutOrNull(ms) { kick.receive() }
    }

    protected fun calculateBackoff(retryCount: Int): Long {
        val delay = BASE_BACKOFF_MS * (1L shl retryCount.coerceAtMost(5))
        return delay.coerceAtMost(MAX_BACKOFF_MS)
    }

    // Complejidad heredada (lógica movida sin cambios desde los managers duplicados). Partir en pasos en un refactor aparte.
    @Suppress("CyclomaticComplexMethod", "ComplexCondition", "LoopWithTooManyJumpStatements")
    private suspend fun processQueue() {
        // Rescatar ítems huérfanos en 'uploading' de una sesión previa muerta antes de drenar.
        resetStuckUploading()
        var passesWithoutProgress = 0
        // Validated network but weak/intermittent: back off briefly instead of failing by
        // timeout. Capped so a false-negative probe can't stall forever.
        var unusableProbes = 0
        while (true) {
            if (!networkMonitor.isOnline.value) {
                _state.value = UploadState.WAITING_FOR_NETWORK
                networkMonitor.isOnline.first { it }
                _state.value = UploadState.UPLOADING
            }
            if (!forceRetry && networkMonitor.isOnline.value && unusableProbes < MAX_UNUSABLE_PROBES &&
                !networkMonitor.probeUsable()
            ) {
                unusableProbes++
                _state.value = UploadState.WAITING_FOR_NETWORK
                pause(PROBE_RETRY_DELAY_MS)
                _state.value = UploadState.UPLOADING
                continue
            }
            unusableProbes = 0
            val toProcess = (pendingBatch(BATCH_SIZE) + retryable()).distinctBy { idOf(it) }
            if (toProcess.isEmpty()) {
                _state.value = UploadState.COMPLETED
                break
            }
            var completedThisPass = 0
            for (item in toProcess) {
                if (!networkMonitor.isOnline.value) break
                if (processItem(item)) completedThisPass++
                delay(THROTTLE_DELAY_MS)
            }
            forceRetry = false // the forced pass is over; back to normal pacing
            if (completedThisPass == 0) {
                passesWithoutProgress++
                if (passesWithoutProgress >= MAX_STALLED_PASSES) {
                    _state.value = UploadState.ERROR
                    // Don't die silently: WorkManager retries when the network is really back.
                    handOffToWorkManager()
                    break
                }
                pause(STALL_PAUSE_MS)
            } else {
                passesWithoutProgress = 0
            }
        }
    }

    private companion object {
        const val BATCH_SIZE = 10
        const val THROTTLE_DELAY_MS = 200L
        const val BASE_BACKOFF_MS = 1000L
        const val MAX_BACKOFF_MS = 30_000L
        const val MAX_STALLED_PASSES = 3
        const val STALL_PAUSE_MS = 1500L

        /** Max consecutive "validated but not usable" probes before we upload anyway. */
        const val MAX_UNUSABLE_PROBES = 3

        /** Wait between probes while the network is validated but not usable. */
        const val PROBE_RETRY_DELAY_MS = 2000L
    }
}
