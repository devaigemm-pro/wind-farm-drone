package com.coreinsight.drone.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Represents a pending operation in the offline sync queue.
 * Operations are processed FIFO when connectivity is restored.
 */
@Entity(tableName = "sync_queue")
data class SyncQueueEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    @ColumnInfo(name = "operation_type")
    val operationType: String,          // "upload_photo", "register_photo", "update_status"

    @ColumnInfo(name = "campaign_id")
    val campaignId: String,

    @ColumnInfo(name = "inspection_id")
    val inspectionId: String? = null,

    @ColumnInfo(name = "blade_id")
    val bladeId: String?,

    @ColumnInfo(name = "face")
    val face: String?,

    @ColumnInfo(name = "radial_position")
    val radialPosition: Double?,

    @ColumnInfo(name = "flight_plan_order")
    val flightPlanOrder: Int?,

    @ColumnInfo(name = "local_file_path")
    val localFilePath: String?,

    @ColumnInfo(name = "storage_path")
    val storagePath: String?,

    @ColumnInfo(name = "filename")
    val filename: String?,

    @ColumnInfo(name = "thumbnail_local_path")
    val thumbnailLocalPath: String?,

    @ColumnInfo(name = "thumbnail_storage_path")
    val thumbnailStoragePath: String?,

    @ColumnInfo(name = "captured_at")
    val capturedAt: String?,

    @ColumnInfo(name = "metadata_json")
    val metadataJson: String?,          // JSON serialized PhotoMetadata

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
