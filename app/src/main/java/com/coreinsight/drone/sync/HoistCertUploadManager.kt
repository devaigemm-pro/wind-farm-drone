package com.coreinsight.drone.sync

import com.coreinsight.drone.di.IoDispatcher

import android.content.Context
import com.coreinsight.drone.data.local.dao.HoistCertSyncQueueDao
import com.coreinsight.drone.data.local.entity.HoistCertSyncQueueEntity
import com.coreinsight.drone.domain.repository.HoistCertRepository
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
) {

    private val _state = MutableStateFlow(UploadState.IDLE)
    val state: StateFlow<UploadState> = _state.asStateFlow()

    /** Number of queue ROWS still reprocessable (pending or failed). */
    fun pendingCountFlow(): Flow<Int> = queueDao.getPendingCountFlow()

    /** Number of PHOTOS (not rows) still to sync: one register_photo op per photo. */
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
            if (networkMonitor.isOnline.value && queueDao.getPendingCount() > 0) startProcessing()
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
        queueDao.resetStuckUploading()

        var passesWithoutProgress = 0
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
                    HoistCertSyncWorker.triggerImmediateSync(appContext)
                    break
                }
                pause(1500)
            } else {
                passesWithoutProgress = 0
            }
        }
    }

    /** @return true when the item completed successfully. */
    private suspend fun processItem(item: HoistCertSyncQueueEntity): Boolean {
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
                item.campaignId, item.storagePath ?: "", item.thumbnailStoragePath ?: ""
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

    private fun calculateBackoff(retryCount: Int): Long {
        val delay = BASE_BACKOFF_MS * (1L shl retryCount.coerceAtMost(5))
        return delay.coerceAtMost(MAX_BACKOFF_MS)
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

    companion object {
        private const val BATCH_SIZE = 10
        private const val THROTTLE_DELAY_MS = 200L
        private const val BASE_BACKOFF_MS = 1000L
        private const val MAX_BACKOFF_MS = 30_000L
        private const val MAX_STALLED_PASSES = 3
        private const val MAX_UNUSABLE_PROBES = 3
        private const val PROBE_RETRY_DELAY_MS = 2000L
    }
}
