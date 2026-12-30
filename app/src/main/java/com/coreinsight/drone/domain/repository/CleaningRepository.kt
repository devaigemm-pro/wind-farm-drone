package com.coreinsight.drone.domain.repository

import com.coreinsight.drone.domain.model.*

interface CleaningRepository {
    /** Cleaning campaigns (campaign.type = 'cleaning', active status only). */
    suspend fun getCleaningCampaigns(): Result<List<CleaningCampaign>>

    /** Load a cleaning session (campaign + zones + photo counts) by campaign id. */
    suspend fun getCleaning(campaignId: String): Result<Cleaning>

    /** Register a photo for a zone after uploading the file to storage. */
    suspend fun registerZonePhoto(
        campaignId: String,
        zoneCode: String,
        storagePath: String,
        thumbnailPath: String?,
        filename: String,
        captureOrder: Int,
        capturedAt: String?,
        metadata: Map<String, Any?>?
    ): Result<Unit>

    /** Mark the campaign as in progress (first capture). Best-effort / idempotent. */
    suspend fun markInProgress(campaignId: String): Result<Unit>

    /** Finalize the cleaning: set campaign.status = 'cleaning_done'. */
    suspend fun finalizeCleaning(campaignId: String): Result<Unit>

    /** Upload a cleaning photo file to storage. */
    suspend fun uploadCleaningPhoto(filePath: String, storagePath: String): Result<String>

    /** List the stored photos of a zone (for review / thumbnail strip). */
    suspend fun getZonePhotos(campaignId: String, zoneCode: String): Result<List<CleaningPhoto>>

    /** Delete a stored cleaning photo by id. */
    suspend fun deleteZonePhoto(photoId: String): Result<Unit>
}
