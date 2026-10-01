package com.coreinsight.drone.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A pending repair-photo operation in the offline sync queue.
 *
 * Kept separate from [SyncQueueEntity] (which is modeled around the drone
 * inspection domain: campaign/blade/face/flight_plan_order). Repair photos
 * are scoped by repair + stage instead, so they get their own queue.
 *
 * Operations are processed FIFO when connectivity is restored.
 */
@Entity(tableName = "repair_sync_queue")
data class RepairSyncQueueEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    @ColumnInfo(name = "operation_type")
    val operationType: String,          // "upload_photo", "upload_thumbnail", "register_photo"

    @ColumnInfo(name = "repair_id")
    val repairId: String,

    @ColumnInfo(name = "repair_stage_id")
    val repairStageId: String,

    @ColumnInfo(name = "work_order_id")
    val workOrderId: String? = null,   // only for the "finalize_repair" op

    @ColumnInfo(name = "stage_code")
    val stageCode: String,

    @ColumnInfo(name = "capture_order")
    val captureOrder: Int,

    @ColumnInfo(name = "local_file_path")
    val localFilePath: String?,

    @ColumnInfo(name = "storage_path")
    val storagePath: String?,

    @ColumnInfo(name = "thumbnail_local_path")
    val thumbnailLocalPath: String?,

    @ColumnInfo(name = "thumbnail_storage_path")
    val thumbnailStoragePath: String?,

    @ColumnInfo(name = "filename")
    val filename: String = "",

    @ColumnInfo(name = "captured_at")
    val capturedAt: String?,

    @ColumnInfo(name = "status")
    val status: String = "pending",     // "pending", "uploading", "completed", "failed"

    @ColumnInfo(name = "retry_count")
    val retryCount: Int = 0,

    @ColumnInfo(name = "max_retries")
    val maxRetries: Int = 5,

    @ColumnInfo(name = "error_message")
    val errorMessage: String? = null,

    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis(),

    @ColumnInfo(name = "last_attempt_at")
    val lastAttemptAt: Long? = null
)
