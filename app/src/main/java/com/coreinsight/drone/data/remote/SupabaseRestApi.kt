package com.coreinsight.drone.data.remote

import com.coreinsight.drone.data.remote.dto.*
import retrofit2.Response
import retrofit2.http.*

/**
 * Supabase REST API (PostgREST) endpoints for data operations.
 */
interface SupabaseRestApi {

    // ─── Profiles ────────────────────────────────────────────────
    @GET("rest/v1/profiles")
    suspend fun getProfile(
        @Header("Authorization") token: String,
        @Query("id") idFilter: String,     // "eq.{userId}"
        @Query("select") select: String = "*"
    ): Response<List<ProfileDto>>

    // ─── Wind Farms ──────────────────────────────────────────────
    @GET("rest/v1/wind_farm")
    suspend fun getWindFarms(
        @Header("Authorization") token: String,
        @Query("select") select: String = "*"
    ): Response<List<WindFarmDto>>

    // ─── Turbines ────────────────────────────────────────────────
    @GET("rest/v1/turbine")
    suspend fun getTurbines(
        @Header("Authorization") token: String,
        @Query("wind_farm_id") windFarmFilter: String, // "eq.{farmId}"
        @Query("select") select: String = "*,blade(*)"
    ): Response<List<TurbineDto>>

    @GET("rest/v1/turbine")
    suspend fun getTurbineById(
        @Header("Authorization") token: String,
        @Query("id") idFilter: String,     // "eq.{turbineId}"
        @Query("select") select: String = "*,blade(*)"
    ): Response<List<TurbineDto>>

    // ─── Campaigns ───────────────────────────────────────────────
    @GET("rest/v1/campaign")
    suspend fun getCampaigns(
        @Header("Authorization") token: String,
        @Query("select") select: String = "*",
        @Query("order") order: String = "created_at.desc"
    ): Response<List<CampaignDto>>

    @GET("rest/v1/campaign")
    suspend fun getCampaignById(
        @Header("Authorization") token: String,
        @Query("id") idFilter: String,
        @Query("select") select: String = "*"
    ): Response<List<CampaignDto>>

    @POST("rest/v1/campaign")
    @Headers("Prefer: return=representation")
    suspend fun createCampaign(
        @Header("Authorization") token: String,
        @Body campaign: CreateCampaignRequest
    ): Response<List<CampaignDto>>

    @PATCH("rest/v1/campaign")
    @Headers("Prefer: return=representation")
    suspend fun updateCampaign(
        @Header("Authorization") token: String,
        @Query("id") idFilter: String,
        @Body update: UpdateCampaignRequest
    ): Response<List<CampaignDto>>

    // ─── Inspections ─────────────────────────────────────────────
    @GET("rest/v1/inspection")
    suspend fun getInspections(
        @Header("Authorization") token: String,
        @Query("campaign_id") campaignFilter: String, // "eq.{campaignId}"
        @Query("select") select: String = "*"
    ): Response<List<InspectionDto>>

    @POST("rest/v1/inspection")
    @Headers("Prefer: return=representation")
    suspend fun createInspection(
        @Header("Authorization") token: String,
        @Body inspection: CreateInspectionRequest
    ): Response<List<InspectionDto>>

    @PATCH("rest/v1/inspection")
    suspend fun updateInspection(
        @Header("Authorization") token: String,
        @Query("id") idFilter: String,
        @Body update: UpdateInspectionRequest
    ): Response<Unit>

    // ─── Inspection Photos ───────────────────────────────────────
    // Upsert on the unique (campaign_id, blade_id, face, flight_plan_order) constraint
    // so re-syncing the same photo updates instead of duplicating.
    @POST("rest/v1/inspection_photo")
    @Headers(
        "Prefer: return=representation",
        "Prefer: resolution=merge-duplicates"
    )
    suspend fun registerPhoto(
        @Header("Authorization") token: String,
        @Body photo: RegisterPhotoRequest
    ): Response<List<InspectionPhotoDto>>

    @POST("rest/v1/inspection_photo")
    @Headers(
        "Prefer: return=representation",
        "Prefer: resolution=merge-duplicates"
    )
    suspend fun registerPhotoBatch(
        @Header("Authorization") token: String,
        @Body photos: List<RegisterPhotoRequest>
    ): Response<List<InspectionPhotoDto>>

    @GET("rest/v1/inspection_photo")
    suspend fun getPhotoCount(
        @Header("Authorization") token: String,
        @Query("campaign_id") campaignFilter: String,
        @Query("select") select: String = "id",
        @Header("Prefer") prefer: String = "count=exact"
    ): Response<List<Any>>

    // ─── Flight Config ───────────────────────────────────────────
    @GET("rest/v1/turbine_model_flight_config")
    suspend fun getFlightConfigs(
        @Header("Authorization") token: String,
        @Query("select") select: String = "*"
    ): Response<List<FlightConfigDto>>

    @GET("rest/v1/turbine_model_flight_config")
    suspend fun getFlightConfigByModel(
        @Header("Authorization") token: String,
        @Query("model_name") modelFilter: String, // "eq.{modelName}"
        @Query("select") select: String = "*"
    ): Response<List<FlightConfigDto>>

    // ─── RPC ─────────────────────────────────────────────────────
    @POST("rest/v1/rpc/get_campaign_upload_progress")
    suspend fun getCampaignUploadProgress(
        @Header("Authorization") token: String,
        @Body request: UploadProgressRequest
    ): Response<List<BladeUploadProgressDto>>
}
