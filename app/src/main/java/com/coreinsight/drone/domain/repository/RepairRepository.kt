package com.coreinsight.drone.domain.repository

import com.coreinsight.drone.domain.model.*

interface RepairRepository {
    /** Repair campaigns (approved quotes) grouped by turbine. */
    suspend fun getRepairCampaigns(): Result<List<RepairCampaign>>

    /** Defects (work orders) to repair within a campaign (quote). */
    suspend fun getWorkOrdersForCampaign(quoteId: String): Result<List<RepairWorkOrder>>

    /** Get (or create) a repair session for a work order, seeding all stages. */
    suspend fun startOrGetRepair(
        workOrderId: String,
        defectId: String?,
        turbineId: String?,
        technicianId: String
    ): Result<Repair>

    /** Load a repair with its stages and photo counts. */
    suspend fun getRepair(repairId: String): Result<Repair>

    /** Update the current stage the technician is on. */
    suspend fun setCurrentStage(repairId: String, stageCode: String): Result<Unit>

    /** Save a note for a stage. */
    suspend fun saveStageNote(repairStageId: String, note: String): Result<Unit>

    /** Save Z1/Z2 damage-span values for a stage (stage 2 / "analisis_falla"). */
    suspend fun saveStageZ(repairStageId: String, z1: Double?, z2: Double?): Result<Unit>

    /** Enable/disable an optional stage group (e.g. "Laminación interior") by its stage codes. */
    suspend fun setStageGroupEnabled(repairId: String, stageCodes: List<String>, enabled: Boolean): Result<Unit>

    /** Mark a stage's status (pending/in_progress/done). */
    suspend fun updateStageStatus(repairStageId: String, status: RepairStageStatus): Result<Unit>

    /** Register a photo for a stage after uploading the file to storage. */
    suspend fun registerStagePhoto(
        repairId: String,
        repairStageId: String,
        stageCode: String,
        storagePath: String,
        thumbnailPath: String?,
        filename: String,
        captureOrder: Int,
        capturedAt: String?,
        metadata: Map<String, Any?>?
    ): Result<Unit>

    /** Finalize the repair. */
    suspend fun finalizeRepair(repairId: String, workOrderId: String): Result<Unit>

    /** Upload a repair photo file to storage. */
    suspend fun uploadRepairPhoto(filePath: String, storagePath: String): Result<String>

    /** Count photos already registered for a stage. */
    suspend fun getStagePhotoCount(repairStageId: String): Result<Int>

    /** List the stored photos of a stage (for review mode). */
    suspend fun getStagePhotos(repairStageId: String): Result<List<RepairPhoto>>

    /** Delete a stored repair photo by id. */
    suspend fun deleteStagePhoto(photoId: String): Result<Unit>
}
