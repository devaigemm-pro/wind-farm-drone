package com.coreinsight.drone.data.remote

import com.coreinsight.drone.data.remote.dto.*
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Query

/**
 * READ-ONLY endpoints for the "Avance de campañas" dashboard (same data as the web).
 *
 * PostgREST returns at most 1000 rows per request, so every method takes limit/offset
 * and a stable `order=id`; the repository pages until a short page is returned and
 * splits `in.(...)` filters into chunks.
 */
interface SupabaseProgressApi {

    @GET("rest/v1/wind_farm")
    suspend fun getWindFarms(
        @Query("select") select: String = "id,name",
        @Query("order") order: String = "name.asc",
        @Query("limit") limit: Int = 1000,
        @Query("offset") offset: Int = 0
    ): Response<List<ProgressWindFarmDto>>

    /** Campaigns filtered by park + type, or by parent ids. Null filters are omitted. */
    @GET("rest/v1/campaign")
    suspend fun getCampaigns(
        @Query("select") select: String,
        @Query("wind_farm_id") windFarmFilter: String? = null,     // "eq.{id}"
        @Query("type") typeFilter: String? = null,                 // "eq.cleaning"
        @Query("parent_campaign_id") parentFilter: String? = null, // "in.(a,b)"
        @Query("order") order: String = "id.asc",
        @Query("limit") limit: Int = 1000,
        @Query("offset") offset: Int = 0
    ): Response<List<ProgressCampaignDto>>

    @GET("rest/v1/cleaning_photo")
    suspend fun getCleaningPhotos(
        @Query("campaign_id") campaignFilter: String,              // "in.(a,b)"
        @Query("select") select: String = "campaign_id,zone_code,captured_at,created_at",
        @Query("order") order: String = "id.asc",
        @Query("limit") limit: Int = 1000,
        @Query("offset") offset: Int = 0
    ): Response<List<ProgressCleaningPhotoDto>>

    @GET("rest/v1/hoist_cert_item")
    suspend fun getHoistItems(
        @Query("campaign_id") campaignFilter: String,
        @Query("select") select: String = "campaign_id,item_code,passed,measurement_value,created_at",
        @Query("order") order: String = "id.asc",
        @Query("limit") limit: Int = 1000,
        @Query("offset") offset: Int = 0
    ): Response<List<ProgressHoistItemDto>>

    @GET("rest/v1/hoist_cert_photo")
    suspend fun getHoistPhotos(
        @Query("campaign_id") campaignFilter: String,
        @Query("select") select: String = "campaign_id,item_code,captured_at,created_at",
        @Query("order") order: String = "id.asc",
        @Query("limit") limit: Int = 1000,
        @Query("offset") offset: Int = 0
    ): Response<List<ProgressHoistPhotoDto>>

    @GET("rest/v1/work_order")
    suspend fun getWorkOrders(
        @Query("quote_id") quoteFilter: String,
        @Query("select") select: String = "id,quote_id,blade_side,turbine:turbine_id(name)",
        @Query("order") order: String = "id.asc",
        @Query("limit") limit: Int = 1000,
        @Query("offset") offset: Int = 0
    ): Response<List<ProgressWorkOrderDto>>

    @GET("rest/v1/repair")
    suspend fun getRepairs(
        @Query("work_order_id") workOrderFilter: String,
        @Query("select") select: String = "id,work_order_id,status,completed_at",
        @Query("order") order: String = "id.asc",
        @Query("limit") limit: Int = 1000,
        @Query("offset") offset: Int = 0
    ): Response<List<ProgressRepairDto>>

    @GET("rest/v1/repair_stage")
    suspend fun getRepairStages(
        @Query("repair_id") repairFilter: String,
        @Query("select") select: String = "id,repair_id,optional,enabled",
        @Query("order") order: String = "id.asc",
        @Query("limit") limit: Int = 1000,
        @Query("offset") offset: Int = 0
    ): Response<List<ProgressRepairStageDto>>

    @GET("rest/v1/repair_photo")
    suspend fun getRepairPhotos(
        @Query("repair_stage_id") stageFilter: String,
        @Query("select") select: String = "repair_stage_id,captured_at,created_at",
        @Query("order") order: String = "id.asc",
        @Query("limit") limit: Int = 1000,
        @Query("offset") offset: Int = 0
    ): Response<List<ProgressRepairPhotoDto>>
}
