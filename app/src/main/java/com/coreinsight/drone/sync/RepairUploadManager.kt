package com.coreinsight.drone.sync

import com.coreinsight.drone.di.IoDispatcher

import android.content.Context
import com.coreinsight.drone.data.local.dao.RepairSyncQueueDao
import com.coreinsight.drone.data.local.entity.RepairSyncQueueEntity
import com.coreinsight.drone.domain.repository.RepairRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Processes the offline repair-photo queue when connectivity is available.
 *
 * Mirrors the drone-side [UploadManager] but for the repair domain: each
 * captured/imported repair photo is persisted locally and enqueued first,
 * then this manager uploads the file (+thumbnail) and registers the DB row
 * with exponential backoff. Guarantees zero data loss with no network.
 */
@Singleton
class RepairUploadManager @Inject constructor(
    private val queueDao: RepairSyncQueueDao,
    private val repairRepository: RepairRepository,
    private val networkMonitor: NetworkMonitor,
    @ApplicationContext private val appContext: Context,
    @IoDispatcher ioDispatcher: CoroutineDispatcher
) {

    private val _state = MutableStateFlow(UploadState.IDLE)
    val state: StateFlow<UploadState> = _state.asStateFlow()

    /** Number of queue ROWS still reprocessable (pending or failed — reintento perpetuo). */
    fun pendingCountFlow(): Flow<Int> = queueDao.getPendingCountFlow()

    /**
     * Number of PHOTOS (not rows) still to sync: counts only register_photo ops that are
     * reprocessable (pending or failed). Con reintento perpetuo toda failed sigue
     * reprocesándose. One row per photo, so this is the count the UI should show
     * ("N fotos por cargar y enlazar").
     */
    fun pendingPhotoCountFlow(): Flow<Int> = queueDao.getPendingPhotoCountFlow()

    private var job: Job? = null
    private val scope = CoroutineScope(ioDispatcher + SupervisorJob())

    /** One-shot wake-up for a drain that is sleeping (retry backoff / probe wait). See [forceSync]. */
    private val kick = Channel<Unit>(Channel.CONFLATED)

    /**
     * Set by a manual sync: for the current pass, skip the weak-network probe and the retry
     * pauses so every pending item is attempted right now. Cleared when the pass ends.
     */
    @Volatile private var forceRetry = false

    init {
        scope.launch {
            // Arrancar de inmediato si ya hay red y cola pendiente (p.ej. reabrir la app online).
            if (networkMonitor.isOnline.value && queueDao.getPendingCount() > 0) startProcessing()
            // Y drenar cada vez que se (re)gana conectividad.
            networkMonitor.isOnline.collect { online ->
                if (online) startProcessing()
            }
        }
    }

    /** Start draining the queue. No-op if already running. */
    fun startProcessing() {
        if (job?.isActive == true) return
        job = scope.launch {
            kick.tryReceive()   // drop a stale wake-up from a previous run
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

    /** Sleep up to [ms], waking early when the user presses "sync now". */
    private suspend fun pause(ms: Long) {
        if (forceRetry) return
        withTimeoutOrNull(ms) { kick.receive() }
    }

    fun stopProcessing() {
        job?.cancel()
        job = null
        _state.value = UploadState.IDLE
    }

    private suspend fun processQueue() {
        // Rescatar ítems huérfanos en 'uploading' de una sesión previa muerta antes de drenar.
        // Es seguro: upload/register son idempotentes (toleran 409).
        queueDao.resetStuckUploading()

        var passesWithoutProgress = 0
        // Consecutive times the network was validated but the probe said it's not actually
        // usable (weak/intermittent/captive portal). We back off briefly rather than hammering
        // the upload and failing by timeout. Capped so a false-negative probe can't stall
        // forever — after the cap we let the normal upload path run and rely on its retries.
        var unusableProbes = 0

        while (true) {
            if (!networkMonitor.isOnline.value) {
                _state.value = UploadState.WAITING_FOR_NETWORK
                networkMonitor.isOnline.first { it }
                _state.value = UploadState.UPLOADING
            }

            // Validated network but weak/intermittent? Wait instead of uploading and timing
            // out. Bounded: after MAX_UNUSABLE_PROBES we proceed and let retries handle it.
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

            val pending = queueDao.getPendingBatch(BATCH_SIZE)
            val retryable = queueDao.getRetryable()
            val toProcess = (pending + retryable).distinctBy { it.id }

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
            forceRetry = false   // the forced pass is over; back to normal pacing
            if (completedThisPass == 0) {
                passesWithoutProgress++
                if (passesWithoutProgress >= MAX_STALLED_PASSES) {
                    _state.value = UploadState.ERROR
                    // Don't die silently: hand off to WorkManager to retry when the
                    // network is genuinely available (survives app close too).
                    RepairSyncWorker.triggerImmediateSync(appContext)
                    break
                }
                pause(1500)
            } else {
                passesWithoutProgress = 0
            }
        }
    }

    /** @return true when the item completed successfully. */
    private suspend fun processItem(item: RepairSyncQueueEntity): Boolean {
        // Handle a missing local file per operation type:
        //  • upload_thumbnail is BEST-EFFORT — the thumbnail is optional and the UI can fall
        //    back to the full image, so a missing thumb file is safely skipped (completed).
        //  • upload_photo is the PRIMARY binary — if its file is gone the photo can never be
        //    uploaded and would leave a registered DB row WITHOUT a binary (a 404 "gray"
        //    thumbnail that "never syncs"). That is a real failure, NOT a success: mark it
        //    failed so it stays visible as not-synced (and keeps being retried) instead of
        //    being silently dropped as completed.
        val thumbPath = item.thumbnailLocalPath
        val fullPath = item.localFilePath
        when (item.operationType) {
            "upload_thumbnail" -> {
                if (thumbPath == null || !File(thumbPath).exists()) {
                    queueDao.markCompleted(item.id)   // optional → safe to skip
                    return false
                }
            }
            "upload_photo" -> {
                if (fullPath == null || !File(fullPath).exists()) {
                    // Never mark completed: a photo without its binary is an error, not a
                    // success. Keep it visible/pending with backoff (reintento perpetuo).
                    queueDao.markFailed(item.id, "Local photo file missing: $fullPath")
                    pause(calculateBackoff(item.retryCount))
                    return false
                }
            }
        }

        // Hold back the finalize until every photo of this repair has synced, so the
        // repair is never marked completed on the server with photos still missing.
        if (item.operationType == "finalize_repair") {
            val remaining = queueDao.getUnsyncedPhotoOpsForRepair(item.repairId)
            if (remaining > 0) {
                // Not an error — just defer. Reset to pending so it's retried next pass,
                // without consuming a retry attempt.
                queueDao.update(item.copy(status = "pending"))
                return false
            }
        }

        // Hold back register_photo until this photo's file (and thumbnail) are really uploaded,
        // so a DB row is never registered without its binary (weak network: heavy upload
        // fails, tiny JSON register passes). A thumbnail skipped for a missing local file is
        // 'completed' by design and does not block.
        if (item.operationType == "register_photo") {
            val remaining = queueDao.getUnsyncedUploadsForPhoto(
                item.repairId, item.storagePath ?: "", item.thumbnailStoragePath ?: ""
            )
            if (remaining > 0) {
                // Not an error — defer without consuming a retry attempt.
                queueDao.update(item.copy(status = "pending"))
                return false
            }
        }

        queueDao.markUploading(item.id)

        val result = when (item.operationType) {
            "upload_photo" -> repairRepository.uploadRepairPhoto(
                requireNotNull(item.localFilePath) { "upload_photo sin localFilePath (id=${item.id})" },
                requireNotNull(item.storagePath) { "upload_photo sin storagePath (id=${item.id})" }
            ).map { }
            "upload_thumbnail" -> repairRepository.uploadRepairPhoto(
                requireNotNull(item.thumbnailLocalPath) { "upload_thumbnail sin thumbnailLocalPath (id=${item.id})" },
                requireNotNull(item.thumbnailStoragePath) { "upload_thumbnail sin thumbnailStoragePath (id=${item.id})" }
            ).map { }
            "register_photo" -> repairRepository.registerStagePhoto(
                repairId = item.repairId,
                repairStageId = item.repairStageId,
                stageCode = item.stageCode,
                storagePath = item.storagePath ?: "",
                thumbnailPath = item.thumbnailStoragePath,
                filename = item.filename,
                captureOrder = item.captureOrder,
                capturedAt = item.capturedAt,
                metadata = null
            )
            "finalize_repair" -> repairRepository.finalizeRepair(
                repairId = item.repairId,
                workOrderId = item.workOrderId ?: ""
            )
            else -> Result.failure(Exception("Unknown operation: ${item.operationType}"))
        }

        return if (result.isSuccess) {
            queueDao.markCompleted(item.id)
            true
        } else {
            queueDao.markFailed(item.id, result.exceptionOrNull()?.message)
            // Reintento perpetuo: siempre aplicamos backoff (cap a MAX_BACKOFF_MS = 30s).
            // Ya no hay tope de reintentos; el loop caliente lo evita MAX_STALLED_PASSES
            // (delega en el WorkManager periódico) y el cap del backoff.
            pause(calculateBackoff(item.retryCount))
            false
        }
    }

    private fun calculateBackoff(retryCount: Int): Long {
        val delay = BASE_BACKOFF_MS * (1L shl retryCount.coerceAtMost(5))
        return delay.coerceAtMost(MAX_BACKOFF_MS)
    }

    /**
     * Persist a repair photo op into the queue (upload file + thumbnail + register).
     * Called right after the photo is written locally, so nothing is lost offline.
     * Auto-starts draining if online.
     */
    suspend fun enqueue(
        repairId: String,
        repairStageId: String,
        stageCode: String,
        captureOrder: Int,
        localFilePath: String,
        storagePath: String,
        thumbnailLocalPath: String?,
        thumbnailStoragePath: String?,
        filename: String,
        capturedAt: String?
    ) {
        queueDao.insert(
            RepairSyncQueueEntity(
                operationType = "upload_photo",
                repairId = repairId,
                repairStageId = repairStageId,
                stageCode = stageCode,
                captureOrder = captureOrder,
                localFilePath = localFilePath,
                storagePath = storagePath,
                thumbnailLocalPath = thumbnailLocalPath,
                thumbnailStoragePath = thumbnailStoragePath,
                filename = filename,
                capturedAt = capturedAt
            )
        )

        if (thumbnailLocalPath != null && thumbnailStoragePath != null) {
            queueDao.insert(
                RepairSyncQueueEntity(
                    operationType = "upload_thumbnail",
                    repairId = repairId,
                    repairStageId = repairStageId,
                    stageCode = stageCode,
                    captureOrder = captureOrder,
                    localFilePath = null,
                    storagePath = null,
                    thumbnailLocalPath = thumbnailLocalPath,
                    thumbnailStoragePath = thumbnailStoragePath,
                    filename = filename,
                    capturedAt = capturedAt
                )
            )
        }

        queueDao.insert(
            RepairSyncQueueEntity(
                operationType = "register_photo",
                repairId = repairId,
                repairStageId = repairStageId,
                stageCode = stageCode,
                captureOrder = captureOrder,
                localFilePath = localFilePath,
                storagePath = storagePath,
                thumbnailLocalPath = null,
                thumbnailStoragePath = thumbnailStoragePath,
                filename = filename,
                capturedAt = capturedAt
            )
        )

        // OS-level safety net: drains when CONNECTED even if the app is closed.
        RepairSyncWorker.triggerImmediateSync(appContext)
        if (networkMonitor.isOnline.value) startProcessing()
    }

    /**
     * Enqueue the "finalize repair" op. It is processed only after every photo
     * of the repair has synced (see [processItem]). Safe to call offline —
     * it drains automatically once connectivity returns.
     */
    suspend fun enqueueFinalize(repairId: String, workOrderId: String) {
        queueDao.insert(
            RepairSyncQueueEntity(
                operationType = "finalize_repair",
                repairId = repairId,
                repairStageId = "",
                workOrderId = workOrderId,
                stageCode = "",
                captureOrder = 0,
                localFilePath = null,
                storagePath = null,
                thumbnailLocalPath = null,
                thumbnailStoragePath = null,
                filename = "",
                capturedAt = null
            )
        )
        RepairSyncWorker.triggerImmediateSync(appContext)
        if (networkMonitor.isOnline.value) startProcessing()
    }

    suspend fun clearCompleted() = queueDao.clearCompleted()

    companion object {
        private const val BATCH_SIZE = 10
        private const val THROTTLE_DELAY_MS = 200L
        private const val BASE_BACKOFF_MS = 1000L
        private const val MAX_BACKOFF_MS = 30_000L
        private const val MAX_STALLED_PASSES = 3
        /** Max consecutive "validated but not usable" probes before we upload anyway. */
        private const val MAX_UNUSABLE_PROBES = 3
        /** Wait between probes while the network is validated but not usable. */
        private const val PROBE_RETRY_DELAY_MS = 2000L
    }
}
