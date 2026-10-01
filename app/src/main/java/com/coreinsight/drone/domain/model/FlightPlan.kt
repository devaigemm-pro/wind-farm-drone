package com.coreinsight.drone.domain.model

/**
 * Configuration parameters for flight plan generation per turbine model.
 */
data class TurbineModelFlightConfig(
    val id: String,
    val modelName: String,
    val hubHeightM: Double,
    val rotorDiameterM: Double,
    val bladeLengthM: Double,
    val captureDistanceM: Double = 4.0,
    val overlapPercent: Double = 75.0,
    val photosPerFace: Int = 20,
    val preferredCamera: PreferredCamera = PreferredCamera.TELE_70MM,
    val flightSpeedMs: Double = 2.0,
    val gimbalPitchLe: Double = -90.0,
    val gimbalPitchTe: Double = -90.0,
    val gimbalPitchSs: Double = 0.0,
    val gimbalPitchPs: Double = 0.0,
    val notes: String? = null
)

/**
 * A single waypoint in the generated flight plan.
 */
data class Waypoint(
    val latitude: Double,
    val longitude: Double,
    val altitudeM: Double,            // Altitude ASL
    val gimbalPitch: Double,
    val gimbalYaw: Double,
    val flightSpeedMs: Double,
    val flightPlanOrder: Int,
    val bladeId: String,
    val bladePosition: Int,           // 1=A, 2=B, 3=C
    val face: BladeFace,
    val radialPosition: Double,       // 0.0 (root) to 1.0 (tip)
    val actions: List<WaypointAction> = listOf(WaypointAction.TAKE_PHOTO)
)

enum class WaypointAction {
    TAKE_PHOTO,
    HOVER,
    ROTATE_GIMBAL
}

/**
 * Complete flight plan for a turbine inspection.
 */
data class FlightPlan(
    val turbineId: String,
    val turbineName: String,
    val waypoints: List<Waypoint>,
    val estimatedDurationMinutes: Double,
    val estimatedDistanceM: Double,
    val totalPhotos: Int,
    val config: TurbineModelFlightConfig
)

/**
 * Input parameters for flight plan generation.
 */
data class FlightPlanInput(
    val turbine: Turbine,
    val config: TurbineModelFlightConfig,
    val verticalBladePosition: Int,   // Which blade is at 12 o'clock (1, 2, or 3)
    val facesToInspect: List<BladeFace> = BladeFace.inspectionOrder,
    val windDirectionDeg: Double? = null
)

/**
 * Pre-flight checklist items.
 */
data class PreFlightChecklist(
    val turbineStopped: Boolean = false,
    val verticalBladeIdentified: Boolean = false,
    val windBelowLimit: Boolean = false,
    val batteryAbove80: Boolean = false,
    val rtkFixAcquired: Boolean = false,
    val storageAvailable: Boolean = false
) {
    val allPassed: Boolean get() =
        turbineStopped && verticalBladeIdentified && windBelowLimit &&
            batteryAbove80 && rtkFixAcquired && storageAvailable
}
