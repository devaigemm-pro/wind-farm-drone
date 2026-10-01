package com.coreinsight.drone.data.local.dao

import androidx.room.*
import com.coreinsight.drone.data.local.entity.*

/**
 * DAO for the offline navigation cache of the repair module (Option A).
 * Upserts on every successful network load; reads served when offline.
 */
@Dao
interface RepairCacheDao {

    // ─── Campaigns ─────────────────────────────────────────────────
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCampaigns(items: List<CachedRepairCampaignEntity>)

    @Query("SELECT * FROM cached_repair_campaign ORDER BY updatedAt DESC")
    suspend fun getCampaigns(): List<CachedRepairCampaignEntity>

    @Query("DELETE FROM cached_repair_campaign")
    suspend fun clearCampaigns()

    // ─── Work orders (defects) ─────────────────────────────────────
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWorkOrders(items: List<CachedWorkOrderEntity>)

    @Query("SELECT * FROM cached_work_order WHERE quoteId = :quoteId")
    suspend fun getWorkOrdersForQuote(quoteId: String): List<CachedWorkOrderEntity>

    @Query("DELETE FROM cached_work_order WHERE quoteId = :quoteId")
    suspend fun clearWorkOrdersForQuote(quoteId: String)

    @Query("SELECT * FROM cached_work_order WHERE workOrderId = :workOrderId LIMIT 1")
    suspend fun getWorkOrder(workOrderId: String): CachedWorkOrderEntity?

    // ─── Repairs ───────────────────────────────────────────────────
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRepair(item: CachedRepairEntity)

    @Query("SELECT * FROM cached_repair WHERE repairId = :repairId LIMIT 1")
    suspend fun getRepair(repairId: String): CachedRepairEntity?

    @Query("SELECT * FROM cached_repair WHERE workOrderId = :workOrderId LIMIT 1")
    suspend fun getRepairByWorkOrder(workOrderId: String): CachedRepairEntity?

    // ─── Repair stages ─────────────────────────────────────────────
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStages(items: List<CachedRepairStageEntity>)

    @Query("SELECT * FROM cached_repair_stage WHERE repairId = :repairId ORDER BY sortOrder ASC")
    suspend fun getStagesForRepair(repairId: String): List<CachedRepairStageEntity>

    @Query("DELETE FROM cached_repair_stage WHERE repairId = :repairId")
    suspend fun clearStagesForRepair(repairId: String)
}
