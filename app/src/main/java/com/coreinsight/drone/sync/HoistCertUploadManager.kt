package com.coreinsight.drone.sync

import android.content.Context
import com.coreinsight.drone.data.local.dao.HoistCertSyncQueueDao
import com.coreinsight.drone.data.local.entity.HoistCertSyncQueueEntity
import com.coreinsight.drone.di.IoDispatcher
import com.coreinsight.drone.domain.repository.HoistCertRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow

/**
 * Processes the offline hoist-certification queue when connectivity is available.
 *
 * Mirrors [CleaningUploadManager] for the hoist domain, plus an extra 'upsert_item' op so
 * the typed state (CHECK passed / MEASUREMENT value) persists offline-first like photos.
 * Guarantees zero data loss with no network.
 */
@Singleton
class HoistCertUploadManager @Inject constructor(
    private val queueDao: HoistCertSyncQueueDao,
    private val hoistRepository: HoistCertRepository,
    private val networkMonitor: NetworkMonitor,
    @ApplicationContext private val appContext: Context,
    @IoDispatcher ioDispatcher: CoroutineDispatcher
) : OfflineQueueProcessor<HoistCertSyncQueueEntity>(networkMonitor, ioDispatcher) {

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
    override fun idOf(item: HoistCertSyncQueueEntity) = item.id
    override fun handOffToWorkManager() = HoistCertSyncWorker.triggerImmediateSync(appContext)

    /** @return true when the item completed successfully. */
    // Complejidad heredada (lógica movida sin cambios desde los managers duplicados). Partir en pasos en un refactor aparte.
    @Suppress("CyclomaticComplexMethod")
    override suspend fun processItem(item: HoistCertSyncQueueEntity): Boolean {
        val needsFile = item.operationType == "upload_photo" || item.operationType == "upload_thumbnail"
        val filePath = if (item.operationType == "upload_thumbnail") item.thumbnailLocalPath else item.localFilePath
        if (needsFile && (filePath == null || !File(filePath).exists())) {
            if (item.operationType == "upload_thumbnail") {
                // Thumbnail is optional: safe to drop.
                queueDao.markCompleted(item.id)
                return false
            }
            // Never mark completed: a photo without its binary is an error, not a success.
            queueDao.markFailed(item.id, "Local photo file missing: $filePath")
            pause(calculateBackoff(item.retryCount))
            return false
        }

        // Hold back register_photo until its upload_photo/upload_thumbnail are completed.
        if (item.operationType == "register_photo") {
            val remainingUploads = queueDao.getUnsyncedUploadsForPhoto(
                item.campaignId,
                item.storagePath ?: "",
                item.thumbnailStoragePath ?: ""
            )
            if (remainingUploads > 0) {
                queueDao.update(item.copy(status = "pending"))
                return false
            }
        }

        // Hold back the finalize until every photo/item op of this campaign has synced.
        if (item.operationType == "finalize_hoist") {
            val remaining = queueDao.getUnsyncedOpsForCampaign(item.campaignId)
            if (remaining > 0) {
                queueDao.update(item.copy(status = "pending"))
                return false
            }
        }

        queueDao.markUploading(item.id)

        val result = when (item.operationType) {
            "upload_photo" -> hoistRepository.uploadHoistPhoto(
                requireNotNull(item.localFilePath) { "upload_photo sin localFilePath (id=${item.id})" },
                requireNotNull(item.storagePath) { "upload_photo sin storagePath (id=${item.id})" }
            ).map { }
            "upload_thumbnail" -> hoistRepository.uploadHoistPhoto(
                requireNotNull(item.thumbnailLocalPath) { "upload_thumbnail sin thumbnailLocalPath (id=${item.id})" },
                requireNotNull(item.thumbnailStoragePath) { "upload_thumbnail sin thumbnailStoragePath (id=${item.id})" }
            ).map { }
            "upsert_item" -> hoistRepository.upsertItem(
                campaignId = item.campaignId,
                itemCode = item.itemCode,
                itemType = item.itemType ?: "check",
                passed = item.passed,
                measurementValue = item.measurementValue,
                measurementUnit = item.measurementUnit
            ).map { }
            "register_photo" -> {
                // Link the photo to its typed item (hoist_item_id). Resolve best-effort;
                // the FK is nullable per the contract, so a null id still registers fine.
                val itemId = hoistRepository.getItemId(item.campaignId, item.itemCode).getOrNull()
                hoistRepository.registerItemPhoto(
                    campaignId = item.campaignId,
                    itemCode = item.itemCode,
                    hoistItemId = itemId,
                    storagePath = item.storagePath ?: "",
                    thumbnailPath = item.thumbnailStoragePath,
                    filename = item.filename,
                    captureOrder = item.captureOrder,
                    capturedAt = item.capturedAt,
                    metadata = null
                )
            }
            "finalize_hoist" -> hoistRepository.finalizeHoistCert(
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
     * Persist a hoist photo op into the queue (upload file + thumbnail + register).
     * Called right after the photo is written locally. Auto-starts draining if online.
     */
    suspend fun enqueuePhoto(
        campaignId: String,
        itemCode: String,
        captureOrder: Int,
        localFilePath: String,
        storagePath: String,
        thumbnailLocalPath: String?,
        thumbnailStoragePath: String?,
        filename: String,
        capturedAt: String?
    ) {
        queueDao.insert(
            HoistCertSyncQueueEntity(
                operationType = "upload_photo",
                campaignId = campaignId,
                itemCode = itemCode,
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
                HoistCertSyncQueueEntity(
                    operationType = "upload_thumbnail",
                    campaignId = campaignId,
                    itemCode = itemCode,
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
            HoistCertSyncQueueEntity(
                operationType = "register_photo",
                campaignId = campaignId,
                itemCode = itemCode,
                captureOrder = captureOrder,
                localFilePath = localFilePath,
                storagePath = storagePath,
                thumbnailLocalPath = null,
                thumbnailStoragePath = thumbnailStoragePath,
                filename = filename,
                capturedAt = capturedAt
            )
        )

        HoistCertSyncWorker.triggerImmediateSync(appContext)
        if (networkMonitor.isOnline.value) startProcessing()
    }

    /**
     * Persist a typed-item state op (CHECK passed / MEASUREMENT value) offline-first.
     * Upserts hoist_cert_item (UNIQUE(campaign_id, item_code) → merge-duplicates).
     */
    suspend fun enqueueItemState(
        campaignId: String,
        itemCode: String,
        itemType: String,
        passed: Boolean?,
        measurementValue: String?,
        measurementUnit: String?
    ) {
        queueDao.insert(
            HoistCertSyncQueueEntity(
                operationType = "upsert_item",
                campaignId = campaignId,
                itemCode = itemCode,
                itemType = itemType,
                passed = passed,
                measurementValue = measurementValue,
                measurementUnit = measurementUnit,
                captureOrder = 0,
                localFilePath = null,
                storagePath = null,
                thumbnailLocalPath = null,
                thumbnailStoragePath = null,
                filename = "",
                capturedAt = null
            )
        )
        HoistCertSyncWorker.triggerImmediateSync(appContext)
        if (networkMonitor.isOnline.value) startProcessing()
    }

    /**
     * Enqueue the "finalize hoist" op. Processed only after every photo/item op of the
     * campaign has synced (see [processItem]). Safe to call offline.
     */
    suspend fun enqueueFinalize(campaignId: String) {
        queueDao.insert(
            HoistCertSyncQueueEntity(
                operationType = "finalize_hoist",
                campaignId = campaignId,
                itemCode = "",
                captureOrder = 0,
                localFilePath = null,
                storagePath = null,
                thumbnailLocalPath = null,
                thumbnailStoragePath = null,
                filename = "",
                capturedAt = null
            )
        )
        HoistCertSyncWorker.triggerImmediateSync(appContext)
        if (networkMonitor.isOnline.value) startProcessing()
    }

    suspend fun clearCompleted() = queueDao.clearCompleted()
}
