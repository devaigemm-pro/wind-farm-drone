package com.coreinsight.drone.data.remote

import com.coreinsight.drone.data.remote.dto.*
import retrofit2.Response
import retrofit2.http.*

/**
 * Supabase REST endpoints for the hoist-certification technician module.
 *
 * Mirrors [SupabaseCleaningApi] but for hoist certification: the source of truth
 * is the campaign table (type = 'hoist_certification'), created by the web. The app
 * reads campaigns, writes hoist_cert_item (typed state) + hoist_cert_photo rows, and
 * updates the campaign status transition. The item catalog is a fixed Kotlin list
 * (HoistCertItems), so there is no item/stage table to seed.
 */
interface SupabaseHoistCertApi {

    // ─── Hoist-cert campaigns (campaign rows, type = 'hoist_certification') ────
    @GET("rest/v1/campaign")
    suspend fun getHoistCampaignRows(
        @Query("type") typeFilter: String = "eq.hoist_certification",
        // Only active campaigns: open or in progress. Finalized (hoist_done) are hidden.
        @Query("status") statusFilter: String = "in.(hoist_open,hoist_in_progress)",
        @Query("select") select: String =
            "id,name,status,turbine_id,wind_farm_id,turbine(name,wind_farm_id),wind_farm(name)",
        @Query("order") order: String = "created_at.desc"
    ): Response<List<HoistCampaignRowDto>>

    // ─── Single campaign (to resolve turbine / status) ───────────
    @GET("rest/v1/campaign")
    suspend fun getCampaignById(
        @Query("id") idFilter: String,            // "eq.{campaignId}"
        @Query("select") select: String =
            "id,name,status,turbine_id,wind_farm_id,turbine(name,wind_farm_id),wind_farm(name)"
    ): Response<List<HoistCampaignRowDto>>

    // ─── Campaign status update (in_progress / done) ─────────────
    // RLS on campaign only lets inspector/supervisor/admin UPDATE; technicians go through this
    // SECURITY DEFINER RPC (migration 010), limited to this module's own statuses.
    @POST("rest/v1/rpc/set_field_campaign_status")
    suspend fun setCampaignStatus(
        @Body body: SetCampaignStatusRequest
    ): Response<Unit>

    // ─── Hoist-cert items (typed state) ──────────────────────────

    /**
     * Upsert a typed item's state. Uses the UNIQUE(campaign_id, item_code) constraint:
     * on_conflict + Prefer: resolution=merge-duplicates. Returns the (merged) row so
     * the hoist_item_id can be read back and linked to photos.
     */
    @POST("rest/v1/hoist_cert_item")
    @Headers(
        "Prefer: return=representation",
        "Prefer: resolution=merge-duplicates"
    )
    suspend fun upsertHoistItem(
        @Query("on_conflict") onConflict: String = "campaign_id,item_code",
        @Body body: UpsertHoistItemRequest
    ): Response<List<HoistItemIdDto>>

    /** All items of a campaign (state: passed / measurement_value per item_code). */
    @GET("rest/v1/hoist_cert_item")
    suspend fun getHoistItems(
        @Query("campaign_id") campaignFilter: String,   // "eq.{campaignId}"
        @Query("select") select: String =
            "id,item_code,item_type,passed,measurement_value,measurement_unit"
    ): Response<List<HoistItemDto>>

    /** Resolve the id of a single item (campaign + item_code). */
    @GET("rest/v1/hoist_cert_item")
    suspend fun getHoistItemId(
        @Query("campaign_id") campaignFilter: String,   // "eq.{campaignId}"
        @Query("item_code") itemFilter: String,         // "eq.{itemCode}"
        @Query("select") select: String = "id"
    ): Response<List<HoistItemIdDto>>

    // ─── Hoist-cert photos ───────────────────────────────────────
    @POST("rest/v1/hoist_cert_photo")
    suspend fun registerHoistPhoto(
        @Body body: RegisterHoistPhotoRequest
    ): Response<Unit>

    // All item codes for a campaign in ONE call, so counts can be computed in memory.
    @GET("rest/v1/hoist_cert_photo")
    suspend fun getHoistPhotoItemCodes(
        @Query("campaign_id") campaignFilter: String,   // "eq.{campaignId}"
        @Query("select") select: String = "item_code"
    ): Response<List<HoistPhotoItemCodeDto>>

    // List the photos of an item (for review / thumbnail strip).
    @GET("rest/v1/hoist_cert_photo")
    suspend fun getHoistPhotos(
        @Query("campaign_id") campaignFilter: String,   // "eq.{campaignId}"
        @Query("item_code") itemFilter: String,          // "eq.{itemCode}"
        @Query("select") select: String =
            "id,item_code,storage_path,thumbnail_path,filename,capture_order,captured_at",
        @Query("order") order: String = "capture_order.asc"
    ): Response<List<HoistPhotoDto>>

    // Delete a hoist-cert photo row by id.
    @DELETE("rest/v1/hoist_cert_photo")
    suspend fun deleteHoistPhoto(
        @Query("id") idFilter: String                    // "eq.{photoId}"
    ): Response<Unit>
}
