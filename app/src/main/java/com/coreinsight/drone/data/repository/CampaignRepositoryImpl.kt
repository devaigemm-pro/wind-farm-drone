package com.coreinsight.drone.data.repository

import com.coreinsight.drone.data.local.TokenStorage
import com.coreinsight.drone.data.remote.SupabaseRestApi
import com.coreinsight.drone.data.remote.dto.*
import com.coreinsight.drone.domain.model.*
import com.coreinsight.drone.domain.repository.CampaignRepository
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CampaignRepositoryImpl @Inject constructor(
    private val api: SupabaseRestApi,
    private val tokenStorage: TokenStorage
) : CampaignRepository {



    override suspend fun getCampaigns(userId: String): Result<List<Campaign>> {
        return try {
            val response = api.getCampaigns()

            if (!response.isSuccessful) {
                return Result.failure(Exception("Failed to fetch campaigns: ${response.code()}"))
            }

            val campaigns = response.body()?.map { it.toDomain() } ?: emptyList()
            Result.success(campaigns)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getCampaignById(id: String): Result<Campaign> {
        return try {
            val response = api.getCampaignById(
                idFilter = "eq.$id"
            )

            if (!response.isSuccessful) {
                return Result.failure(Exception("Failed to fetch campaign: ${response.code()}"))
            }

            val campaign = response.body()?.firstOrNull()?.toDomain()
                ?: return Result.failure(Exception("Campaign not found"))

            Result.success(campaign)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun createCampaign(name: String, windFarmId: String): Result<Campaign> {
        return try {
            val userId = tokenStorage.userId
                ?: return Result.failure(Exception("Not authenticated"))

            val response = api.createCampaign(
                campaign = CreateCampaignRequest(
                    name = name,
                    windFarmId = windFarmId,
                    createdBy = userId
                )
            )

            if (!response.isSuccessful) {
                return Result.failure(Exception("Failed to create campaign: ${response.code()}"))
            }

            val campaign = response.body()?.firstOrNull()?.toDomain()
                ?: return Result.failure(Exception("Empty response"))

            Result.success(campaign)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun updateCampaignStatus(campaignId: String, status: CampaignStatus): Result<Unit> {
        return try {
            val response = api.updateCampaign(
                idFilter = "eq.$campaignId",
                update = UpdateCampaignRequest(status = status.value)
            )

            if (!response.isSuccessful) {
                return Result.failure(Exception("Failed to update campaign status: ${response.code()}"))
            }

            // With return=representation, an empty body means 0 rows changed —
            // typically an RLS permission issue (e.g. inspector without rights).
            val updated = response.body()
            if (updated.isNullOrEmpty()) {
                return Result.failure(
                    Exception("No se pudo cambiar el estado (permisos insuficientes)")
                )
            }

            Result.success(Unit)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun setCampaignUploader(campaignId: String, userId: String): Result<Unit> {
        return try {
            val response = api.updateCampaign(
                idFilter = "eq.$campaignId",
                update = UpdateCampaignRequest(createdBy = userId)
            )
            if (!response.isSuccessful) {
                return Result.failure(Exception("Failed to set uploader: ${response.code()}"))
            }
            if (response.body().isNullOrEmpty()) {
                return Result.failure(Exception("No se pudo actualizar el operador (permisos)"))
            }
            Result.success(Unit)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun isCampaignClosed(campaignId: String): Boolean {
        // A campaign is "closed" for capture once it leaves awaiting_photos.
        val campaign = getCampaignById(campaignId).getOrNull() ?: return false
        return campaign.status != CampaignStatus.AWAITING_PHOTOS
    }

    override suspend fun getInspectionsForCampaign(campaignId: String): Result<List<Inspection>> {
        return try {
            val response = api.getInspections(
                campaignFilter = "eq.$campaignId"
            )

            if (!response.isSuccessful) {
                return Result.failure(Exception("Failed to fetch inspections: ${response.code()}"))
            }

            val inspections = response.body()?.map { it.toDomain() } ?: emptyList()
            Result.success(inspections)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun createInspection(
        campaignId: String,
        turbineId: String,
        inspectorId: String
    ): Result<Inspection> {
        return try {
            val response = api.createInspection(
                inspection = CreateInspectionRequest(
                    campaignId = campaignId,
                    turbineId = turbineId,
                    inspectorId = inspectorId
                )
            )

            if (!response.isSuccessful) {
                return Result.failure(Exception("Failed to create inspection: ${response.code()}"))
            }

            val inspection = response.body()?.firstOrNull()?.toDomain()
                ?: return Result.failure(Exception("Empty response"))

            Result.success(inspection)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun updateInspectionStage(inspectionId: String, stage: InspectionStage): Result<Unit> {
        return try {
            val response = api.updateInspection(
                idFilter = "eq.$inspectionId",
                update = UpdateInspectionRequest(stage = stage.value)
            )

            if (!response.isSuccessful) {
                return Result.failure(Exception("Failed to update inspection stage: ${response.code()}"))
            }

            Result.success(Unit)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun setVerticalBlade(inspectionId: String, bladePosition: String): Result<Unit> {
        return try {
            val response = api.updateInspection(
                idFilter = "eq.$inspectionId",
                update = UpdateInspectionRequest(verticalBlade = bladePosition)
            )

            if (!response.isSuccessful) {
                return Result.failure(Exception("Failed to set vertical blade: ${response.code()}"))
            }

            Result.success(Unit)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ─── Mappers ─────────────────────────────────────────────────

    private fun CampaignDto.toDomain() = Campaign(
        id = id,
        name = name ?: "",
        status = CampaignStatus.fromValue(status ?: "awaiting_photos"),
        createdBy = createdBy ?: "",
        windFarmId = windFarmId ?: "",
        windFarmName = windFarmName,
        createdAt = parseInstant(createdAt),
        updatedAt = parseInstant(updatedAt)
    )

    private fun InspectionDto.toDomain() = Inspection(
        id = id,
        campaignId = campaignId ?: "",
        turbineId = turbineId ?: "",
        turbineName = turbineName,
        inspectorId = inspectorId,
        stage = InspectionStage.fromValue(stage ?: "planned"),
        verticalBlade = verticalBlade,
        createdAt = parseInstant(createdAt)
    )

    // A missing/unparseable server timestamp falls back to EPOCH (a clearly-sentinel value)
    // instead of Instant.now(), so corrupt data never masquerades as a fresh record.
    private fun parseInstant(value: String?): Instant =
        try { Instant.parse(value ?: "") } catch (_: Exception) { Instant.EPOCH }
}
