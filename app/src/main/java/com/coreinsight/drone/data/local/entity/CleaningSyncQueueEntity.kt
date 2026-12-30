package com.coreinsight.drone.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A pending cleaning-photo operation in the offline sync queue.
 *
 * Kept separate from [RepairSyncQueueEntity]: cleaning photos are scoped by
 * campaign + zone_code instead of repair + stage, so they get their own queue.
 *
 * Operations are processed FIFO when connectivity is restored.
 */
@Entity(tableName = "cleaning_sync_queue")
data class CleaningSyncQueueEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    @ColumnInfo(name = "operation_type")
    val operationType: String,          // "upload_photo", "upload_thumbnail", "register_photo", "finalize_cleaning"

    @ColumnInfo(name = "campaign_id")
    val campaignId: String,

    @ColumnInfo(name = "zone_code")
    val zoneCode: String,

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
