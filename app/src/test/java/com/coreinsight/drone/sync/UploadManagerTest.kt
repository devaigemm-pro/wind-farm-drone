package com.coreinsight.drone.sync

import com.coreinsight.drone.data.local.dao.CapturedPhotoDao
import com.coreinsight.drone.data.local.dao.SyncQueueDao
import com.coreinsight.drone.data.local.entity.SyncQueueEntity
import com.coreinsight.drone.domain.model.DroneUploadPayload
import com.coreinsight.drone.domain.model.InspectionPhoto
import com.coreinsight.drone.domain.repository.PhotoRepository
import com.google.gson.Gson
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Behavior of the offline upload queue (field photos). The manager's IO dispatcher is injected,
 * so backoff/throttle delays run on virtual time (the whole class runs in milliseconds).
 */
class UploadManagerTest {

    private lateinit var dao: InMemorySyncQueueDao
    private lateinit var photoRepository: PhotoRepository
    private lateinit var networkMonitor: NetworkMonitor
    private lateinit var manager: UploadManager
    private val scheduler = TestCoroutineScheduler()
    private lateinit var photoFile: File
    private lateinit var thumbFile: File

    @Before
    fun setUp() {
        dao = InMemorySyncQueueDao()
        photoRepository = mockk()
        networkMonitor = mockk(relaxed = true)
        every { networkMonitor.isOnline } returns MutableStateFlow(true)
        photoFile = File.createTempFile("photo", ".jpg").apply { writeText("x") }
        thumbFile = File.createTempFile("thumb", ".jpg").apply { writeText("x") }
        manager = UploadManager(
            syncQueueDao = dao,
            capturedPhotoDao = mockk<CapturedPhotoDao>(relaxed = true),
            photoRepository = photoRepository,
            networkMonitor = networkMonitor,
            gson = Gson(),
            ioDispatcher = StandardTestDispatcher(scheduler)
        )
    }

    @After
    fun tearDown() {
        manager.stopProcessing()
        photoFile.delete()
        thumbFile.delete()
    }

    private suspend fun enqueue(localPath: String = photoFile.absolutePath) =
        manager.enqueuePhotoUpload(
            campaignId = "camp-1", inspectionId = null, bladeId = "blade-1", face = "leading_edge",
            radialPosition = 0.5, flightPlanOrder = 1, localFilePath = localPath,
            storagePath = "camp-1/photo.jpg", filename = "photo.jpg",
            thumbnailLocalPath = thumbFile.absolutePath, thumbnailStoragePath = "camp-1/thumb.jpg",
            capturedAt = null, metadataJson = null
        )

    @Test
    fun `uploads file and thumbnail before registering the photo, then completes the queue`() = runTest(scheduler) {
        coEvery { photoRepository.uploadPhoto(any(), any()) } returns Result.success("url")
        coEvery { photoRepository.uploadThumbnail(any(), any()) } returns Result.success("url")
        coEvery { photoRepository.registerPhoto(any()) } returns Result.success(mockk<InspectionPhoto>(relaxed = true))

        enqueue()
        withTimeout(120_000) { manager.uploadState.first { it == UploadState.COMPLETED } }

        assertEquals(listOf("completed"), dao.rows().map { it.status }.distinct())
        assertEquals(3, dao.rows().size)
        coVerifyOrder {
            photoRepository.uploadPhoto(photoFile.absolutePath, "camp-1/photo.jpg")
            photoRepository.registerPhoto(any<DroneUploadPayload>())
        }
        coVerify(exactly = 1) { photoRepository.registerPhoto(any()) }
    }

    @Test
    fun `does not register the photo until the file upload succeeds (retries after failure)`() = runTest(scheduler) {
        var attempts = 0
        coEvery { photoRepository.uploadPhoto(any(), any()) } answers {
            attempts++
            if (attempts == 1) Result.failure(java.io.IOException("no signal")) else Result.success("url")
        }
        coEvery { photoRepository.uploadThumbnail(any(), any()) } returns Result.success("url")
        coEvery { photoRepository.registerPhoto(any()) } returns Result.success(mockk<InspectionPhoto>(relaxed = true))

        enqueue()
        withTimeout(120_000) { manager.uploadState.first { it == UploadState.COMPLETED } }

        assertEquals(2, attempts)
        assertTrue(dao.rows().all { it.status == "completed" })
        coVerifyOrder {
            photoRepository.uploadPhoto(any(), any())   // failed attempt
            photoRepository.uploadPhoto(any(), any())   // successful retry
            photoRepository.registerPhoto(any())
        }
    }

    @Test
    fun `never registers a photo whose local file is missing`() = runTest(scheduler) {
        coEvery { photoRepository.uploadPhoto(any(), any()) } returns Result.success("url")
        coEvery { photoRepository.uploadThumbnail(any(), any()) } returns Result.success("url")
        coEvery { photoRepository.registerPhoto(any()) } returns Result.success(mockk<InspectionPhoto>(relaxed = true))

        enqueue(localPath = "/definitely/missing/photo.jpg")
        withTimeout(120_000) {
            manager.uploadState.first { it == UploadState.ERROR || it == UploadState.COMPLETED }
        }

        coVerify(exactly = 0) { photoRepository.uploadPhoto(any(), any()) }
        coVerify(exactly = 0) { photoRepository.registerPhoto(any()) }
        val register = dao.rows().first { it.operationType == "register_photo" }
        assertTrue("register_photo must stay unfinished", register.status != "completed")
    }
}

/** Minimal in-memory implementation of the queue DAO (only the queries UploadManager uses). */
private class InMemorySyncQueueDao : SyncQueueDao {
    private val store = LinkedHashMap<Long, SyncQueueEntity>()
    private var nextId = 1L

    fun rows(): List<SyncQueueEntity> = synchronized(store) { store.values.toList() }

    override suspend fun insert(entity: SyncQueueEntity): Long = synchronized(store) {
        val id = if (entity.id == 0L) nextId++ else entity.id
        store[id] = entity.copy(id = id)
        id
    }
    override suspend fun insertAll(entities: List<SyncQueueEntity>) { entities.forEach { insert(it) } }
    override suspend fun update(entity: SyncQueueEntity) { synchronized(store) { store[entity.id] = entity } }
    override suspend fun delete(entity: SyncQueueEntity) { synchronized(store) { store.remove(entity.id) } }

    override suspend fun getPendingOperations() = rows().filter { it.status == "pending" }
    override suspend fun getPendingBatch(limit: Int) = getPendingOperations().take(limit)
    override suspend fun getRetryableOperations() =
        rows().filter { it.status == "failed" && it.retryCount < it.maxRetries }
    override suspend fun getPendingBatchForCampaign(campaignId: String, limit: Int) =
        getPendingOperations().filter { it.campaignId == campaignId }.take(limit)
    override suspend fun getRetryableForCampaign(campaignId: String) =
        getRetryableOperations().filter { it.campaignId == campaignId }
    override suspend fun getPendingCountForCampaign(campaignId: String) =
        rows().count { it.campaignId == campaignId && (it.status == "pending" || it.status == "failed") }
    override fun getPendingCountFlow(): Flow<Int> = flowOf(0)
    override suspend fun getPendingCount() = rows().count { it.status == "pending" || it.status == "failed" }
    override suspend fun getCompletedCount(campaignId: String) =
        rows().count { it.campaignId == campaignId && it.status == "completed" }
    override fun getTotalPhotosFlow(campaignId: String): Flow<Int> = flowOf(0)
    override fun getUploadedPhotosFlow(campaignId: String): Flow<Int> = flowOf(0)
    override fun getFailedPhotosFlow(campaignId: String): Flow<Int> = flowOf(0)

    override suspend fun getUnsyncedUploadsForPhoto(campaignId: String, storagePath: String, thumbPath: String) =
        rows().count {
            it.campaignId == campaignId &&
                it.operationType in setOf("upload_photo", "upload_thumbnail") &&
                it.status != "completed" &&
                (it.storagePath == storagePath || it.thumbnailStoragePath == thumbPath)
        }

    override suspend fun markUploading(id: Long, timestamp: Long) = mutate(id) { it.copy(status = "uploading", lastAttemptAt = timestamp) }
    override suspend fun markCompleted(id: Long) = mutate(id) { it.copy(status = "completed") }
    override suspend fun markFailed(id: Long, error: String?, timestamp: Long) =
        mutate(id) { it.copy(status = "failed", retryCount = it.retryCount + 1, errorMessage = error, lastAttemptAt = timestamp) }

    override suspend fun clearCompleted() { synchronized(store) { store.values.removeAll { it.status == "completed" } } }
    override suspend fun clearForCampaign(campaignId: String) { synchronized(store) { store.values.removeAll { it.campaignId == campaignId } } }
    override suspend fun clearAll() { synchronized(store) { store.clear() } }

    private fun mutate(id: Long, f: (SyncQueueEntity) -> SyncQueueEntity) {
        synchronized(store) { store[id]?.let { store[id] = f(it) } }
    }
}
