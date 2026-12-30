package com.coreinsight.drone.data.remote.dto

import com.google.gson.annotations.SerializedName

// ─── Cleaning campaign (campaign table, type = 'cleaning') ────────

/** A real cleaning campaign row (campaign table, type = 'cleaning'). */
data class CleaningCampaignRowDto(
    val id: String,
    val name: String?,
    val status: String?,
    @SerializedName("turbine_id") val turbineId: String?,
    @SerializedName("wind_farm_id") val windFarmId: String?,
    val turbine: TurbineRefDto?,
    @SerializedName("wind_farm") val windFarm: WindFarmRefDto?
)
// UpdateCampaignRequest (status + created_by, both nullable) is declared in DataDtos.kt
// and reused for the "cleaning_in_progress" / "cleaning_done" campaign transitions.

// ─── Cleaning photo ───────────────────────────────────────────────

/** Lightweight projection to count photos per zone in one query (getCleaning). */
data class CleaningPhotoZoneCodeDto(
    @SerializedName("zone_code") val zoneCode: String?
)

/** Read model for a stored cleaning photo (to show in review / strip). */
data class CleaningPhotoDto(
    val id: String?,
    @SerializedName("zone_code") val zoneCode: String?,
    @SerializedName("storage_path") val storagePath: String?,
    @SerializedName("thumbnail_path") val thumbnailPath: String?,
    val filename: String?,
    @SerializedName("capture_order") val captureOrder: Int?,
    @SerializedName("captured_at") val capturedAt: String?
)

data class RegisterCleaningPhotoRequest(
    @SerializedName("campaign_id") val campaignId: String,
    @SerializedName("zone_code") val zoneCode: String,
    @SerializedName("storage_path") val storagePath: String,
    @SerializedName("thumbnail_path") val thumbnailPath: String?,
    val filename: String,
    @SerializedName("capture_order") val captureOrder: Int,
    @SerializedName("captured_at") val capturedAt: String?,
    val metadata: Map<String, Any?>?
)
