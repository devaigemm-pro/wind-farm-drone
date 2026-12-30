package com.coreinsight.drone.data.remote.dto

import com.google.gson.JsonElement
import com.google.gson.annotations.SerializedName

/**
 * Read-only DTOs for the "Avance de campañas" dashboard. All fields are nullable and
 * timestamps stay as raw strings (parsed in the repository) so a missing column or an
 * unexpected date format never crashes Gson.
 */

data class ProgressWindFarmDto(
    @SerializedName("id") val id: String? = null,
    @SerializedName("name") val name: String? = null
)

data class ProgressTurbineNameDto(
    @SerializedName("name") val name: String? = null
)

data class ProgressCampaignDto(
    @SerializedName("id") val id: String? = null,
    @SerializedName("name") val name: String? = null,
    @SerializedName("type") val type: String? = null,
    @SerializedName("created_at") val createdAt: String? = null,
    @SerializedName("quote_id") val quoteId: String? = null,
    @SerializedName("parent_campaign_id") val parentCampaignId: String? = null,
    @SerializedName("turbine") val turbine: ProgressTurbineNameDto? = null
)

data class ProgressCleaningPhotoDto(
    @SerializedName("campaign_id") val campaignId: String? = null,
    @SerializedName("zone_code") val zoneCode: String? = null,
    @SerializedName("captured_at") val capturedAt: String? = null,
    @SerializedName("created_at") val createdAt: String? = null
)

data class ProgressHoistItemDto(
    @SerializedName("campaign_id") val campaignId: String? = null,
    @SerializedName("item_code") val itemCode: String? = null,
    @SerializedName("passed") val passed: Boolean? = null,
    // numeric or text depending on the column type -> keep raw
    @SerializedName("measurement_value") val measurementValue: JsonElement? = null,
    @SerializedName("created_at") val createdAt: String? = null
)

data class ProgressHoistPhotoDto(
    @SerializedName("campaign_id") val campaignId: String? = null,
    @SerializedName("item_code") val itemCode: String? = null,
    @SerializedName("captured_at") val capturedAt: String? = null,
    @SerializedName("created_at") val createdAt: String? = null
)

data class ProgressWorkOrderDto(
    @SerializedName("id") val id: String? = null,
    @SerializedName("quote_id") val quoteId: String? = null,
    @SerializedName("blade_side") val bladeSide: String? = null,
    @SerializedName("turbine") val turbine: ProgressTurbineNameDto? = null
)

data class ProgressRepairDto(
    @SerializedName("id") val id: String? = null,
    @SerializedName("work_order_id") val workOrderId: String? = null,
    @SerializedName("status") val status: String? = null,
    @SerializedName("completed_at") val completedAt: String? = null
)

data class ProgressRepairStageDto(
    @SerializedName("id") val id: String? = null,
    @SerializedName("repair_id") val repairId: String? = null,
    @SerializedName("optional") val optional: Boolean? = null,
    @SerializedName("enabled") val enabled: Boolean? = null
)

data class ProgressRepairPhotoDto(
    @SerializedName("repair_stage_id") val repairStageId: String? = null,
    @SerializedName("captured_at") val capturedAt: String? = null,
    @SerializedName("created_at") val createdAt: String? = null
)
