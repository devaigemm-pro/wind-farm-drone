package com.coreinsight.drone.data.remote

import com.coreinsight.drone.data.remote.dto.*
import retrofit2.Response
import retrofit2.http.*

/**
 * Supabase REST endpoints for the repair technician module.
 */
interface SupabaseRepairApi {

    // ─── Repair campaigns (real campaign rows, type = 'repair') ───
    // The source of truth for "a repair campaign" is the campaign table
    // (created by the web), NOT every approved quote. Listing approved
    // quotes showed campaigns that don't actually exist.
    @GET("rest/v1/campaign")
    suspend fun getRepairCampaignRows(
        @Header("Authorization") token: String,
        @Query("type") typeFilter: String = "eq.repair",
        @Query("quote_id") quoteFilter: String = "not.is.null",
        // Only active campaigns: open or in progress. Finalized (repair_done) are hidden.
        @Query("status") statusFilter: String = "in.(repair_open,repair_in_progress)",
        @Query("select") select: String =
            "id,name,status,quote_id,turbine_id,wind_farm_id,turbine(name,wind_farm_id),wind_farm(name)",
        @Query("order") order: String = "created_at.desc"
    ): Response<List<RepairCampaignRowDto>>

    // ─── Single work order (to resolve quote_id / defect_id) ──────
    @GET("rest/v1/work_order")
    suspend fun getWorkOrderById(
        @Header("Authorization") token: String,
        @Query("id") idFilter: String,           // "eq.{workOrderId}"
        @Query("select") select: String = "id,quote_id,defect_id,repair(status)"
    ): Response<List<WorkOrderDto>>

    // ─── Work orders (defects to repair) for a campaign ───────────
    @GET("rest/v1/work_order")
    suspend fun getWorkOrdersByQuote(
        @Header("Authorization") token: String,
        @Query("quote_id") quoteFilter: String,   // "eq.{id}"
        @Query("select") select: String =
            "*,turbine(name,wind_farm_id),defect(type,description,severity,side,distance_from_root,inspection(blade(position,serial_number))),repair(*)",
        @Query("order") order: String = "created_at.desc"
    ): Response<List<WorkOrderDto>>

    // ─── Repair sessions ──────────────────────────────────────────
    @GET("rest/v1/repair")
    suspend fun getRepairByWorkOrder(
        @Header("Authorization") token: String,
        @Query("work_order_id") woFilter: String,   // "eq.{id}"
        @Query("select") select: String = "*"
    ): Response<List<RepairDto>>

    @GET("rest/v1/repair")
    suspend fun getRepairById(
        @Header("Authorization") token: String,
        @Query("id") idFilter: String,
        @Query("select") select: String = "*"
    ): Response<List<RepairDto>>

    @POST("rest/v1/repair")
    @Headers("Prefer: return=representation")
    suspend fun createRepair(
        @Header("Authorization") token: String,
        @Body body: CreateRepairRequest
    ): Response<List<RepairDto>>

    @PATCH("rest/v1/repair")
    @Headers("Prefer: return=representation")
    suspend fun updateRepair(
        @Header("Authorization") token: String,
        @Query("id") idFilter: String,
        @Body body: UpdateRepairRequest
    ): Response<List<RepairDto>>

    // ─── Repair stages ────────────────────────────────────────────
    @GET("rest/v1/repair_stage")
    suspend fun getStages(
        @Header("Authorization") token: String,
        @Query("repair_id") repairFilter: String,
        @Query("select") select: String = "*",
        @Query("order") order: String = "sort_order.asc"
    ): Response<List<RepairStageDto>>

    @POST("rest/v1/repair_stage")
    @Headers("Prefer: return=representation")
    suspend fun createStages(
        @Header("Authorization") token: String,
        @Body body: List<CreateRepairStageRequest>
    ): Response<List<RepairStageDto>>

    @PATCH("rest/v1/repair_stage")
    suspend fun updateStage(
        @Header("Authorization") token: String,
        @Query("id") idFilter: String,
        @Body body: UpdateRepairStageRequest
    ): Response<Unit>

    // Bulk update stages of a repair filtered by stage_code (for the optional group toggle).
    @PATCH("rest/v1/repair_stage")
    suspend fun updateStagesByCodes(
        @Header("Authorization") token: String,
        @Query("repair_id") repairFilter: String,      // "eq.{repairId}"
        @Query("stage_code") codesFilter: String,       // "in.(a,b,c)"
        @Body body: UpdateRepairStageRequest
    ): Response<Unit>

    // ─── Defect numbers (web-maintained codes A27/A28). Best-effort: the
    //     defect_number column may not exist yet until the backend migration
    //     is deployed, so this is queried separately and failures are ignored. ──
    @GET("rest/v1/defect")
    suspend fun getDefectNumbers(
        @Header("Authorization") token: String,
        @Query("id") idFilter: String,          // "in.(id1,id2,...)"
        @Query("select") select: String = "id,defect_number,defect_identifier"
    ): Response<List<DefectNumberDto>>

    // ─── Defect (mark repaired) ───────────────────────────────────
    @PATCH("rest/v1/defect")
    suspend fun updateDefect(
        @Header("Authorization") token: String,
        @Query("id") idFilter: String,           // "eq.{defectId}"
        @Body body: UpdateDefectRequest
    ): Response<Unit>

    // ─── Work order (mark completed) ──────────────────────────────
    @PATCH("rest/v1/work_order")
    suspend fun updateWorkOrder(
        @Header("Authorization") token: String,
        @Query("id") idFilter: String,           // "eq.{workOrderId}"
        @Body body: UpdateWorkOrderRequest
    ): Response<Unit>

    // ─── Repair campaign (campaign row bound to the quote) ────────
    @GET("rest/v1/campaign")
    suspend fun getCampaignByQuote(
        @Header("Authorization") token: String,
        @Query("quote_id") quoteFilter: String,  // "eq.{quoteId}"
        @Query("select") select: String = "id,status,quote_id"
    ): Response<List<CampaignRefDto>>

    @PATCH("rest/v1/campaign")
    suspend fun updateCampaign(
        @Header("Authorization") token: String,
        @Query("quote_id") quoteFilter: String,  // "eq.{quoteId}"
        @Body body: UpdateCampaignRequest
    ): Response<Unit>

    // ─── Repair photos ────────────────────────────────────────────
    @POST("rest/v1/repair_photo")
    suspend fun registerRepairPhoto(
        @Header("Authorization") token: String,
        @Body body: RegisterRepairPhotoRequest
    ): Response<Unit>

    @GET("rest/v1/repair_photo")
    suspend fun getStagePhotoCount(
        @Header("Authorization") token: String,
        @Query("repair_stage_id") stageFilter: String,
        @Query("select") select: String = "id",
        @Header("Prefer") prefer: String = "count=exact"
    ): Response<List<Any>>

    // All photo stage ids for a repair in ONE call, so counts can be computed in memory
    // (replaces the N+1 per-stage getStagePhotoCount calls in getRepair).
    @GET("rest/v1/repair_photo")
    suspend fun getRepairPhotoStageIds(
        @Header("Authorization") token: String,
        @Query("repair_id") repairFilter: String,   // "eq.{repairId}"
        @Query("select") select: String = "repair_stage_id"
    ): Response<List<com.coreinsight.drone.data.remote.dto.RepairPhotoStageIdDto>>

    // List the photos of a stage (for review mode).
    @GET("rest/v1/repair_photo")
    suspend fun getStagePhotos(
        @Header("Authorization") token: String,
        @Query("repair_stage_id") stageFilter: String,   // "eq.{stageId}"
        @Query("select") select: String = "id,storage_path,thumbnail_path,filename,capture_order,captured_at",
        @Query("order") order: String = "capture_order.asc"
    ): Response<List<RepairPhotoDto>>

    // Delete a repair photo row by id.
    @DELETE("rest/v1/repair_photo")
    suspend fun deleteRepairPhoto(
        @Header("Authorization") token: String,
        @Query("id") idFilter: String                    // "eq.{photoId}"
    ): Response<Unit>
}
