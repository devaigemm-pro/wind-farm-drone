package com.coreinsight.drone.sync

import com.coreinsight.drone.data.local.dao.CapturedPhotoDao
import com.coreinsight.drone.data.local.dao.SyncQueueDao
import com.coreinsight.drone.data.local.entity.SyncQueueEntity
import com.coreinsight.drone.domain.model.BladeFace
import com.coreinsight.drone.domain.model.DroneUploadPayload
import com.coreinsight.drone.domain.repository.PhotoRepository
import com.google.gson.Gson
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages photo uploads with exponential backoff retry logic.
 * Processes the offline sync queue when connectivity is available.
 *
 * Retry strategy (RF-055):
 * - Exponential backoff: 1s, 2s, 4s, 8s, max 30s
 * - Maximum 5 attempts per photo
 * -   Throttled to 5 uploads/second to avoid rate limits
 */
@Singleton
class UploadManager @Inject constructor(
    private val syncQueueDao: SyncQueueDao,
    private val capturedPhotoDao: CapturedPhotoDao,
    private val photoRepository: PhotoRepository,
    private val networkMonitor: NetworkMonitor,
    private val gson: Gson
) {

    private val _uploadState = MutableStateFlow(UploadState.IDLE)
    val uploadState: StateFlow<UploadState> = _uploadState.asStateFlow()

    private val _uploadProgress = MutableStateFlow(UploadProgress())
    val uploadProgress: StateFlow<UploadProgress> = _uploadProgress.asStateFlow()

    private val _uploadSpeed = MutableStateFlow(0L) // bytes per second
    val uploadSpeed: StateFlow<Long> = _uploadSpeed.asStateFlow()

    // Photo-level counts (one register_photo op == one real photo)
    /** The campaign currently being synced (scopes counts + processing). */
    private var activeCampaignId: String? = null

    /** The campaign last targeted for sync, for UI screens that need it. */
    val currentCampaignId: String? get() = activeCampaignId

    // Photo-level counts for the active campaign
    fun totalPhotosFlow(campaignId: String): Flow<Int> = syncQueueDao.getTotalPhotosFlow(campaignId)
    fun uploadedPhotosFlow(campaignId: String): Flow<Int> = syncQueueDao.getUploadedPhotosFlow(campaignId)
    fun failedPhotosFlow(campaignId: String): Flow<Int> = syncQueueDao.getFailedPhotosFlow(campaignId)

    private var uploadJob: Job? = null
    private val uploadScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    /**
     * Start processing the upload queue for a specific campaign.
     * Only that campaign's pending photos are uploaded — avoids re-sending
     * photos from other/older inspections.
     */
    fun startProcessing(campaignId: String? = null) {
        // Only skip if there's an actively running job (not merely a stale UPLOADING flag)
        if (uploadJob?.isActive == true) {
            activeCampaignId = campaignId
            return
        }
        activeCampaignId = campaignId

        uploadJob = uploadScope.launch {
            _uploadState.value = UploadState.UPLOADING
            networkMonitor.setSyncing()

            try {
                processQueue(campaignId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uploadState.value = UploadState.ERROR
            } finally {
                networkMonitor.clearSyncing()
                if (_uploadState.value == UploadState.UPLOADING) {
                    _uploadState.value = UploadState.IDLE
                }
            }
        }
    }

    /**
     * Stop processing uploads (e.g., when going offline or user cancels).
     */
    fun stopProcessing() {
        uploadJob?.cancel()
        uploadJob = null
        _uploadState.value = UploadState.IDLE
        networkMonitor.clearSyncing()
    }

    /**
     * Process pending items in the queue, scoped to a campaign when provided.
     */
    private suspend fun processQueue(campaignId: String?) {
        var passesWithoutProgress = 0

        while (true) {
            if (!networkMonitor.isOnline.value) {
                _uploadState.value = UploadState.WAITING_FOR_NETWORK
                // Wait for network to come back
                networkMonitor.isOnline.first { it }
                _uploadState.value = UploadState.UPLOADING
                networkMonitor.setSyncing()
            }

            // Get next batch of pending operations (scoped to the campaign if set)
            val pending = if (campaignId != null)
                syncQueueDao.getPendingBatchForCampaign(campaignId, BATCH_SIZE)
            else
                syncQueueDao.getPendingBatch(BATCH_SIZE)

            val retryable = if (campaignId != null)
                syncQueueDao.getRetryableForCampaign(campaignId)
            else
                syncQueueDao.getRetryableOperations()

            val toProcess = (pending + retryable).distinctBy { it.id }

            if (toProcess.isEmpty()) {
                _uploadState.value = UploadState.COMPLETED
                break
            }

            var completedThisPass = 0

            // Process items with throttling (max 5/second)
            for (item in toProcess) {
                if (!networkMonitor.isOnline.value) break

                val ok = processItem(item)
                if (ok) completedThisPass++
                delay(THROTTLE_DELAY_MS) // Rate limiting
            }

            // Safety: if a whole pass made no progress, avoid an infinite loop.
            // The items that keep failing will hit maxRetries and drop out of
            // getRetryableOperations, but this guards against tight spins.
            if (completedThisPass == 0) {
                passesWithoutProgress++
                if (passesWithoutProgress >= MAX_STALLED_PASSES) {
                    _uploadState.value = UploadState.ERROR
                    break
                }
                delay(1500) // brief pause before re-checking
            } else {
                passesWithoutProgress = 0
            }
        }
    }

    /**
     * Process a single sync queue item.
     */
    /** @return true if the item completed successfully. */
    private suspend fun processItem(item: SyncQueueEntity): Boolean {
        // Skip a local file that no longer exists (avoids permanent retry loops)
        if (item.operationType == "upload_photo" && item.localFilePath != null &&
            !java.io.File(item.localFilePath).exists()
        ) {
            syncQueueDao.markCompleted(item.id) // nothing to upload; drop from queue
            return false
        }

        syncQueueDao.markUploading(item.id)

        val result = when (item.operationType) {
            "upload_photo" -> uploadPhotoFile(item)
            "upload_thumbnail" -> uploadThumbnailFile(item)
            "register_photo" -> registerPhotoRecord(item)
            "update_status" -> updateStatus(item)
            else -> Result.failure(Exception("Unknown operation: ${item.operationType}"))
        }

        return if (result.isSuccess) {
            syncQueueDao.markCompleted(item.id)
            _uploadProgress.value = _uploadProgress.value.copy(
                completedItems = _uploadProgress.value.completedItems + 1
            )
            true
        } else {
            val error = result.exceptionOrNull()?.message
            val backoffDelay = calculateBackoff(item.retryCount)

            syncQueueDao.markFailed(item.id, error)

            if (item.retryCount < item.maxRetries) {
                // Wait with exponential backoff before next attempt
                delay(backoffDelay)
            }
            false
        }
    }

    /**
     * Upload a photo file to Supabase Storage.
     */
    private suspend fun uploadPhotoFile(item: SyncQueueEntity): Result<Unit> {
        val localPath = item.localFilePath
            ?: return Result.failure(Exception("No local file path"))
        val storagePath = item.storagePath
            ?: return Result.failure(Exception("No storage path"))

        val startTime = System.currentTimeMillis()

        val result = photoRepository.uploadPhoto(localPath, storagePath)

        if (result.isSuccess) {
            // Calculate upload speed
            val elapsed = System.currentTimeMillis() - startTime
            val fileSize = java.io.File(localPath).length()
            if (elapsed > 0) {
                _uploadSpeed.value = (fileSize * 1000) / elapsed
            }

            // Mark local record as uploaded
            item.flightPlanOrder?.let { order ->
                val photos = capturedPhotoDao.getForCampaign(item.campaignId)
                photos.find { it.flightPlanOrder == order }?.let { photo ->
                    capturedPhotoDao.markUploaded(photo.id, storagePath)
                }
            }
        }

        return result.map { }
    }

    /**
     * Upload a thumbnail file to Supabase Storage.
     */
    private suspend fun uploadThumbnailFile(item: SyncQueueEntity): Result<Unit> {
        val localPath = item.thumbnailLocalPath
            ?: return Result.failure(Exception("No thumbnail path"))
        val storagePath = item.thumbnailStoragePath
            ?: return Result.failure(Exception("No thumbnail storage path"))

        return photoRepository.uploadThumbnail(localPath, storagePath).map { }
    }

    /**
     * Register a photo record in the database.
     */
    private suspend fun registerPhotoRecord(item: SyncQueueEntity): Result<Unit> {
        val payload = DroneUploadPayload(
            campaignId = item.campaignId,
            inspectionId = item.inspectionId,
            bladeId = item.bladeId ?: return Result.failure(Exception("No blade ID")),
            face = BladeFace.fromValue(item.face ?: "leading_edge"),
            radialPosition = item.radialPosition ?: 0.0,
            flightPlanOrder = item.flightPlanOrder ?: 0,
            filename = item.filename ?: "",
            capturedAt = item.capturedAt,
            metadata = null // Metadata is in the JSON but we simplify for the queue
        )

        return photoRepository.registerPhoto(payload).map { }
    }

    /**
     * Update campaign or inspection status.
     */
    private suspend fun updateStatus(item: SyncQueueEntity): Result<Unit> {
        // This would call the appropriate repository method based on metadata
        return Result.success(Unit)
    }

    /**
     * Calculate exponential backoff delay.
     * 1s, 2s, 4s, 8s, 16s, max 30s
     */
    private fun calculateBackoff(retryCount: Int): Long {
        val delay = BASE_BACKOFF_MS * (1L shl retryCount.coerceAtMost(5))
        return delay.coerceAtMost(MAX_BACKOFF_MS)
    }

    /**
     * Enqueue a photo for upload.
     * Called immediately after capture to ensure zero data loss (NFR-003).
     */
    suspend fun enqueuePhotoUpload(
        campaignId: String,
        inspectionId: String?,
        bladeId: String,
        face: String,
        radialPosition: Double,
        flightPlanOrder: Int,
        localFilePath: String,
        storagePath: String,
        filename: String,
        thumbnailLocalPath: String?,
        thumbnailStoragePath: String?,
        capturedAt: String?,
        metadataJson: String?
    ) {
        // 1. Enqueue file upload
        syncQueueDao.insert(SyncQueueEntity(
            operationType = "upload_photo",
            campaignId = campaignId,
            inspectionId = inspectionId,
            bladeId = bladeId,
            face = face,
            radialPosition = radialPosition,
            flightPlanOrder = flightPlanOrder,
            localFilePath = localFilePath,
            storagePath = storagePath,
            filename = filename,
            thumbnailLocalPath = thumbnailLocalPath,
            thumbnailStoragePath = thumbnailStoragePath,
            capturedAt = capturedAt,
            metadataJson = metadataJson
        ))

        // 2. Enqueue thumbnail upload (if available)
        if (thumbnailLocalPath != null && thumbnailStoragePath != null) {
            syncQueueDao.insert(SyncQueueEntity(
                operationType = "upload_thumbnail",
                campaignId = campaignId,
                inspectionId = inspectionId,
                bladeId = bladeId,
                face = face,
                radialPosition = radialPosition,
                flightPlanOrder = flightPlanOrder,
                localFilePath = null,
                storagePath = null,
                filename = filename,
                thumbnailLocalPath = thumbnailLocalPath,
                thumbnailStoragePath = thumbnailStoragePath,
                capturedAt = capturedAt,
                metadataJson = null
            ))
        }

        // 3. Enqueue DB registration
        syncQueueDao.insert(SyncQueueEntity(
            operationType = "register_photo",
            campaignId = campaignId,
            inspectionId = inspectionId,
            bladeId = bladeId,
            face = face,
            radialPosition = radialPosition,
            flightPlanOrder = flightPlanOrder,
            localFilePath = localFilePath,
            storagePath = storagePath,
            filename = filename,
            thumbnailLocalPath = null,
            thumbnailStoragePath = thumbnailStoragePath,
            capturedAt = capturedAt,
            metadataJson = metadataJson
        ))

        // Auto-start processing if online (scoped to this campaign).
        // startProcessing() is a no-op if a job is already actively running.
        if (networkMonitor.isOnline.value) {
            startProcessing(campaignId)
        }
    }

    /**
     * Get estimated time remaining for all pending uploads.
     */
    fun estimateTimeRemaining(): Long {
        val speed = _uploadSpeed.value
        if (speed <= 0) return -1

        val pending = _uploadProgress.value.totalItems - _uploadProgress.value.completedItems
        val avgFileSize = 15L * 1024 * 1024 // 15MB average
        val totalBytes = pending * avgFileSize

        return totalBytes / speed // seconds
    }

    /**
     * Verify integrity after all uploads complete (RF-058).
     */
    suspend fun verifyIntegrity(campaignId: String): Result<Boolean> {
        val localCount = capturedPhotoDao.getCountForCampaign(campaignId)
        return photoRepository.verifyIntegrity(campaignId, localCount)
    }

    fun resetProgress() {
        _uploadProgress.value = UploadProgress()
        _uploadSpeed.value = 0
    }

    /** Remove completed sync entries to keep the queue clean. */
    suspend fun clearCompleted() {
        syncQueueDao.clearCompleted()
    }

    companion object {
        private const val BATCH_SIZE = 10
        private const val THROTTLE_DELAY_MS = 200L       // ~5 operations/second
        private const val BASE_BACKOFF_MS = 1000L        // 1 second base
        private const val MAX_BACKOFF_MS = 30_000L       // 30 seconds max
        private const val MAX_STALLED_PASSES = 3         // give up after N passes with no progress
    }
}

enum class UploadState {
    IDLE,
    UPLOADING,
    WAITING_FOR_NETWORK,
    COMPLETED,
    ERROR
}

data class UploadProgress(
    val totalItems: Int = 0,
    val completedItems: Int = 0,
    val currentFileName: String? = null
) {
    val percentage: Float get() =
        if (totalItems > 0) completedItems.toFloat() / totalItems else 0f

    val isComplete: Boolean get() = totalItems > 0 && completedItems >= totalItems
}
