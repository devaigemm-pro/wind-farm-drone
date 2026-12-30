package com.coreinsight.drone.data.remote.dto

import com.google.gson.annotations.SerializedName

// ─── Profile ─────────────────────────────────────────────────────

data class ProfileDto(
    val id: String,
    val email: String?,
    @SerializedName("full_name")
    val fullName: String?,
    val role: String?,
    @SerializedName("avatar_url")
    val avatarUrl: String?
)

// ─── Wind Farm ───────────────────────────────────────────────────

data class WindFarmDto(
    val id: String,
    val name: String,
    val latitude: Double?,
    val longitude: Double?,
    val country: String?
)

// ─── Turbine ─────────────────────────────────────────────────────

data class TurbineDto(
    val id: String,
    @SerializedName("wind_farm_id")
    val windFarmId: String,
    val name: String,
    val model: String?,
    @SerializedName("power_kw")
    val powerKw: Int?,
    val latitude: Double?,
    val longitude: Double?,
    @SerializedName("hub_height")
    val hubHeight: Double?,
    val anticlockwise: Boolean?,
    @SerializedName("blade")
    val blades: List<BladeDto>?
)

data class BladeDto(
    val id: String,
    @SerializedName("turbine_id")
    val turbineId: String,
    val position: Int,
    @SerializedName("serial_number")
    val serialNumber: String?,
    @SerializedName("length_meters")
    val lengthMeters: Double?
)

// ─── Campaign ────────────────────────────────────────────────────

data class CampaignDto(
    val id: String,
    val name: String?,
    val status: String?,
    @SerializedName("created_by")
    val createdBy: String?,
    @SerializedName("wind_farm_id")
    val windFarmId: String?,
    @SerializedName("wind_farm_name")
    val windFarmName: String?,
    @SerializedName("created_at")
    val createdAt: String?,
    @SerializedName("updated_at")
    val updatedAt: String?
)

data class CreateCampaignRequest(
    val name: String,
    @SerializedName("wind_farm_id")
    val windFarmId: String,
    val status: String = "awaiting_photos",
    @SerializedName("created_by")
    val createdBy: String
)

/** Body for rpc/set_field_campaign_status (technician-safe cleaning/hoist status change). */
data class SetCampaignStatusRequest(
    @SerializedName("p_campaign_id") val campaignId: String,
    @SerializedName("p_status") val status: String
)

data class UpdateCampaignRequest(
    val status: String? = null,
    @SerializedName("created_by")
    val createdBy: String? = null
)

// ─── Inspection ──────────────────────────────────────────────────

data class InspectionDto(
    val id: String,
    @SerializedName("campaign_id")
    val campaignId: String?,
    @SerializedName("turbine_id")
    val turbineId: String?,
    @SerializedName("turbine_name")
    val turbineName: String?,
    @SerializedName("inspector_id")
    val inspectorId: String?,
    val stage: String?,
    @SerializedName("vertical_blade")
    val verticalBlade: String?,
    @SerializedName("created_at")
    val createdAt: String?
)

data class CreateInspectionRequest(
    @SerializedName("campaign_id")
    val campaignId: String,
    @SerializedName("turbine_id")
    val turbineId: String,
    @SerializedName("inspector_id")
    val inspectorId: String,
    val stage: String = "planned"
)

data class UpdateInspectionRequest(
    val stage: String? = null,
    @SerializedName("vertical_blade")
    val verticalBlade: String? = null
)

// ─── Inspection Photo ────────────────────────────────────────────

data class InspectionPhotoDto(
    val id: String,
    @SerializedName("campaign_id")
    val campaignId: String?,
    @SerializedName("inspection_id")
    val inspectionId: String?,
    @SerializedName("blade_id")
    val bladeId: String?,
    val face: String?,
    @SerializedName("radial_position")
    val radialPosition: Double?,
    @SerializedName("flight_plan_order")
    val flightPlanOrder: Int?,
    @SerializedName("storage_path")
    val storagePath: String?,
    val filename: String?,
    @SerializedName("thumbnail_path")
    val thumbnailPath: String?,
    @SerializedName("width_px")
    val widthPx: Int?,
    @SerializedName("height_px")
    val heightPx: Int?,
    @SerializedName("captured_at")
    val capturedAt: String?,
    @SerializedName("uploaded_at")
    val uploadedAt: String?,
    val analyzed: Boolean?,
    val metadata: Map<String, Any?>?
)

data class RegisterPhotoRequest(
    @SerializedName("campaign_id")
    val campaignId: String,
    @SerializedName("inspection_id")
    val inspectionId: String?,
    @SerializedName("blade_id")
    val bladeId: String,
    val face: String,
    @SerializedName("radial_position")
    val radialPosition: Double,
    @SerializedName("flight_plan_order")
    val flightPlanOrder: Int,
    @SerializedName("storage_path")
    val storagePath: String,
    val filename: String,
    @SerializedName("thumbnail_path")
    val thumbnailPath: String?,
    @SerializedName("captured_at")
    val capturedAt: String?,
    val metadata: Map<String, Any?>?
)

// ─── Flight Config ───────────────────────────────────────────────

data class FlightConfigDto(
    val id: String,
    @SerializedName("model_name")
    val modelName: String,
    @SerializedName("hub_height_m")
    val hubHeightM: Double?,
    @SerializedName("rotor_diameter_m")
    val rotorDiameterM: Double?,
    @SerializedName("blade_length_m")
    val bladeLengthM: Double?,
    @SerializedName("capture_distance_m")
    val captureDistanceM: Double?,
    @SerializedName("overlap_percent")
    val overlapPercent: Double?,
    @SerializedName("photos_per_face")
    val photosPerFace: Int?,
    @SerializedName("preferred_camera")
    val preferredCamera: String?,
    @SerializedName("flight_speed_ms")
    val flightSpeedMs: Double?,
    @SerializedName("gimbal_pitch_le")
    val gimbalPitchLe: Double?,
    @SerializedName("gimbal_pitch_te")
    val gimbalPitchTe: Double?,
    @SerializedName("gimbal_pitch_ss")
    val gimbalPitchSs: Double?,
    @SerializedName("gimbal_pitch_ps")
    val gimbalPitchPs: Double?,
    val notes: String?
)

// ─── Upload Progress ─────────────────────────────────────────────

data class UploadProgressRequest(
    @SerializedName("campaign_id_param")
    val campaignIdParam: String
)

data class BladeUploadProgressDto(
    @SerializedName("blade_id")
    val bladeId: String,
    @SerializedName("blade_position")
    val bladePosition: Int?,
    val face: String?,
    @SerializedName("photo_count")
    val photoCount: Int?,
    @SerializedName("analyzed_count")
    val analyzedCount: Int?
)
