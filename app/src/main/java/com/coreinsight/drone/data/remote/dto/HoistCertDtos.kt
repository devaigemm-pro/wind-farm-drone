package com.coreinsight.drone.data.remote.dto

import com.google.gson.annotations.SerializedName

// ─── Hoist-cert campaign (campaign table, type = 'hoist_certification') ────

/** A real hoist-certification campaign row (campaign table, type = 'hoist_certification'). */
data class HoistCampaignRowDto(
    val id: String,
    val name: String?,
    val status: String?,
    @SerializedName("turbine_id") val turbineId: String?,
    @SerializedName("wind_farm_id") val windFarmId: String?,
    val turbine: TurbineRefDto?,
    @SerializedName("wind_farm") val windFarm: WindFarmRefDto?
)
// UpdateCampaignRequest (status + created_by) is declared in DataDtos.kt and reused for the
// "hoist_in_progress" / "hoist_done" campaign transitions.

// ─── Hoist-cert item (typed state: passed / measurement) ───────────

/** Read model for a stored hoist_cert_item (state of a typed item). */
data class HoistItemDto(
    val id: String?,
    @SerializedName("item_code") val itemCode: String?,
    @SerializedName("item_type") val itemType: String?,
    val passed: Boolean?,
    @SerializedName("measurement_value") val measurementValue: String?,
    @SerializedName("measurement_unit") val measurementUnit: String?
)

/** Upsert body for hoist_cert_item (UNIQUE(campaign_id, item_code) → merge-duplicates). */
data class UpsertHoistItemRequest(
    @SerializedName("campaign_id") val campaignId: String,
    @SerializedName("item_code") val itemCode: String,
    @SerializedName("item_type") val itemType: String,
    val passed: Boolean?,
    @SerializedName("measurement_value") val measurementValue: String?,
    @SerializedName("measurement_unit") val measurementUnit: String?,
    val metadata: Map<String, Any?>? = null
)

/** Lightweight response row for an upserted item (to read back its id). */
data class HoistItemIdDto(
    val id: String?
)

// ─── Hoist-cert photo ──────────────────────────────────────────────

/** Lightweight projection to count photos per item in one query (getHoistCert). */
data class HoistPhotoItemCodeDto(
    @SerializedName("item_code") val itemCode: String?
)

/** Read model for a stored hoist-cert photo (to show in review / strip). */
data class HoistPhotoDto(
    val id: String?,
    @SerializedName("item_code") val itemCode: String?,
    @SerializedName("storage_path") val storagePath: String?,
    @SerializedName("thumbnail_path") val thumbnailPath: String?,
    val filename: String?,
    @SerializedName("capture_order") val captureOrder: Int?,
    @SerializedName("captured_at") val capturedAt: String?
)

data class RegisterHoistPhotoRequest(
    @SerializedName("campaign_id") val campaignId: String,
    @SerializedName("hoist_item_id") val hoistItemId: String?,
    @SerializedName("item_code") val itemCode: String,
    @SerializedName("storage_path") val storagePath: String,
    @SerializedName("thumbnail_path") val thumbnailPath: String?,
    val filename: String,
    @SerializedName("capture_order") val captureOrder: Int,
    @SerializedName("captured_at") val capturedAt: String?,
    val metadata: Map<String, Any?>?
)
