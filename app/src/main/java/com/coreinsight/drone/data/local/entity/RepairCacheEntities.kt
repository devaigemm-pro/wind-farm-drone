package com.coreinsight.drone.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Read-only caches for offline navigation of the repair module (Option A).
 *
 * These mirror what the technician already loaded WITH signal so the same
 * screens can be browsed offline. They are refreshed on every successful
 * network load and only read from when the network fails.
 *
 * They are NOT the source of truth (Supabase is) — just a local mirror.
 */

@Entity(tableName = "cached_repair_campaign")
data class CachedRepairCampaignEntity(
    @PrimaryKey val quoteId: String,
    val turbineId: String?,
    val turbineName: String?,
    val windFarmId: String?,
    val windFarmName: String?,
    val status: String,
    val defectCount: Int,
    val completedCount: Int,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "cached_work_order")
data class CachedWorkOrderEntity(
    @PrimaryKey val workOrderId: String,
    val quoteId: String,                 // owning campaign, for scoped queries
    val defectId: String?,
    val turbineId: String?,
    val turbineName: String?,
    val windFarmName: String?,
    val bladeSide: String?,
    val bladePosition: Int?,
    val bladeSerial: String?,
    val defectType: String?,
    val defectDescription: String?,
    val defectSeverity: Int?,
    val defectSide: String?,
    val defectRadius: Double?,
    val defectCode: String?,
    val defectIdentifier: String? = null,
    val status: String,
    val repairId: String?,
    val repairStatus: String?,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "cached_repair")
data class CachedRepairEntity(
    @PrimaryKey val repairId: String,
    val workOrderId: String,
    val defectId: String?,
    val turbineId: String?,
    val technicianId: String?,
    val status: String,
    val currentStage: String?,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "cached_repair_stage")
data class CachedRepairStageEntity(
    @PrimaryKey val stageId: String,
    val repairId: String,                // owning repair, for scoped queries
    val stageCode: String,
    val stageLabel: String,
    val sortOrder: Int,
    val note: String?,
    val status: String,
    val photoCount: Int,
    val z1: Double? = null,
    val z2: Double? = null,
    val optional: Boolean = false,
    // Default disabled: an optional stage is only enabled when explicitly toggled on.
    val enabled: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)
