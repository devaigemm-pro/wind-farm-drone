package com.coreinsight.drone.data.local.dao

import androidx.room.*
import com.coreinsight.drone.data.local.entity.HoistCertSyncQueueEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface HoistCertSyncQueueDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: HoistCertSyncQueueEntity): Long

    @Update
    suspend fun update(entity: HoistCertSyncQueueEntity)

    @Query("SELECT * FROM hoist_sync_queue WHERE status = 'pending' ORDER BY created_at ASC LIMIT :limit")
    suspend fun getPendingBatch(limit: Int): List<HoistCertSyncQueueEntity>

    // Reintento PERPETUO: toda fila 'failed' es reprocesable sin tope de reintentos.
    @Query("SELECT * FROM hoist_sync_queue WHERE status = 'failed' ORDER BY created_at ASC")
    suspend fun getRetryable(): List<HoistCertSyncQueueEntity>

    // ─── Counts ────────────────────────────────────────────────────

    @Query("SELECT COUNT(*) FROM hoist_sync_queue WHERE status = 'pending' OR status = 'failed'")
    fun getPendingCountFlow(): Flow<Int>

    @Query("SELECT COUNT(*) FROM hoist_sync_queue WHERE status = 'pending' OR status = 'failed'")
    suspend fun getPendingCount(): Int

    /** Conteo de FOTOS (no filas): una fila register_photo por foto. */
    @Query("SELECT COUNT(*) FROM hoist_sync_queue WHERE operation_type = 'register_photo' AND (status = 'pending' OR status = 'failed')")
    fun getPendingPhotoCountFlow(): Flow<Int>

    /** Photos still not synced for a given item (pending or failed register_photo ops). */
    @Query("SELECT COUNT(*) FROM hoist_sync_queue WHERE campaign_id = :campaignId AND item_code = :itemCode AND operation_type = 'register_photo' AND (status = 'pending' OR status = 'failed')")
    suspend fun getPendingPhotosForItem(campaignId: String, itemCode: String): Int

    /**
     * Count operations for a campaign that are NOT yet completed (photos + item upserts).
     * Used to hold back a queued "finalize_hoist" until everything has synced.
     */
    @Query("SELECT COUNT(*) FROM hoist_sync_queue WHERE campaign_id = :campaignId AND operation_type != 'finalize_hoist' AND status != 'completed'")
    suspend fun getUnsyncedOpsForCampaign(campaignId: String): Int

    /**
     * Upload ops (photo + thumbnail) of ONE photo not yet completed. Used to hold back its
     * "register_photo" so no row is registered without its binary. Pass "" as [thumbPath]
     * when the photo has no thumbnail (NULL never equals '').
     */
    @Query("SELECT COUNT(*) FROM hoist_sync_queue WHERE campaign_id = :campaignId AND operation_type IN ('upload_photo','upload_thumbnail') AND status != 'completed' AND (storage_path = :storagePath OR thumbnail_storage_path = :thumbPath)")
    suspend fun getUnsyncedUploadsForPhoto(campaignId: String, storagePath: String, thumbPath: String): Int

    // ─── Status transitions ────────────────────────────────────────

    @Query("UPDATE hoist_sync_queue SET status = 'uploading', last_attempt_at = :timestamp WHERE id = :id")
    suspend fun markUploading(id: Long, timestamp: Long = System.currentTimeMillis())

    /** Rescata ítems huérfanos en 'uploading' de una sesión muerta (reprocesar es idempotente). */
    @Query("UPDATE hoist_sync_queue SET status = 'pending' WHERE status = 'uploading'")
    suspend fun resetStuckUploading()

    @Query("UPDATE hoist_sync_queue SET status = 'completed' WHERE id = :id")
    suspend fun markCompleted(id: Long)

    @Query("UPDATE hoist_sync_queue SET status = 'failed', retry_count = retry_count + 1, error_message = :error, last_attempt_at = :timestamp WHERE id = :id")
    suspend fun markFailed(id: Long, error: String?, timestamp: Long = System.currentTimeMillis())

    @Query("DELETE FROM hoist_sync_queue WHERE status = 'completed'")
    suspend fun clearCompleted()

    @Query("DELETE FROM hoist_sync_queue")
    suspend fun clearAll()
}
