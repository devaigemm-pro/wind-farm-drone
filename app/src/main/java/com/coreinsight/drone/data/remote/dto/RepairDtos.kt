package com.coreinsight.drone.data.remote.dto

import com.google.gson.annotations.SerializedName

// ─── Quote (repair campaign, grouped by turbine) ─────────────────

data class QuoteDto(
    val id: String,
    @SerializedName("turbine_id") val turbineId: String?,
    @SerializedName("wind_farm_id") val windFarmId: String?,
    val status: String?,
    val turbine: TurbineRefDto?
)

// ─── Work Order (with joined defect/turbine for the repair list) ──

data class WorkOrderDto(
    val id: String,
    @SerializedName("quote_id") val quoteId: String?,
    @SerializedName("defect_id") val defectId: String?,
    @SerializedName("turbine_id") val turbineId: String?,
    @SerializedName("wind_farm_id") val windFarmId: String?,
    @SerializedName("blade_side") val bladeSide: String?,
    val status: String?,
    val turbine: TurbineRefDto?,
    val defect: DefectRefDto?,
    // 1-to-1 embed: PostgREST returns a single object (or null), not an array
    val repair: RepairDto?
)

data class TurbineRefDto(
    val name: String?,
    @SerializedName("wind_farm_id") val windFarmId: String?
)

data class DefectRefDto(
    val type: String?,
    val description: String?,
    val severity: Int?,
    // face/edge of the blade: LE / TE / SS / PS
    val side: String?,
    // radius from blade root (meters)
    @SerializedName("distance_from_root") val distanceFromRoot: Double?,
    // defect -> inspection -> blade (for A/B/C classification)
    val inspection: InspectionRefDto?
)

data class InspectionRefDto(
    val blade: BladeRefDto?
)

data class BladeRefDto(
    val position: Int?,
    @SerializedName("serial_number") val serialNumber: String?
)

// ─── Repair ───────────────────────────────────────────────────────

data class RepairDto(
    val id: String,
    @SerializedName("work_order_id") val workOrderId: String?,
    @SerializedName("defect_id") val defectId: String?,
    @SerializedName("turbine_id") val turbineId: String?,
    @SerializedName("technician_id") val technicianId: String?,
    val status: String?,
    @SerializedName("current_stage") val currentStage: String?
)

data class CreateRepairRequest(
    @SerializedName("work_order_id") val workOrderId: String,
    @SerializedName("defect_id") val defectId: String?,
    @SerializedName("turbine_id") val turbineId: String?,
    @SerializedName("technician_id") val technicianId: String,
    val status: String = "in_progress"
)

data class UpdateRepairRequest(
    @SerializedName("current_stage") val currentStage: String? = null,
    val status: String? = null,
    @SerializedName("completed_at") val completedAt: String? = null
)

// ─── Defect / work order / campaign updates (on finalize) ─────────

data class UpdateDefectRequest(
    val resolved: Boolean
)

data class UpdateWorkOrderRequest(
    val status: String
)

data class CampaignRefDto(
    val id: String,
    val status: String?,
    @SerializedName("quote_id") val quoteId: String?
)

/** A real repair campaign row (campaign table, type = 'repair'). */
data class RepairCampaignRowDto(
    val id: String,
    val name: String?,
    val status: String?,
    @SerializedName("quote_id") val quoteId: String?,
    @SerializedName("turbine_id") val turbineId: String?,
    @SerializedName("wind_farm_id") val windFarmId: String?,
    val turbine: TurbineRefDto?,
    @SerializedName("wind_farm") val windFarm: WindFarmRefDto?
)

/** Wind farm name lookup for the campaign card title. */
data class WindFarmRefDto(
    val name: String?
)
/** Work order → turbine → wind farm name (to pick the repair stage catalog per park). */
data class WorkOrderParkDto(
    val id: String,
    val turbine: TurbineParkDto?
)
data class TurbineParkDto(
    @SerializedName("wind_farm") val windFarm: WindFarmRefDto?
)
// UpdateCampaignRequest is declared in DataDtos.kt (status + created_by, both nullable)
// and reused here for the "repair_done" campaign transition.

// ─── Repair Stage ─────────────────────────────────────────────────

data class RepairStageDto(
    val id: String,
    @SerializedName("repair_id") val repairId: String?,
    @SerializedName("stage_code") val stageCode: String?,
    @SerializedName("stage_label") val stageLabel: String?,
    @SerializedName("sort_order") val sortOrder: Int?,
    val note: String?,
    val status: String?,
    // Damage-analysis span (stage 2 / "analisis_falla" only).
    @SerializedName("z1") val z1: Double? = null,
    @SerializedName("z2") val z2: Double? = null,
    // Optional-group support ("Laminación interior").
    @SerializedName("optional") val optional: Boolean? = null,
    @SerializedName("enabled") val enabled: Boolean? = null
)

data class CreateRepairStageRequest(
    @SerializedName("repair_id") val repairId: String,
    @SerializedName("stage_code") val stageCode: String,
    @SerializedName("stage_label") val stageLabel: String,
    @SerializedName("sort_order") val sortOrder: Int,
    val status: String = "pending",
    @SerializedName("optional") val optional: Boolean = false,
    @SerializedName("enabled") val enabled: Boolean = true
)

data class UpdateRepairStageRequest(
    val note: String? = null,
    val status: String? = null,
    @SerializedName("z1") val z1: Double? = null,
    @SerializedName("z2") val z2: Double? = null,
    @SerializedName("enabled") val enabled: Boolean? = null,
    @SerializedName("sort_order") val sortOrder: Int? = null,
    @SerializedName("stage_label") val stageLabel: String? = null,
    @SerializedName("optional") val optional: Boolean? = null
)

// ─── Repair Photo ─────────────────────────────────────────────────

/** Defect number + identifier lookup (web-maintained, loaded from the defect sheet). */
data class DefectNumberDto(
    val id: String,
    @SerializedName("defect_number") val defectNumber: String?,
    @SerializedName("defect_identifier") val defectIdentifier: String? = null
)

/** Lightweight projection to count photos per stage in one query (getRepair). */
data class RepairPhotoStageIdDto(
    @SerializedName("repair_stage_id") val repairStageId: String?
)

/** Read model for a stored repair photo (to show in review mode). */
data class RepairPhotoDto(
    val id: String?,
    @SerializedName("storage_path") val storagePath: String?,
    @SerializedName("thumbnail_path") val thumbnailPath: String?,
    val filename: String?,
    @SerializedName("capture_order") val captureOrder: Int?,
    @SerializedName("captured_at") val capturedAt: String?
)

data class RegisterRepairPhotoRequest(
    @SerializedName("repair_id") val repairId: String,
    @SerializedName("repair_stage_id") val repairStageId: String,
    @SerializedName("stage_code") val stageCode: String,
    @SerializedName("storage_path") val storagePath: String,
    @SerializedName("thumbnail_path") val thumbnailPath: String?,
    val filename: String,
    @SerializedName("capture_order") val captureOrder: Int,
    @SerializedName("captured_at") val capturedAt: String?,
    val metadata: Map<String, Any?>?
)
