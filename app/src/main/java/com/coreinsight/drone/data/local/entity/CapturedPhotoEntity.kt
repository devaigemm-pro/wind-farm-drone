package com.coreinsight.drone.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Local record of every photo captured during a mission.
 * Persisted BEFORE upload attempt to ensure zero data loss.
 */
@Entity(tableName = "captured_photos")
data class CapturedPhotoEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    @ColumnInfo(name = "campaign_id")
    val campaignId: String,

    @ColumnInfo(name = "blade_id")
    val bladeId: String,

    @ColumnInfo(name = "face")
    val face: String,

    @ColumnInfo(name = "radial_position")
    val radialPosition: Double,

    @ColumnInfo(name = "flight_plan_order")
    val flightPlanOrder: Int,

    @ColumnInfo(name = "filename")
    val filename: String,

    @ColumnInfo(name = "local_file_path")
    val localFilePath: String,

    @ColumnInfo(name = "thumbnail_local_path")
    val thumbnailLocalPath: String?,

    @ColumnInfo(name = "captured_at")
    val capturedAt: String,

    @ColumnInfo(name = "metadata_json")
    val metadataJson: String?,

    @ColumnInfo(name = "quality")
    val quality: String = "ok",         // "ok", "blurry", "overexposed", "underexposed"

    @ColumnInfo(name = "sharpness_score")
    val sharpnessScore: Double?,

    @ColumnInfo(name = "uploaded")
    val uploaded: Boolean = false,

    @ColumnInfo(name = "registered")
    val registered: Boolean = false,

    @ColumnInfo(name = "remote_storage_path")
    val remoteStoragePath: String? = null,

    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis()
)
