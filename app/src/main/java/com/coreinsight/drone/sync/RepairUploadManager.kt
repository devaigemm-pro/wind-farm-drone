package com.coreinsight.drone.sync

import android.content.Context
import com.coreinsight.drone.data.local.dao.RepairSyncQueueDao
import com.coreinsight.drone.data.local.entity.RepairSyncQueueEntity
import com.coreinsight.drone.domain.repository.RepairRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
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
    @ApplicationContext private val appContext: Context
) {

    private val _state = MutableStateFlow(UploadState.IDLE)
    val state: StateFlow<UploadState> = _state.asStateFlow()

    /** Number of queue ROWS still reprocessable (pending or failed-with-retries-left). */
    fun pendingCountFlow(): Flow<Int> = queueDao.getPendingCountFlow()

    /**
     * Number of PHOTOS (not rows) still to sync: counts only register_photo ops that are
     * reprocessable (pending or failed with retries left). One row per photo, so this is the
     * count the UI should show ("N fotos por cargar y enlazar").
     */
    fun pendingPhotoCountFlow(): Flow<Int> = queueDao.getPendingPhotoCountFlow()

    /** Number of photos that failed definitively (register_photo, retries exhausted). */
    fun failedPhotoCountFlow(): Flow<Int> = queueDao.getFailedCountFlow()

    private var job: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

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
            _state.value = UploadState.UPLOADING
            try {
                processQueue()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = UploadState.ERROR
            } finally {
                if (_state.value == UploadState.UPLOADING) _state.value = UploadState.IDLE
            }
        }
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
            if (networkMonitor.isOnline.value && unusableProbes < MAX_UNUSABLE_PROBES &&
                !networkMonitor.probeUsable()
            ) {
                unusableProbes++
                _state.value = UploadState.WAITING_FOR_NETWORK
                delay(PROBE_RETRY_DELAY_MS)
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

            if (completedThisPass == 0) {
                passesWithoutProgress++
                if (passesWithoutProgress >= MAX_STALLED_PASSES) {
                    _state.value = UploadState.ERROR
                    // Don't die silently: hand off to WorkManager to retry when the
                    // network is genuinely available (survives app close too).
                    RepairSyncWorker.triggerImmediateSync(appContext)
                    break
                }
                delay(1500)
            } else {
                passesWithoutProgress = 0
            }
        }
    }

    /** @return true when the item completed successfully. */
    private suspend fun processItem(item: RepairSyncQueueEntity): Boolean {
        // A local file that no longer exists can never be uploaded — drop it.
        val needsFile = item.operationType == "upload_photo" || item.operationType == "upload_thumbnail"
        val filePath = if (item.operationType == "upload_thumbnail") item.thumbnailLocalPath else item.localFilePath
        if (needsFile && (filePath == null || !File(filePath).exists())) {
            queueDao.markCompleted(item.id)
            return false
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

        queueDao.markUploading(item.id)

        val result = when (item.operationType) {
            "upload_photo" -> repairRepository.uploadRepairPhoto(
                item.localFilePath!!, item.storagePath!!
            ).map { }
            "upload_thumbnail" -> repairRepository.uploadRepairPhoto(
                item.thumbnailLocalPath!!, item.thumbnailStoragePath!!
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
            if (item.retryCount < item.maxRetries) delay(calculateBackoff(item.retryCount))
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
