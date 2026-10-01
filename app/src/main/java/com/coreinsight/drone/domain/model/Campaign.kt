package com.coreinsight.drone.domain.model

import java.time.Instant

data class Campaign(
    val id: String,
    val name: String,
    val status: CampaignStatus,
    val createdBy: String,
    val windFarmId: String,
    val windFarmName: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
    val inspections: List<Inspection> = emptyList()
)

data class Inspection(
    val id: String,
    val campaignId: String,
    val turbineId: String,
    val turbineName: String?,
    val inspectorId: String?,
    val stage: InspectionStage,
    val verticalBlade: String?,
    val createdAt: Instant
)

data class WindFarm(
    val id: String,
    val name: String,
    val latitude: Double?,
    val longitude: Double?,
    val country: String?,
    val turbines: List<Turbine> = emptyList()
)

data class Turbine(
    val id: String,
    val windFarmId: String,
    val name: String,
    val model: String?,
    val powerKw: Int?,
    val latitude: Double,
    val longitude: Double,
    val hubHeight: Double?,
    val anticlockwise: Boolean,
    val blades: List<Blade> = emptyList()
)

data class Blade(
    val id: String,
    val turbineId: String,
    val position: Int,          // 1=A, 2=B, 3=C
    val serialNumber: String?,
    val lengthMeters: Double?
)
