package com.coreinsight.drone.data.local.dao

import androidx.room.*
import com.coreinsight.drone.data.local.entity.RepairSyncQueueEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface RepairSyncQueueDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: RepairSyncQueueEntity): Long

    @Update
    suspend fun update(entity: RepairSyncQueueEntity)

    @Query("SELECT * FROM repair_sync_queue WHERE status = 'pending' ORDER BY created_at ASC LIMIT :limit")
    suspend fun getPendingBatch(limit: Int): List<RepairSyncQueueEntity>

    @Query("SELECT * FROM repair_sync_queue WHERE status = 'failed' AND retry_count < max_retries ORDER BY created_at ASC")
    suspend fun getRetryable(): List<RepairSyncQueueEntity>

    // ─── Repair-scoped processing ──────────────────────────────────

    @Query("SELECT * FROM repair_sync_queue WHERE repair_id = :repairId AND status = 'pending' ORDER BY created_at ASC LIMIT :limit")
    suspend fun getPendingBatchForRepair(repairId: String, limit: Int): List<RepairSyncQueueEntity>

    @Query("SELECT * FROM repair_sync_queue WHERE repair_id = :repairId AND status = 'failed' AND retry_count < max_retries ORDER BY created_at ASC")
    suspend fun getRetryableForRepair(repairId: String): List<RepairSyncQueueEntity>

    // ─── Counts ────────────────────────────────────────────────────

    // "Reprocesable" = pending, o failed que aún tiene reintentos disponibles.
    // Los failed AGOTADOS (retry_count >= max_retries) NO se reprocesan, así que se
    // excluyen del contador para que el indicador "Sincronizando" no quede clavado por
    // filas zombis definitivamente fallidas.
    @Query("SELECT COUNT(*) FROM repair_sync_queue WHERE status = 'pending' OR (status = 'failed' AND retry_count < max_retries)")
    fun getPendingCountFlow(): Flow<Int>

    @Query("SELECT COUNT(*) FROM repair_sync_queue WHERE status = 'pending' OR (status = 'failed' AND retry_count < max_retries)")
    suspend fun getPendingCount(): Int

    /** Fotos definitivamente fallidas (register_photo con reintentos agotados). Para la UI de alerta. */
    @Query("SELECT COUNT(*) FROM repair_sync_queue WHERE operation_type = 'register_photo' AND status = 'failed' AND retry_count >= max_retries")
    fun getFailedCountFlow(): Flow<Int>

    /**
     * Conteo de FOTOS (no filas) todavía por sincronizar. Cada foto genera hasta 3 filas
     * (upload_photo + upload_thumbnail + register_photo); contando solo register_photo se
     * obtiene 1 fila por foto, para que el texto de la UI refleje fotos reales.
     */
    @Query("SELECT COUNT(*) FROM repair_sync_queue WHERE operation_type = 'register_photo' AND (status = 'pending' OR (status = 'failed' AND retry_count < max_retries))")
    fun getPendingPhotoCountFlow(): Flow<Int>

    /** Photos still not synced for a given stage (pending or failed register_photo ops). */
    @Query("SELECT COUNT(*) FROM repair_sync_queue WHERE repair_stage_id = :stageId AND operation_type = 'register_photo' AND (status = 'pending' OR status = 'failed')")
    suspend fun getPendingPhotosForStage(stageId: String): Int

    /**
     * Count photo operations for a repair that are NOT yet completed.
     * Used to hold back a queued "finalize_repair" until all its photos have synced,
     * so the repair is never marked completed on the server while photos are missing.
     */
    @Query("SELECT COUNT(*) FROM repair_sync_queue WHERE repair_id = :repairId AND operation_type != 'finalize_repair' AND status != 'completed'")
    suspend fun getUnsyncedPhotoOpsForRepair(repairId: String): Int

    // ─── Status transitions ────────────────────────────────────────

    @Query("UPDATE repair_sync_queue SET status = 'uploading', last_attempt_at = :timestamp WHERE id = :id")
    suspend fun markUploading(id: Long, timestamp: Long = System.currentTimeMillis())

    /**
     * Rescata ítems huérfanos que quedaron en 'uploading' (la app murió entre markUploading
     * y markCompleted/markFailed). Sin esto no se reprocesan (getPendingBatch=pending,
     * getRetryable=failed) ni se cuentan, y bloquean el finalize para siempre. Reprocesar es
     * idempotente: upload tolera 409 y register también (FIX 1).
     */
    @Query("UPDATE repair_sync_queue SET status = 'pending' WHERE status = 'uploading'")
    suspend fun resetStuckUploading()

    @Query("UPDATE repair_sync_queue SET status = 'completed' WHERE id = :id")
    suspend fun markCompleted(id: Long)

    @Query("UPDATE repair_sync_queue SET status = 'failed', retry_count = retry_count + 1, error_message = :error, last_attempt_at = :timestamp WHERE id = :id")
    suspend fun markFailed(id: Long, error: String?, timestamp: Long = System.currentTimeMillis())

    @Query("DELETE FROM repair_sync_queue WHERE status = 'completed'")
    suspend fun clearCompleted()

    @Query("DELETE FROM repair_sync_queue")
    suspend fun clearAll()
}
