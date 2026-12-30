package com.coreinsight.drone.data.remote

import com.coreinsight.drone.data.remote.dto.*
import retrofit2.Response
import retrofit2.http.*

/**
 * Supabase REST endpoints for the cleaning technician module.
 *
 * Mirrors [SupabaseRepairApi] but for cleaning: the source of truth for a
 * "cleaning campaign" is the campaign table (type = 'cleaning'), created by the
 * web. The app only reads campaigns and writes cleaning_photo rows + the
 * campaign status transition. Zones are a fixed Kotlin catalog (CleaningZones),
 * so there is no cleaning_zone/stage table to seed.
 */
interface SupabaseCleaningApi {

    // ─── Cleaning campaigns (campaign rows, type = 'cleaning') ────
    @GET("rest/v1/campaign")
    suspend fun getCleaningCampaignRows(
        @Query("type") typeFilter: String = "eq.cleaning",
        // Only active campaigns: open or in progress. Finalized (cleaning_done) are hidden.
        @Query("status") statusFilter: String = "in.(cleaning_open,cleaning_in_progress)",
        @Query("select") select: String =
            "id,name,status,turbine_id,wind_farm_id,turbine(name,wind_farm_id),wind_farm(name)",
        @Query("order") order: String = "created_at.desc"
    ): Response<List<CleaningCampaignRowDto>>

    // ─── Single campaign (to resolve turbine / status) ───────────
    @GET("rest/v1/campaign")
    suspend fun getCampaignById(
        @Query("id") idFilter: String,            // "eq.{campaignId}"
        @Query("select") select: String =
            "id,name,status,turbine_id,wind_farm_id,turbine(name,wind_farm_id),wind_farm(name)"
    ): Response<List<CleaningCampaignRowDto>>

    // ─── Campaign status update (in_progress / done) ─────────────
    // RLS on campaign only lets inspector/supervisor/admin UPDATE; technicians go through this
    // SECURITY DEFINER RPC (migration 010), limited to this module's own statuses.
    @POST("rest/v1/rpc/set_field_campaign_status")
    suspend fun setCampaignStatus(
        @Body body: SetCampaignStatusRequest
    ): Response<Unit>

    // ─── Cleaning photos ──────────────────────────────────────────
    @POST("rest/v1/cleaning_photo")
    suspend fun registerCleaningPhoto(
        @Body body: RegisterCleaningPhotoRequest
    ): Response<Unit>

    // All zone codes for a campaign in ONE call, so counts can be computed in memory
    // (one row per photo; grouped by zone_code in getCleaning).
    @GET("rest/v1/cleaning_photo")
    suspend fun getCleaningPhotoZoneCodes(
        @Query("campaign_id") campaignFilter: String,   // "eq.{campaignId}"
        @Query("select") select: String = "zone_code"
    ): Response<List<CleaningPhotoZoneCodeDto>>

    // List the photos of a zone (for review / thumbnail strip).
    @GET("rest/v1/cleaning_photo")
    suspend fun getCleaningPhotos(
        @Query("campaign_id") campaignFilter: String,   // "eq.{campaignId}"
        @Query("zone_code") zoneFilter: String,          // "eq.{zoneCode}"
        @Query("select") select: String = "id,zone_code,storage_path,thumbnail_path,filename,capture_order,captured_at",
        @Query("order") order: String = "capture_order.asc"
    ): Response<List<CleaningPhotoDto>>

    // Delete a cleaning photo row by id.
    @DELETE("rest/v1/cleaning_photo")
    suspend fun deleteCleaningPhoto(
        @Query("id") idFilter: String                    // "eq.{photoId}"
    ): Response<Unit>
}
