package com.coreinsight.drone.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Read-only caches for offline navigation of the cleaning module.
 *
 * These mirror what the technician already loaded WITH signal so the same
 * screens can be browsed offline. They are refreshed on every successful
 * network load and only read from when the network fails.
 *
 * They are NOT the source of truth (Supabase is) — just a local mirror.
 */

@Entity(tableName = "cached_cleaning_campaign")
data class CachedCleaningCampaignEntity(
    @PrimaryKey val campaignId: String,
    val name: String?,
    val turbineId: String?,
    val turbineName: String?,
    val windFarmId: String?,
    val windFarmName: String?,
    val status: String,
    val photoCount: Int,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "cached_cleaning")
data class CachedCleaningEntity(
    @PrimaryKey val campaignId: String,
    val turbineId: String?,
    val turbineName: String?,
    val status: String,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "cached_cleaning_zone")
data class CachedCleaningZoneEntity(
    @PrimaryKey val zoneKey: String,     // "{campaignId}#{zoneCode}" (zone_code alone isn't unique across campaigns)
    val campaignId: String,              // owning cleaning session, for scoped queries
    val zoneCode: String,
    val zoneLabel: String,
    val parentCode: String?,
    val capturable: Boolean,
    val sortOrder: Int,
    val status: String,
    val photoCount: Int,
    val updatedAt: Long = System.currentTimeMillis()
)
