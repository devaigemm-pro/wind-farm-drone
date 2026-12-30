package com.coreinsight.drone.data.local.dao

import androidx.room.*
import com.coreinsight.drone.data.local.entity.*

/**
 * DAO for the offline navigation cache of the cleaning module.
 * Upserts on every successful network load; reads served when offline.
 */
@Dao
interface CleaningCacheDao {

    // ─── Campaigns ─────────────────────────────────────────────────
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCampaigns(items: List<CachedCleaningCampaignEntity>)

    @Query("SELECT * FROM cached_cleaning_campaign ORDER BY updatedAt DESC")
    suspend fun getCampaigns(): List<CachedCleaningCampaignEntity>

    @Query("DELETE FROM cached_cleaning_campaign")
    suspend fun clearCampaigns()

    // ─── Cleaning session ──────────────────────────────────────────
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCleaning(item: CachedCleaningEntity)

    @Query("SELECT * FROM cached_cleaning WHERE campaignId = :campaignId LIMIT 1")
    suspend fun getCleaning(campaignId: String): CachedCleaningEntity?

    // ─── Zones ─────────────────────────────────────────────────────
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertZones(items: List<CachedCleaningZoneEntity>)

    @Query("SELECT * FROM cached_cleaning_zone WHERE campaignId = :campaignId ORDER BY sortOrder ASC")
    suspend fun getZonesForCleaning(campaignId: String): List<CachedCleaningZoneEntity>

    @Query("DELETE FROM cached_cleaning_zone WHERE campaignId = :campaignId")
    suspend fun clearZonesForCleaning(campaignId: String)
}
