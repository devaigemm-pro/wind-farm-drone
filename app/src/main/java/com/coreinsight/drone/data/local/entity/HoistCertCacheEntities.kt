package com.coreinsight.drone.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Read-only caches for offline navigation of the hoist-certification module.
 *
 * Mirror [CleaningCacheEntities]; refreshed on every successful network load and only
 * read from when the network fails. NOT the source of truth (Supabase is) — just a
 * local mirror. The extra fields vs cleaning (itemType / passed / measurement) carry the
 * per-item typed state.
 */

@Entity(tableName = "cached_hoist_campaign")
data class CachedHoistCampaignEntity(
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

@Entity(tableName = "cached_hoist")
data class CachedHoistEntity(
    @PrimaryKey val campaignId: String,
    val turbineId: String?,
    val turbineName: String?,
    val status: String,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "cached_hoist_item")
data class CachedHoistItemEntity(
    @PrimaryKey val itemKey: String,     // "{campaignId}#{itemCode}" (item_code alone isn't unique across campaigns)
    val campaignId: String,              // owning hoist session, for scoped queries
    val itemCode: String,
    val itemLabel: String,
    val parentCode: String?,
    val itemType: String,                // "photo" | "check" | "measurement"
    val capturable: Boolean,
    val level: Int,
    val sortOrder: Int,
    val passed: Boolean?,
    val measurementValue: String?,
    val measurementUnit: String?,
    val photoCount: Int,
    val updatedAt: Long = System.currentTimeMillis()
)
