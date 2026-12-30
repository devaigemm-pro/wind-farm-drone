package com.coreinsight.drone.sync

import android.content.Context
import com.coreinsight.drone.data.local.dao.RepairSyncQueueDao
import com.coreinsight.drone.data.local.entity.RepairSyncQueueEntity
import com.coreinsight.drone.domain.repository.RepairRepository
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
import java.io.File

/**
 * Behavior of the repair-photo offline queue: ordering guarantees, retry, skipped thumbnails,
 * stuck-row rescue and hand-off to WorkManager. Runs on virtual time (injected dispatcher).
 */
class RepairUploadManagerTest {

    private val scheduler = TestCoroutineScheduler()
    private lateinit var dao: InMemoryRepairQueueDao
    private lateinit var repo: RepairRepository
    private lateinit var network: NetworkMonitor
    private lateinit var photoFile: File
    private lateinit var thumbFile: File

    @Before
    fun setUp() {
        dao = InMemoryRepairQueueDao()
        repo = mockk()
        network = mockk(relaxed = true)
        every { network.isOnline } returns MutableStateFlow(true)
        coEvery { network.probeUsable() } returns true
        // triggerImmediateSync touches WorkManager (needs a real Context): replace it.
        mockkObject(RepairSyncWorker.Companion)
        every { RepairSyncWorker.triggerImmediateSync(any()) } just runs
        photoFile = File.createTempFile("repair", ".jpg").apply { writeText("x") }
        thumbFile = File.createTempFile("repair-thumb", ".jpg").apply { writeText("x") }
        coEvery { repo.uploadRepairPhoto(any(), any()) } returns Result.success("url")
        coEvery { repo.registerStagePhoto(any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns Result.success(Unit)
        coEvery { repo.finalizeRepair(any(), any()) } returns Result.success(Unit)
    }

    @After
    fun tearDown() {
        unmockkAll()
        photoFile.delete()
        thumbFile.delete()
    }

    private fun newManager() = RepairUploadManager(
        queueDao = dao,
        repairRepository = repo,
        networkMonitor = network,
        appContext = mockk<Context>(relaxed = true),
        ioDispatcher = StandardTestDispatcher(scheduler)
    )

    private suspend fun RepairUploadManager.enqueuePhoto(
        localPath: String = photoFile.absolutePath,
        thumbPath: String? = thumbFile.absolutePath
    ) = enqueue(
        repairId = "rep-1", repairStageId = "stage-1", stageCode = "A1", captureOrder = 1,
        localFilePath = localPath, storagePath = "rep-1/a1.jpg",
        thumbnailLocalPath = thumbPath, thumbnailStoragePath = thumbPath?.let { "rep-1/a1_thumb.jpg" },
        filename = "a1.jpg", capturedAt = null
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
            repo.uploadRepairPhoto(photoFile.absolutePath, "rep-1/a1.jpg")
            repo.uploadRepairPhoto(thumbFile.absolutePath, "rep-1/a1_thumb.jpg")
            repo.registerStagePhoto(
                repairId = "rep-1", repairStageId = "stage-1", stageCode = "A1",
                storagePath = "rep-1/a1.jpg", thumbnailPath = "rep-1/a1_thumb.jpg",
                filename = "a1.jpg", captureOrder = 1, capturedAt = null, metadata = null
            )
        }
    }

    @Test
    fun `finalize waits until every photo operation has synced`() = runTest(scheduler) {
        var registerAttempts = 0
        coEvery { repo.registerStagePhoto(any(), any(), any(), any(), any(), any(), any(), any(), any()) } answers {
            registerAttempts++
            if (registerAttempts == 1) Result.failure(java.io.IOException("no signal")) else Result.success(Unit)
        }
        val manager = newManager()
        manager.enqueuePhoto()
        manager.enqueueFinalize("rep-1", "wo-1")
        advanceUntilIdle()

        assertEquals(2, registerAttempts)
        assertTrue(dao.rows().all { it.status == "completed" })
        coVerifyOrder {
            repo.registerStagePhoto(any(), any(), any(), any(), any(), any(), any(), any(), any()) // failed
            repo.registerStagePhoto(any(), any(), any(), any(), any(), any(), any(), any(), any()) // ok
            repo.finalizeRepair("rep-1", "wo-1")
        }
    }

    @Test
    fun `a missing thumbnail is skipped but the photo is still registered`() = runTest(scheduler) {
        val manager = newManager()
        manager.enqueuePhoto(thumbPath = "/missing/thumb.jpg")
        advanceUntilIdle()

        assertTrue(dao.rows().all { it.status == "completed" })
        coVerify(exactly = 1) { repo.uploadRepairPhoto(photoFile.absolutePath, any()) }
        coVerify(exactly = 0) { repo.uploadRepairPhoto("/missing/thumb.jpg", any()) }
        coVerify(exactly = 1) { repo.registerStagePhoto(any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a missing primary file is never registered and hands off to WorkManager`() = runTest(scheduler) {
        val manager = newManager()
        manager.enqueuePhoto(localPath = "/missing/photo.jpg")
        advanceUntilIdle()

        coVerify(exactly = 0) { repo.registerStagePhoto(any(), any(), any(), any(), any(), any(), any(), any(), any()) }
        assertEquals(UploadState.ERROR, manager.state.value)
        val register = dao.rows().first { it.operationType == "register_photo" }
        assertTrue(register.status != "completed")
        // 1 call from enqueue + 1 from the stall hand-off
        verify(atLeast = 2) { RepairSyncWorker.triggerImmediateSync(any()) }
    }

    @Test
    fun `rows left in uploading by a dead session are rescued and processed`() = runTest(scheduler) {
        dao.insert(
            RepairSyncQueueEntity(
                operationType = "register_photo", repairId = "rep-1", repairStageId = "stage-1",
                stageCode = "A1", captureOrder = 1, localFilePath = null,
                storagePath = "rep-1/a1.jpg", thumbnailLocalPath = null, thumbnailStoragePath = null,
                filename = "a1.jpg", capturedAt = null, status = "uploading"
            )
        )
        val manager = newManager()
        advanceUntilIdle()

        assertEquals("completed", dao.rows().single().status)
        coVerify(exactly = 1) { repo.registerStagePhoto(any(), any(), any(), any(), any(), any(), any(), any(), any()) }
        assertEquals(UploadState.COMPLETED, manager.state.value)
    }
}

/** In-memory implementation of the repair queue DAO. */
private class InMemoryRepairQueueDao : RepairSyncQueueDao {
    private val store = LinkedHashMap<Long, RepairSyncQueueEntity>()
    private var nextId = 1L

    fun rows(): List<RepairSyncQueueEntity> = synchronized(store) { store.values.toList() }

    override suspend fun insert(entity: RepairSyncQueueEntity): Long = synchronized(store) {
        val id = if (entity.id == 0L) nextId++ else entity.id
        store[id] = entity.copy(id = id)
        id
    }
    override suspend fun update(entity: RepairSyncQueueEntity) { synchronized(store) { store[entity.id] = entity } }

    override suspend fun getPendingBatch(limit: Int) = rows().filter { it.status == "pending" }.take(limit)
    override suspend fun getRetryable() = rows().filter { it.status == "failed" }
    override suspend fun getPendingBatchForRepair(repairId: String, limit: Int) =
        getPendingBatch(Int.MAX_VALUE).filter { it.repairId == repairId }.take(limit)
    override suspend fun getRetryableForRepair(repairId: String) = getRetryable().filter { it.repairId == repairId }

    override fun getPendingCountFlow(): Flow<Int> = flowOf(0)
    override suspend fun getPendingCount() = rows().count { it.status == "pending" || it.status == "failed" }
    override fun getPendingPhotoCountFlow(): Flow<Int> = flowOf(0)
    override suspend fun getPendingPhotosForStage(stageId: String) =
        rows().count { it.repairStageId == stageId && it.operationType == "register_photo" && (it.status == "pending" || it.status == "failed") }

    override suspend fun getUnsyncedPhotoOpsForRepair(repairId: String) =
        rows().count { it.repairId == repairId && it.operationType != "finalize_repair" && it.status != "completed" }

    override suspend fun getUnsyncedUploadsForPhoto(repairId: String, storagePath: String, thumbPath: String) =
        rows().count {
            it.repairId == repairId &&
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

    override suspend fun clearCompleted() { synchronized(store) { store.values.removeAll { it.status == "completed" } } }
    override suspend fun clearAll() { synchronized(store) { store.clear() } }

    private fun mutate(id: Long, f: (RepairSyncQueueEntity) -> RepairSyncQueueEntity) {
        synchronized(store) { store[id]?.let { store[id] = f(it) } }
    }
}
