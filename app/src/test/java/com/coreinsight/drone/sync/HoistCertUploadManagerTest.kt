package com.coreinsight.drone.sync

import android.content.Context
import com.coreinsight.drone.data.local.dao.HoistCertSyncQueueDao
import com.coreinsight.drone.data.local.entity.HoistCertSyncQueueEntity
import com.coreinsight.drone.domain.repository.HoistCertRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.verify
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Offline queue of the hoist-certification module (photos + typed item states), on virtual time. */
class HoistCertUploadManagerTest {

    private val scheduler = TestCoroutineScheduler()
    private lateinit var dao: InMemoryHoistQueueDao
    private lateinit var repo: HoistCertRepository
    private lateinit var network: NetworkMonitor
    private lateinit var photoFile: File
    private lateinit var thumbFile: File

    @Before
    fun setUp() {
        dao = InMemoryHoistQueueDao()
        repo = mockk()
        network = mockk(relaxed = true)
        every { network.isOnline } returns MutableStateFlow(true)
        coEvery { network.probeUsable() } returns true
        mockkObject(HoistCertSyncWorker.Companion)
        every { HoistCertSyncWorker.triggerImmediateSync(any()) } just runs
        photoFile = File.createTempFile("hoist", ".jpg").apply { writeText("x") }
        thumbFile = File.createTempFile("hoist-thumb", ".jpg").apply { writeText("x") }
        coEvery { repo.uploadHoistPhoto(any(), any()) } returns Result.success("url")
        coEvery { repo.getItemId(any(), any()) } returns Result.success("item-uuid")
        coEvery { repo.registerItemPhoto(any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns Result.success(Unit)
        coEvery { repo.upsertItem(any(), any(), any(), any(), any(), any()) } returns Result.success("item-uuid")
        coEvery { repo.finalizeHoistCert(any()) } returns Result.success(Unit)
    }

    @After
    fun tearDown() {
        unmockkAll()
        photoFile.delete()
        thumbFile.delete()
    }

    private fun newManager() = HoistCertUploadManager(
        queueDao = dao,
        hoistRepository = repo,
        networkMonitor = network,
        appContext = mockk<Context>(relaxed = true),
        ioDispatcher = StandardTestDispatcher(scheduler)
    )

    private suspend fun HoistCertUploadManager.enqueueItemPhoto(
        localPath: String = photoFile.absolutePath,
        thumbPath: String? = thumbFile.absolutePath
    ) = enqueuePhoto(
        campaignId = "camp-1", itemCode = "brake_test", captureOrder = 1,
        localFilePath = localPath, storagePath = "camp-1/brake.jpg",
        thumbnailLocalPath = thumbPath, thumbnailStoragePath = thumbPath?.let { "camp-1/brake_thumb.jpg" },
        filename = "brake.jpg", capturedAt = null
    )

    @Test
    fun `uploads file and thumbnail before registering, linking the photo to its item`() = runTest(scheduler) {
        val manager = newManager()
        manager.enqueueItemPhoto()
        advanceUntilIdle()

        assertEquals(3, dao.rows().size)
        assertTrue(dao.rows().all { it.status == "completed" })
        assertEquals(UploadState.COMPLETED, manager.state.value)
        coVerifyOrder {
            repo.uploadHoistPhoto(photoFile.absolutePath, "camp-1/brake.jpg")
            repo.uploadHoistPhoto(thumbFile.absolutePath, "camp-1/brake_thumb.jpg")
            repo.registerItemPhoto(
                campaignId = "camp-1", itemCode = "brake_test", hoistItemId = "item-uuid",
                storagePath = "camp-1/brake.jpg", thumbnailPath = "camp-1/brake_thumb.jpg",
                filename = "brake.jpg", captureOrder = 1, capturedAt = null, metadata = null
            )
        }
    }

    @Test
    fun `item state is upserted and finalize waits for it and for the photos`() = runTest(scheduler) {
        var upsertAttempts = 0
        coEvery { repo.upsertItem(any(), any(), any(), any(), any(), any()) } answers {
            upsertAttempts++
            if (upsertAttempts == 1) Result.failure(java.io.IOException("no signal")) else Result.success("item-uuid")
        }
        val manager = newManager()
        manager.enqueueItemState("camp-1", "brake_test", "check", true, null, null)
        manager.enqueueItemPhoto()
        manager.enqueueFinalize("camp-1")
        advanceUntilIdle()

        assertEquals(2, upsertAttempts)
        assertTrue(dao.rows().all { it.status == "completed" })
        coVerifyOrder {
            repo.upsertItem("camp-1", "brake_test", "check", true, null, null) // failed
            repo.upsertItem("camp-1", "brake_test", "check", true, null, null) // ok
            repo.finalizeHoistCert("camp-1")
        }
        coVerifyOrder {
            repo.registerItemPhoto(any(), any(), any(), any(), any(), any(), any(), any(), any())
            repo.finalizeHoistCert("camp-1")
        }
    }

    @Test
    fun `a missing thumbnail is skipped but the photo is still registered`() = runTest(scheduler) {
        val manager = newManager()
        manager.enqueueItemPhoto(thumbPath = "/missing/thumb.jpg")
        advanceUntilIdle()

        assertTrue(dao.rows().all { it.status == "completed" })
        coVerify(exactly = 0) { repo.uploadHoistPhoto("/missing/thumb.jpg", any()) }
        coVerify(exactly = 1) { repo.registerItemPhoto(any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a missing primary file is never registered and hands off to WorkManager`() = runTest(scheduler) {
        val manager = newManager()
        manager.enqueueItemPhoto(localPath = "/missing/photo.jpg")
        advanceUntilIdle()

        coVerify(exactly = 0) { repo.registerItemPhoto(any(), any(), any(), any(), any(), any(), any(), any(), any()) }
        assertEquals(UploadState.ERROR, manager.state.value)
        assertTrue(dao.rows().first { it.operationType == "register_photo" }.status != "completed")
        verify(atLeast = 2) { HoistCertSyncWorker.triggerImmediateSync(any()) }
    }

    @Test
    fun `rows left in uploading by a dead session are rescued and processed`() = runTest(scheduler) {
        dao.insert(
            HoistCertSyncQueueEntity(
                operationType = "register_photo", campaignId = "camp-1", itemCode = "brake_test", captureOrder = 1,
                localFilePath = null, storagePath = "camp-1/brake.jpg", thumbnailLocalPath = null,
                thumbnailStoragePath = null, filename = "brake.jpg", capturedAt = null, status = "uploading"
            )
        )
        val manager = newManager()
        advanceUntilIdle()

        assertEquals("completed", dao.rows().single().status)
        coVerify(exactly = 1) { repo.registerItemPhoto(any(), any(), any(), any(), any(), any(), any(), any(), any()) }
        assertEquals(UploadState.COMPLETED, manager.state.value)
    }
}

private class InMemoryHoistQueueDao : HoistCertSyncQueueDao {
    private val store = LinkedHashMap<Long, HoistCertSyncQueueEntity>()
    private var nextId = 1L

    fun rows(): List<HoistCertSyncQueueEntity> = synchronized(store) { store.values.toList() }

    override suspend fun insert(entity: HoistCertSyncQueueEntity): Long = synchronized(store) {
        val id = if (entity.id == 0L) nextId++ else entity.id
        store[id] = entity.copy(id = id)
        id
    }
    override suspend fun update(entity: HoistCertSyncQueueEntity) {
        synchronized(store) { store[entity.id] = entity }
    }

    override suspend fun getPendingBatch(limit: Int) = rows().filter { it.status == "pending" }.take(limit)
    override suspend fun getRetryable() = rows().filter { it.status == "failed" }
    override fun getPendingCountFlow(): Flow<Int> = flowOf(0)
    override suspend fun getPendingCount() = rows().count { it.status == "pending" || it.status == "failed" }
    override fun getPendingPhotoCountFlow(): Flow<Int> = flowOf(0)
    override suspend fun getPendingPhotosForItem(campaignId: String, itemCode: String) = rows().count {
        it.campaignId == campaignId && it.itemCode == itemCode && it.operationType == "register_photo" &&
            (it.status == "pending" || it.status == "failed")
    }
    override suspend fun getUnsyncedOpsForCampaign(campaignId: String) =
        rows().count { it.campaignId == campaignId && it.operationType != "finalize_hoist" && it.status != "completed" }
    override suspend fun getUnsyncedUploadsForPhoto(campaignId: String, storagePath: String, thumbPath: String) = rows().count {
        it.campaignId == campaignId &&
            it.operationType in setOf("upload_photo", "upload_thumbnail") &&
            it.status != "completed" &&
            (it.storagePath == storagePath || it.thumbnailStoragePath == thumbPath)
    }

    override suspend fun markUploading(id: Long, timestamp: Long) = mutate(id) { it.copy(status = "uploading", lastAttemptAt = timestamp) }
    override suspend fun resetStuckUploading() {
        synchronized(store) { store.replaceAll { _, v -> if (v.status == "uploading") v.copy(status = "pending") else v } }
    }
    override suspend fun markCompleted(id: Long) = mutate(id) { it.copy(status = "completed") }
    override suspend fun markFailed(id: Long, error: String?, timestamp: Long) =
        mutate(id) { it.copy(status = "failed", retryCount = it.retryCount + 1, errorMessage = error, lastAttemptAt = timestamp) }
    override suspend fun clearCompleted() {
        synchronized(store) { store.values.removeAll { it.status == "completed" } }
    }
    override suspend fun clearAll() {
        synchronized(store) { store.clear() }
    }

    private fun mutate(id: Long, f: (HoistCertSyncQueueEntity) -> HoistCertSyncQueueEntity) {
        synchronized(store) { store[id]?.let { store[id] = f(it) } }
    }
}
