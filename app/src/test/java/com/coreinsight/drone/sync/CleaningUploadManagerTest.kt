package com.coreinsight.drone.sync

import android.content.Context
import com.coreinsight.drone.data.local.dao.CleaningSyncQueueDao
import com.coreinsight.drone.data.local.entity.CleaningSyncQueueEntity
import com.coreinsight.drone.domain.repository.CleaningRepository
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

/** Offline queue of the cleaning module: same guarantees as the repair queue, on virtual time. */
class CleaningUploadManagerTest {

    private val scheduler = TestCoroutineScheduler()
    private lateinit var dao: InMemoryCleaningQueueDao
    private lateinit var repo: CleaningRepository
    private lateinit var network: NetworkMonitor
    private lateinit var photoFile: File
    private lateinit var thumbFile: File

    @Before
    fun setUp() {
        dao = InMemoryCleaningQueueDao()
        repo = mockk()
        network = mockk(relaxed = true)
        every { network.isOnline } returns MutableStateFlow(true)
        coEvery { network.probeUsable() } returns true
        mockkObject(CleaningSyncWorker.Companion)
        every { CleaningSyncWorker.triggerImmediateSync(any()) } just runs
        photoFile = File.createTempFile("cleaning", ".jpg").apply { writeText("x") }
        thumbFile = File.createTempFile("cleaning-thumb", ".jpg").apply { writeText("x") }
        coEvery { repo.uploadCleaningPhoto(any(), any()) } returns Result.success("url")
        coEvery { repo.registerZonePhoto(any(), any(), any(), any(), any(), any(), any(), any()) } returns Result.success(Unit)
        coEvery { repo.finalizeCleaning(any()) } returns Result.success(Unit)
    }

    @After
    fun tearDown() {
        unmockkAll()
        photoFile.delete()
        thumbFile.delete()
    }

    private fun newManager() = CleaningUploadManager(
        queueDao = dao,
        cleaningRepository = repo,
        networkMonitor = network,
        appContext = mockk<Context>(relaxed = true),
        ioDispatcher = StandardTestDispatcher(scheduler)
    )

    private suspend fun CleaningUploadManager.enqueuePhoto(
        localPath: String = photoFile.absolutePath,
        thumbPath: String? = thumbFile.absolutePath
    ) = enqueue(
        campaignId = "camp-1", zoneCode = "LE", captureOrder = 1,
        localFilePath = localPath, storagePath = "camp-1/le.jpg",
        thumbnailLocalPath = thumbPath, thumbnailStoragePath = thumbPath?.let { "camp-1/le_thumb.jpg" },
        filename = "le.jpg", capturedAt = null
    )

    @Test
    fun `uploads file and thumbnail before registering and ends with a fully completed queue`() = runTest(scheduler) {
        val manager = newManager()
        manager.enqueuePhoto()
        advanceUntilIdle()

        assertEquals(3, dao.rows().size)
        assertTrue(dao.rows().all { it.status == "completed" })
        assertEquals(UploadState.COMPLETED, manager.state.value)
        coVerifyOrder {
            repo.uploadCleaningPhoto(photoFile.absolutePath, "camp-1/le.jpg")
            repo.uploadCleaningPhoto(thumbFile.absolutePath, "camp-1/le_thumb.jpg")
            repo.registerZonePhoto(
                campaignId = "camp-1",
                zoneCode = "LE",
                storagePath = "camp-1/le.jpg",
                thumbnailPath = "camp-1/le_thumb.jpg",
                filename = "le.jpg",
                captureOrder = 1,
                capturedAt = null,
                metadata = null
            )
        }
    }

    @Test
    fun `finalize waits until every photo operation has synced`() = runTest(scheduler) {
        var registerAttempts = 0
        coEvery { repo.registerZonePhoto(any(), any(), any(), any(), any(), any(), any(), any()) } answers {
            registerAttempts++
            if (registerAttempts == 1) Result.failure(java.io.IOException("no signal")) else Result.success(Unit)
        }
        val manager = newManager()
        manager.enqueuePhoto()
        manager.enqueueFinalize("camp-1")
        advanceUntilIdle()

        assertEquals(2, registerAttempts)
        assertTrue(dao.rows().all { it.status == "completed" })
        coVerifyOrder {
            repo.registerZonePhoto(any(), any(), any(), any(), any(), any(), any(), any()) // failed
            repo.registerZonePhoto(any(), any(), any(), any(), any(), any(), any(), any()) // ok
            repo.finalizeCleaning("camp-1")
        }
    }

    @Test
    fun `a missing thumbnail is skipped but the photo is still registered`() = runTest(scheduler) {
        val manager = newManager()
        manager.enqueuePhoto(thumbPath = "/missing/thumb.jpg")
        advanceUntilIdle()

        assertTrue(dao.rows().all { it.status == "completed" })
        coVerify(exactly = 0) { repo.uploadCleaningPhoto("/missing/thumb.jpg", any()) }
        coVerify(exactly = 1) { repo.registerZonePhoto(any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a missing primary file is never registered and hands off to WorkManager`() = runTest(scheduler) {
        val manager = newManager()
        manager.enqueuePhoto(localPath = "/missing/photo.jpg")
        advanceUntilIdle()

        coVerify(exactly = 0) { repo.registerZonePhoto(any(), any(), any(), any(), any(), any(), any(), any()) }
        assertEquals(UploadState.ERROR, manager.state.value)
        assertTrue(dao.rows().first { it.operationType == "register_photo" }.status != "completed")
        verify(atLeast = 2) { CleaningSyncWorker.triggerImmediateSync(any()) }
    }

    @Test
    fun `rows left in uploading by a dead session are rescued and processed`() = runTest(scheduler) {
        dao.insert(
            CleaningSyncQueueEntity(
                operationType = "register_photo", campaignId = "camp-1", zoneCode = "LE", captureOrder = 1,
                localFilePath = null, storagePath = "camp-1/le.jpg", thumbnailLocalPath = null,
                thumbnailStoragePath = null, filename = "le.jpg", capturedAt = null, status = "uploading"
            )
        )
        val manager = newManager()
        advanceUntilIdle()

        assertEquals("completed", dao.rows().single().status)
        coVerify(exactly = 1) { repo.registerZonePhoto(any(), any(), any(), any(), any(), any(), any(), any()) }
        assertEquals(UploadState.COMPLETED, manager.state.value)
    }
}

private class InMemoryCleaningQueueDao : CleaningSyncQueueDao {
    private val store = LinkedHashMap<Long, CleaningSyncQueueEntity>()
    private var nextId = 1L

    fun rows(): List<CleaningSyncQueueEntity> = synchronized(store) { store.values.toList() }

    override suspend fun insert(entity: CleaningSyncQueueEntity): Long = synchronized(store) {
        val id = if (entity.id == 0L) nextId++ else entity.id
        store[id] = entity.copy(id = id)
        id
    }
    override suspend fun update(entity: CleaningSyncQueueEntity) {
        synchronized(store) { store[entity.id] = entity }
    }

    override suspend fun getPendingBatch(limit: Int) = rows().filter { it.status == "pending" }.take(limit)
    override suspend fun getRetryable() = rows().filter { it.status == "failed" }
    override fun getPendingCountFlow(): Flow<Int> = flowOf(0)
    override suspend fun getPendingCount() = rows().count { it.status == "pending" || it.status == "failed" }
    override fun getPendingPhotoCountFlow(): Flow<Int> = flowOf(0)
    override suspend fun getPendingPhotosForZone(campaignId: String, zoneCode: String) = rows().count {
        it.campaignId == campaignId && it.zoneCode == zoneCode && it.operationType == "register_photo" &&
            (it.status == "pending" || it.status == "failed")
    }
    override suspend fun getUnsyncedPhotoOpsForCampaign(campaignId: String) =
        rows().count { it.campaignId == campaignId && it.operationType != "finalize_cleaning" && it.status != "completed" }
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

    private fun mutate(id: Long, f: (CleaningSyncQueueEntity) -> CleaningSyncQueueEntity) {
        synchronized(store) { store[id]?.let { store[id] = f(it) } }
    }
}
