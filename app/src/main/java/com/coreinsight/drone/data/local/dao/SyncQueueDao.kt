package com.coreinsight.drone.data.local.dao

import androidx.room.*
import com.coreinsight.drone.data.local.entity.SyncQueueEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SyncQueueDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: SyncQueueEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<SyncQueueEntity>)

    @Update
    suspend fun update(entity: SyncQueueEntity)

    @Delete
    suspend fun delete(entity: SyncQueueEntity)

    @Query("SELECT * FROM sync_queue WHERE status = 'pending' ORDER BY created_at ASC")
    suspend fun getPendingOperations(): List<SyncQueueEntity>

    @Query("SELECT * FROM sync_queue WHERE status = 'pending' ORDER BY created_at ASC LIMIT :limit")
    suspend fun getPendingBatch(limit: Int): List<SyncQueueEntity>

    @Query("SELECT * FROM sync_queue WHERE status = 'failed' AND retry_count < max_retries ORDER BY created_at ASC")
    suspend fun getRetryableOperations(): List<SyncQueueEntity>

    // ─── Campaign-scoped processing ────────────────────────────────

    @Query("SELECT * FROM sync_queue WHERE campaign_id = :campaignId AND status = 'pending' ORDER BY created_at ASC LIMIT :limit")
    suspend fun getPendingBatchForCampaign(campaignId: String, limit: Int): List<SyncQueueEntity>

    @Query("SELECT * FROM sync_queue WHERE campaign_id = :campaignId AND status = 'failed' AND retry_count < max_retries ORDER BY created_at ASC")
    suspend fun getRetryableForCampaign(campaignId: String): List<SyncQueueEntity>

    @Query("SELECT COUNT(*) FROM sync_queue WHERE campaign_id = :campaignId AND (status = 'pending' OR status = 'failed')")
    suspend fun getPendingCountForCampaign(campaignId: String): Int

    @Query("SELECT COUNT(*) FROM sync_queue WHERE status = 'pending' OR status = 'failed'")
    fun getPendingCountFlow(): Flow<Int>

    @Query("SELECT COUNT(*) FROM sync_queue WHERE status = 'pending' OR status = 'failed'")
    suspend fun getPendingCount(): Int

    @Query("SELECT COUNT(*) FROM sync_queue WHERE campaign_id = :campaignId AND status = 'completed'")
    suspend fun getCompletedCount(campaignId: String): Int

    // ─── Photo-level counting per campaign (register_photo = 1 per real photo) ──

    @Query("SELECT COUNT(*) FROM sync_queue WHERE campaign_id = :campaignId AND operation_type = 'register_photo'")
    fun getTotalPhotosFlow(campaignId: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM sync_queue WHERE campaign_id = :campaignId AND operation_type = 'register_photo' AND status = 'completed'")
    fun getUploadedPhotosFlow(campaignId: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM sync_queue WHERE campaign_id = :campaignId AND operation_type = 'register_photo' AND status = 'failed'")
    fun getFailedPhotosFlow(campaignId: String): Flow<Int>

    /**
     * Unfinished file uploads (full photo / thumbnail) of ONE photo. register_photo must wait
     * until this returns 0, so a DB row is never registered without its binary.
     * Photo identity = storage_path (upload_photo) or thumbnail_storage_path (upload_photo and
     * upload_thumbnail). Paths are unique per photo; NULL never equals a value, and callers
     * pass "" when absent (no row stores '').
     */
    @Query(
        "SELECT COUNT(*) FROM sync_queue WHERE campaign_id = :campaignId " +
            "AND operation_type IN ('upload_photo', 'upload_thumbnail') " +
            "AND status != 'completed' " +
            "AND (storage_path = :storagePath OR thumbnail_storage_path = :thumbPath)"
    )
    suspend fun getUnsyncedUploadsForPhoto(campaignId: String, storagePath: String, thumbPath: String): Int

    @Query("UPDATE sync_queue SET status = 'uploading', last_attempt_at = :timestamp WHERE id = :id")
    suspend fun markUploading(id: Long, timestamp: Long = System.currentTimeMillis())

    @Query("UPDATE sync_queue SET status = 'completed' WHERE id = :id")
    suspend fun markCompleted(id: Long)

    @Query("UPDATE sync_queue SET status = 'failed', retry_count = retry_count + 1, error_message = :error, last_attempt_at = :timestamp WHERE id = :id")
    suspend fun markFailed(id: Long, error: String?, timestamp: Long = System.currentTimeMillis())

    @Query("DELETE FROM sync_queue WHERE status = 'completed'")
    suspend fun clearCompleted()

    @Query("DELETE FROM sync_queue WHERE campaign_id = :campaignId")
    suspend fun clearForCampaign(campaignId: String)

    @Query("DELETE FROM sync_queue")
    suspend fun clearAll()
}
