package com.coreinsight.drone.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A pending hoist-certification operation in the offline sync queue.
 *
 * Mirrors [CleaningSyncQueueEntity] but scoped by campaign + item_code and with an extra
 * 'upsert_item' op so the typed state (passed / measurement) also persists offline-first.
 *
 * Operations are processed FIFO when connectivity is restored.
 */
@Entity(tableName = "hoist_sync_queue")
data class HoistCertSyncQueueEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    @ColumnInfo(name = "operation_type")
    val operationType: String,          // "upload_photo", "upload_thumbnail", "register_photo", "upsert_item", "finalize_hoist"

    @ColumnInfo(name = "campaign_id")
    val campaignId: String,

    @ColumnInfo(name = "item_code")
    val itemCode: String,

    @ColumnInfo(name = "item_type")
    val itemType: String? = null,       // for upsert_item / register_photo

    @ColumnInfo(name = "passed")
    val passed: Boolean? = null,        // for upsert_item (CHECK)

    @ColumnInfo(name = "measurement_value")
    val measurementValue: String? = null,  // for upsert_item (MEASUREMENT)

    @ColumnInfo(name = "measurement_unit")
    val measurementUnit: String? = null,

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
