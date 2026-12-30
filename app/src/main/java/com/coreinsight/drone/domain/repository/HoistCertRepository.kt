package com.coreinsight.drone.domain.repository

import com.coreinsight.drone.domain.model.*

interface HoistCertRepository {
    /** Hoist-cert campaigns (campaign.type = 'hoist_certification', active status only). */
    suspend fun getHoistCampaigns(): Result<List<HoistCertCampaign>>

    /** Load a hoist-cert session (campaign + items + state + photo counts) by campaign id. */
    suspend fun getHoistCert(campaignId: String): Result<HoistCert>

    /**
     * Upsert the state of a typed item (UNIQUE(campaign_id, item_code) → merge-duplicates).
     * For CHECK pass [passed]; for MEASUREMENT pass [measurementValue] + [measurementUnit].
     */
    suspend fun upsertItem(
        campaignId: String,
        itemCode: String,
        itemType: String,
        passed: Boolean?,
        measurementValue: String?,
        measurementUnit: String?
    ): Result<String?>

    /** Register a photo for an item after uploading the file to storage. */
    suspend fun registerItemPhoto(
        campaignId: String,
        itemCode: String,
        hoistItemId: String?,
        storagePath: String,
        thumbnailPath: String?,
        filename: String,
        captureOrder: Int,
        capturedAt: String?,
        metadata: Map<String, Any?>?
    ): Result<Unit>

    /** Mark the campaign as in progress (first capture). Best-effort / idempotent. */
    suspend fun markInProgress(campaignId: String): Result<Unit>

    /** Finalize the certification: set campaign.status = 'hoist_done'. */
    suspend fun finalizeHoistCert(campaignId: String): Result<Unit>

    /** Upload a hoist-cert photo file to storage. */
    suspend fun uploadHoistPhoto(filePath: String, storagePath: String): Result<String>

    /** List the stored photos of an item (for review / thumbnail strip). */
    suspend fun getItemPhotos(campaignId: String, itemCode: String): Result<List<HoistCertPhoto>>

    /** Delete a stored hoist-cert photo by id. */
    suspend fun deleteItemPhoto(photoId: String): Result<Unit>

    /** Resolve the hoist_cert_item id for a campaign+itemCode (needed to link photos). */
    suspend fun getItemId(campaignId: String, itemCode: String): Result<String?>
}
