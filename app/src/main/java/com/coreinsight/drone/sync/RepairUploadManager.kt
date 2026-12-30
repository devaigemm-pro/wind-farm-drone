package com.coreinsight.drone.sync

import android.content.Context
import com.coreinsight.drone.data.local.dao.RepairSyncQueueDao
import com.coreinsight.drone.data.local.entity.RepairSyncQueueEntity
import com.coreinsight.drone.di.IoDispatcher
import com.coreinsight.drone.domain.repository.RepairRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow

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
) : OfflineQueueProcessor<RepairSyncQueueEntity>(networkMonitor, ioDispatcher) {

    /** Number of queue ROWS still reprocessable (pending or failed — reintento perpetuo). */
    fun pendingCountFlow(): Flow<Int> = queueDao.getPendingCountFlow()

    /**
     * Number of PHOTOS (not rows) still to sync: counts only register_photo ops that are
     * reprocessable (pending or failed). Con reintento perpetuo toda failed sigue
     * reprocesándose. One row per photo, so this is the count the UI should show
     * ("N fotos por cargar y enlazar").
     */
    fun pendingPhotoCountFlow(): Flow<Int> = queueDao.getPendingPhotoCountFlow()

    init {
        startAutoDrain()
    }

    override suspend fun resetStuckUploading() = queueDao.resetStuckUploading()

    override suspend fun pendingBatch(limit: Int) = queueDao.getPendingBatch(limit)

    override suspend fun retryable() = queueDao.getRetryable()

    override suspend fun pendingCount() = queueDao.getPendingCount()

    override fun idOf(item: RepairSyncQueueEntity) = item.id

    override fun handOffToWorkManager() = RepairSyncWorker.triggerImmediateSync(appContext)

    /** @return true when the item completed successfully. */
    // Complejidad heredada (lógica movida sin cambios). Partir en pasos en un refactor aparte.
    @Suppress("CyclomaticComplexMethod")
    override suspend fun processItem(item: RepairSyncQueueEntity): Boolean {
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
                    queueDao.markCompleted(item.id) // optional → safe to skip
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
                item.repairId,
                item.storagePath ?: "",
                item.thumbnailStoragePath ?: ""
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
}
