package com.coreinsight.drone.sync

import android.content.Context
import com.coreinsight.drone.data.local.dao.CleaningSyncQueueDao
import com.coreinsight.drone.data.local.entity.CleaningSyncQueueEntity
import com.coreinsight.drone.di.IoDispatcher
import com.coreinsight.drone.domain.repository.CleaningRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow

/**
 * Processes the offline cleaning-photo queue when connectivity is available.
 *
 * Mirrors [RepairUploadManager] for the cleaning domain: each captured/imported
 * cleaning photo is persisted locally and enqueued first, then this manager
 * uploads the file (+thumbnail) and registers the DB row with exponential
 * backoff. Guarantees zero data loss with no network.
 */
@Singleton
class CleaningUploadManager @Inject constructor(
    private val queueDao: CleaningSyncQueueDao,
    private val cleaningRepository: CleaningRepository,
    private val networkMonitor: NetworkMonitor,
    @ApplicationContext private val appContext: Context,
    @IoDispatcher ioDispatcher: CoroutineDispatcher
) : OfflineQueueProcessor<CleaningSyncQueueEntity>(networkMonitor, ioDispatcher) {

    /** Number of queue ROWS still reprocessable (pending or failed). */
    fun pendingCountFlow(): Flow<Int> = queueDao.getPendingCountFlow()

    /** Number of PHOTOS (not rows) still to sync: one register_photo op per photo. */
    fun pendingPhotoCountFlow(): Flow<Int> = queueDao.getPendingPhotoCountFlow()
    init {
        startAutoDrain()
    }
    override suspend fun resetStuckUploading() = queueDao.resetStuckUploading()
    override suspend fun pendingBatch(limit: Int) = queueDao.getPendingBatch(limit)
    override suspend fun retryable() = queueDao.getRetryable()
    override suspend fun pendingCount() = queueDao.getPendingCount()
    override fun idOf(item: CleaningSyncQueueEntity) = item.id
    override fun handOffToWorkManager() = CleaningSyncWorker.triggerImmediateSync(appContext)

    /** @return true when the item completed successfully. */
    // Complejidad heredada (lógica movida sin cambios desde los managers duplicados). Partir en pasos en un refactor aparte.
    @Suppress("CyclomaticComplexMethod")
    override suspend fun processItem(item: CleaningSyncQueueEntity): Boolean {
        val needsFile = item.operationType == "upload_photo" || item.operationType == "upload_thumbnail"
        val filePath = if (item.operationType == "upload_thumbnail") item.thumbnailLocalPath else item.localFilePath
        if (needsFile && (filePath == null || !File(filePath).exists())) {
            if (item.operationType == "upload_thumbnail") {
                queueDao.markCompleted(item.id) // optional → safe to skip
                return false
            }
            // Never mark completed: a photo without its binary is an error, not a success.
            queueDao.markFailed(item.id, "Local photo file missing: $filePath")
            pause(calculateBackoff(item.retryCount))
            return false
        }

        // Hold back register_photo until this photo's file (and thumbnail) are really uploaded,
        // so a DB row is never registered without its binary.
        if (item.operationType == "register_photo") {
            val remaining = queueDao.getUnsyncedUploadsForPhoto(
                item.campaignId,
                item.storagePath ?: "",
                item.thumbnailStoragePath ?: ""
            )
            if (remaining > 0) {
                // Not an error — defer without consuming a retry attempt.
                queueDao.update(item.copy(status = "pending"))
                return false
            }
        }

        // Hold back the finalize until every photo of this campaign has synced.
        if (item.operationType == "finalize_cleaning") {
            val remaining = queueDao.getUnsyncedPhotoOpsForCampaign(item.campaignId)
            if (remaining > 0) {
                queueDao.update(item.copy(status = "pending"))
                return false
            }
        }

        queueDao.markUploading(item.id)

        val result = when (item.operationType) {
            "upload_photo" -> cleaningRepository.uploadCleaningPhoto(
                requireNotNull(item.localFilePath) { "upload_photo sin localFilePath (id=${item.id})" },
                requireNotNull(item.storagePath) { "upload_photo sin storagePath (id=${item.id})" }
            ).map { }
            "upload_thumbnail" -> cleaningRepository.uploadCleaningPhoto(
                requireNotNull(item.thumbnailLocalPath) { "upload_thumbnail sin thumbnailLocalPath (id=${item.id})" },
                requireNotNull(item.thumbnailStoragePath) { "upload_thumbnail sin thumbnailStoragePath (id=${item.id})" }
            ).map { }
            "register_photo" -> cleaningRepository.registerZonePhoto(
                campaignId = item.campaignId,
                zoneCode = item.zoneCode,
                storagePath = item.storagePath ?: "",
                thumbnailPath = item.thumbnailStoragePath,
                filename = item.filename,
                captureOrder = item.captureOrder,
                capturedAt = item.capturedAt,
                metadata = null
            )
            "finalize_cleaning" -> cleaningRepository.finalizeCleaning(
                campaignId = item.campaignId
            )
            else -> Result.failure(Exception("Unknown operation: ${item.operationType}"))
        }

        return if (result.isSuccess) {
            queueDao.markCompleted(item.id)
            true
        } else {
            queueDao.markFailed(item.id, result.exceptionOrNull()?.message)
            pause(calculateBackoff(item.retryCount))
            false
        }
    }

    /**
     * Persist a cleaning photo op into the queue (upload file + thumbnail + register).
     * Called right after the photo is written locally. Auto-starts draining if online.
     */
    suspend fun enqueue(
        campaignId: String,
        zoneCode: String,
        captureOrder: Int,
        localFilePath: String,
        storagePath: String,
        thumbnailLocalPath: String?,
        thumbnailStoragePath: String?,
        filename: String,
        capturedAt: String?
    ) {
        queueDao.insert(
            CleaningSyncQueueEntity(
                operationType = "upload_photo",
                campaignId = campaignId,
                zoneCode = zoneCode,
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
                CleaningSyncQueueEntity(
                    operationType = "upload_thumbnail",
                    campaignId = campaignId,
                    zoneCode = zoneCode,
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
            CleaningSyncQueueEntity(
                operationType = "register_photo",
                campaignId = campaignId,
                zoneCode = zoneCode,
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
        CleaningSyncWorker.triggerImmediateSync(appContext)
        if (networkMonitor.isOnline.value) startProcessing()
    }

    /**
     * Enqueue the "finalize cleaning" op. It is processed only after every photo
     * of the campaign has synced (see [processItem]). Safe to call offline.
     */
    suspend fun enqueueFinalize(campaignId: String) {
        queueDao.insert(
            CleaningSyncQueueEntity(
                operationType = "finalize_cleaning",
                campaignId = campaignId,
                zoneCode = "",
                captureOrder = 0,
                localFilePath = null,
                storagePath = null,
                thumbnailLocalPath = null,
                thumbnailStoragePath = null,
                filename = "",
                capturedAt = null
            )
        )
        CleaningSyncWorker.triggerImmediateSync(appContext)
        if (networkMonitor.isOnline.value) startProcessing()
    }

    suspend fun clearCompleted() = queueDao.clearCompleted()
}
