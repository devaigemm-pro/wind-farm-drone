package com.coreinsight.drone.domain.repository

import com.coreinsight.drone.domain.model.*

interface CampaignRepository {
    suspend fun getCampaigns(userId: String): Result<List<Campaign>>
    suspend fun getCampaignById(id: String): Result<Campaign>
    suspend fun createCampaign(name: String, windFarmId: String): Result<Campaign>
    suspend fun updateCampaignStatus(campaignId: String, status: CampaignStatus): Result<Unit>
    /** Set the "uploaded by" operator (campaign.created_by) to the current drone operator. */
    suspend fun setCampaignUploader(campaignId: String, userId: String): Result<Unit>
    /** True if the campaign is finalized (status != awaiting_photos) — captures are blocked. */
    suspend fun isCampaignClosed(campaignId: String): Boolean
    suspend fun getInspectionsForCampaign(campaignId: String): Result<List<Inspection>>
    suspend fun createInspection(campaignId: String, turbineId: String, inspectorId: String): Result<Inspection>
    suspend fun updateInspectionStage(inspectionId: String, stage: InspectionStage): Result<Unit>
    suspend fun setVerticalBlade(inspectionId: String, bladePosition: String): Result<Unit>
}
