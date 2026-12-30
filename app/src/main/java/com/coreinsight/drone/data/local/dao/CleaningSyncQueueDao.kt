package com.coreinsight.drone.data.local.dao

import androidx.room.*
import com.coreinsight.drone.data.local.entity.CleaningSyncQueueEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CleaningSyncQueueDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: CleaningSyncQueueEntity): Long

    @Update
    suspend fun update(entity: CleaningSyncQueueEntity)

    @Query("SELECT * FROM cleaning_sync_queue WHERE status = 'pending' ORDER BY created_at ASC LIMIT :limit")
    suspend fun getPendingBatch(limit: Int): List<CleaningSyncQueueEntity>

    // Reintento PERPETUO: toda fila 'failed' es reprocesable sin tope de reintentos
    // (las fotos locales existen; el backoff + el WorkManager periódico evitan el loop caliente).
    @Query("SELECT * FROM cleaning_sync_queue WHERE status = 'failed' ORDER BY created_at ASC")
    suspend fun getRetryable(): List<CleaningSyncQueueEntity>

    // ─── Counts ────────────────────────────────────────────────────

    @Query("SELECT COUNT(*) FROM cleaning_sync_queue WHERE status = 'pending' OR status = 'failed'")
    fun getPendingCountFlow(): Flow<Int>

    @Query("SELECT COUNT(*) FROM cleaning_sync_queue WHERE status = 'pending' OR status = 'failed'")
    suspend fun getPendingCount(): Int

    /** Conteo de FOTOS (no filas): una fila register_photo por foto. */
    @Query("SELECT COUNT(*) FROM cleaning_sync_queue WHERE operation_type = 'register_photo' AND (status = 'pending' OR status = 'failed')")
    fun getPendingPhotoCountFlow(): Flow<Int>

    /** Photos still not synced for a given zone (pending or failed register_photo ops). */
    @Query("SELECT COUNT(*) FROM cleaning_sync_queue WHERE campaign_id = :campaignId AND zone_code = :zoneCode AND operation_type = 'register_photo' AND (status = 'pending' OR status = 'failed')")
    suspend fun getPendingPhotosForZone(campaignId: String, zoneCode: String): Int

    /**
     * Count photo operations for a campaign that are NOT yet completed.
     * Used to hold back a queued "finalize_cleaning" until all its photos have synced.
     */
    @Query("SELECT COUNT(*) FROM cleaning_sync_queue WHERE campaign_id = :campaignId AND operation_type != 'finalize_cleaning' AND status != 'completed'")
    suspend fun getUnsyncedPhotoOpsForCampaign(campaignId: String): Int

    /**
     * Count NOT-yet-completed binary uploads (full image and/or thumbnail) of ONE photo.
     * Used to hold back its "register_photo" until the files really exist in storage, so a
     * DB row is never registered without its binary. Pass "" when the photo has no thumbnail
     * (NULL columns never equal '', so no spurious match).
     */
    @Query("SELECT COUNT(*) FROM cleaning_sync_queue WHERE campaign_id = :campaignId AND operation_type IN ('upload_photo','upload_thumbnail') AND status != 'completed' AND (storage_path = :storagePath OR thumbnail_storage_path = :thumbPath)")
    suspend fun getUnsyncedUploadsForPhoto(campaignId: String, storagePath: String, thumbPath: String): Int

    // ─── Status transitions ────────────────────────────────────────

    @Query("UPDATE cleaning_sync_queue SET status = 'uploading', last_attempt_at = :timestamp WHERE id = :id")
    suspend fun markUploading(id: Long, timestamp: Long = System.currentTimeMillis())

    /** Rescata ítems huérfanos en 'uploading' de una sesión muerta (reprocesar es idempotente). */
    @Query("UPDATE cleaning_sync_queue SET status = 'pending' WHERE status = 'uploading'")
    suspend fun resetStuckUploading()

    @Query("UPDATE cleaning_sync_queue SET status = 'completed' WHERE id = :id")
    suspend fun markCompleted(id: Long)

    @Query("UPDATE cleaning_sync_queue SET status = 'failed', retry_count = retry_count + 1, error_message = :error, last_attempt_at = :timestamp WHERE id = :id")
    suspend fun markFailed(id: Long, error: String?, timestamp: Long = System.currentTimeMillis())

    @Query("DELETE FROM cleaning_sync_queue WHERE status = 'completed'")
    suspend fun clearCompleted()

    @Query("DELETE FROM cleaning_sync_queue")
    suspend fun clearAll()
}
