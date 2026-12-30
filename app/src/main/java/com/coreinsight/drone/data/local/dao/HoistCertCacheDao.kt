package com.coreinsight.drone.data.local.dao

import androidx.room.*
import com.coreinsight.drone.data.local.entity.*

/**
 * DAO for the offline navigation cache of the hoist-certification module.
 * Upserts on every successful network load; reads served when offline.
 */
@Dao
interface HoistCertCacheDao {

    // ─── Campaigns ─────────────────────────────────────────────────
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCampaigns(items: List<CachedHoistCampaignEntity>)

    @Query("SELECT * FROM cached_hoist_campaign ORDER BY updatedAt DESC")
    suspend fun getCampaigns(): List<CachedHoistCampaignEntity>

    @Query("DELETE FROM cached_hoist_campaign")
    suspend fun clearCampaigns()

    // ─── Hoist session ─────────────────────────────────────────────
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHoist(item: CachedHoistEntity)

    @Query("SELECT * FROM cached_hoist WHERE campaignId = :campaignId LIMIT 1")
    suspend fun getHoist(campaignId: String): CachedHoistEntity?

    // ─── Items ─────────────────────────────────────────────────────
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertItems(items: List<CachedHoistItemEntity>)

    @Query("SELECT * FROM cached_hoist_item WHERE campaignId = :campaignId ORDER BY sortOrder ASC")
    suspend fun getItemsForHoist(campaignId: String): List<CachedHoistItemEntity>

    @Query("DELETE FROM cached_hoist_item WHERE campaignId = :campaignId")
    suspend fun clearItemsForHoist(campaignId: String)
}
