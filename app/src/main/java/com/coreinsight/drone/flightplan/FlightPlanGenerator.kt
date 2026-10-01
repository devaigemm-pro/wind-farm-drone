package com.coreinsight.drone.flightplan

import com.coreinsight.drone.domain.model.*
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.*

/**
 * Generates automated flight plans for wind turbine blade inspections.
 *
 * The algorithm:
 * 1. For each blade (A, B, C at 120° intervals), determine its orientation angle
 * 2. For each face (LE, TE, SS, PS), calculate the camera offset direction
 * 3. Generate waypoints along the blade from root to tip at regular intervals
 * 4. Position the drone at [capture_distance] meters from the blade surface
 * 5. Orient the gimbal perpendicular to the blade face being inspected
 *
 * Coordinate system:
 * - Blade at 0° (12 o'clock) points straight up
 * - Angles increase clockwise when viewed from the front of the turbine
 * - The "front" of the turbine faces the prevailing wind direction
 */
@Singleton
class FlightPlanGenerator @Inject constructor() {

    /**
     * Generate a complete flight plan for inspecting all blades of a turbine.
     */
    /**
     * @param orderOffset Starting value for flightPlanOrder. Pass the number of photos
     *   already captured for the campaign so subsequent inspections continue numbering
     *   (avoids overwriting previously uploaded photos).
     */
    fun generateFlightPlan(input: FlightPlanInput, orderOffset: Int = 0): FlightPlan {
        val turbine = input.turbine
        val config = input.config
        val blades = turbine.blades.sortedBy { it.position }

        require(blades.isNotEmpty()) { "Turbine must have at least one blade" }

        val waypoints = mutableListOf<Waypoint>()
        var globalOrder = orderOffset + 1

        // Determine blade angles based on which blade is vertical (12 o'clock)
        val bladeAngles = calculateBladeAngles(
            bladeCount = blades.size,
            verticalBladePosition = input.verticalBladePosition,
            anticlockwise = turbine.anticlockwise
        )

        // For each blade, inspect all faces
        for (blade in blades) {
            val bladeAngleDeg = bladeAngles[blade.position] ?: continue
            val bladeLength = blade.lengthMeters ?: config.bladeLengthM

            for (face in input.facesToInspect) {
                val photosForFace = calculatePhotosPerFace(
                    bladeLengthM = bladeLength,
                    captureDistanceM = config.captureDistanceM,
                    overlapPercent = config.overlapPercent,
                    preferredCamera = config.preferredCamera
                )

                val faceWaypoints = generateFaceWaypoints(
                    turbineLat = turbine.latitude,
                    turbineLng = turbine.longitude,
                    hubHeightM = config.hubHeightM,
                    bladeLengthM = bladeLength,
                    bladeAngleDeg = bladeAngleDeg,
                    face = face,
                    captureDistanceM = config.captureDistanceM,
                    photosPerFace = photosForFace,
                    flightSpeedMs = config.flightSpeedMs,
                    config = config,
                    blade = blade,
                    startOrder = globalOrder
                )

                waypoints.addAll(faceWaypoints)
                globalOrder += faceWaypoints.size
            }
        }

        // Calculate flight metrics
        val totalDistance = calculateTotalDistance(waypoints)
        val estimatedDuration = estimateFlightDuration(
            waypoints = waypoints,
            flightSpeedMs = config.flightSpeedMs
        )

        return FlightPlan(
            turbineId = turbine.id,
            turbineName = turbine.name,
            waypoints = waypoints,
            estimatedDurationMinutes = estimatedDuration,
            estimatedDistanceM = totalDistance,
            totalPhotos = waypoints.size,
            config = config
        )
    }

    /**
     * Calculate the angular position of each blade.
     * Blade positions are numbered 1, 2, 3 (A, B, C).
     * The vertical blade is at 0° (12 o'clock position).
     *
     * @return Map of blade position to angle in degrees (0° = up, clockwise positive)
     */
    fun calculateBladeAngles(
        bladeCount: Int,
        verticalBladePosition: Int,
        anticlockwise: Boolean
    ): Map<Int, Double> {
        val separation = 360.0 / bladeCount  // 120° for 3 blades
        val angles = mutableMapOf<Int, Double>()

        for (i in 1..bladeCount) {
            // Calculate offset from the vertical blade
            val offsetPositions = if (anticlockwise) {
                (i - verticalBladePosition)
            } else {
                (i - verticalBladePosition)
            }

            val angle = GeoUtils.normalizeAngle(offsetPositions * separation)
            angles[i] = angle
        }

        return angles
    }

    /**
     * Calculate how many photos are needed per face based on blade length,
     * camera FOV at the given distance, and desired overlap.
     *
     * Formula: ceil(blade_length / (FOV_width_at_distance * (1 - overlap)))
     */
    fun calculatePhotosPerFace(
        bladeLengthM: Double,
        captureDistanceM: Double,
        overlapPercent: Double,
        preferredCamera: PreferredCamera
    ): Int {
        val fovWidth = calculateFovWidth(captureDistanceM, preferredCamera)
        val effectiveCoverage = fovWidth * (1.0 - overlapPercent / 100.0)

        if (effectiveCoverage <= 0) return 20 // fallback

        val photos = ceil(bladeLengthM / effectiveCoverage).toInt()
        return photos.coerceIn(5, 50) // reasonable bounds
    }

    /**
     * Calculate the horizontal FOV width at a given distance for a camera.
     * Based on sensor dimensions and focal length.
     */
    private fun calculateFovWidth(distanceM: Double, camera: PreferredCamera): Double {
        // Sensor widths (mm) for Matrice 4E cameras
        val sensorWidthMm = when (camera) {
            PreferredCamera.WIDE_24MM -> 17.3    // 4/3" sensor
            PreferredCamera.TELE_70MM -> 12.7    // 1/1.3" sensor
            PreferredCamera.TELE_168MM -> 9.6    // 1/1.5" sensor
        }

        val focalLengthMm = camera.focalMm.toDouble()

        // FOV angle = 2 * atan(sensor_width / (2 * focal_length))
        val fovAngleRad = 2.0 * atan(sensorWidthMm / (2.0 * focalLengthMm))

        // Width at distance = 2 * distance * tan(FOV/2)
        return 2.0 * distanceM * tan(fovAngleRad / 2.0)
    }

    /**
     * Generate waypoints for inspecting one face of one blade.
     * The drone travels from root to tip (or tip to root) capturing photos
     * at regular intervals along the blade's length.
     */
    private fun generateFaceWaypoints(
        turbineLat: Double,
        turbineLng: Double,
        hubHeightM: Double,
        bladeLengthM: Double,
        bladeAngleDeg: Double,
        face: BladeFace,
        captureDistanceM: Double,
        photosPerFace: Int,
        flightSpeedMs: Double,
        config: TurbineModelFlightConfig,
        blade: Blade,
        startOrder: Int
    ): List<Waypoint> {
        val waypoints = mutableListOf<Waypoint>()

        for (i in 0 until photosPerFace) {
            val radialFraction = if (photosPerFace > 1) {
                i.toDouble() / (photosPerFace - 1)
            } else {
                0.5
            }

            // Position along the blade (from hub center outward)
            // Blade angle: 0° = straight up, clockwise
            val distanceFromHub = radialFraction * bladeLengthM

            // Calculate the point on the blade in local coordinates
            // Y-axis = up, X-axis = horizontal (perpendicular to wind)
            val bladeAngleRad = Math.toRadians(bladeAngleDeg)
            val bladePointVertical = cos(bladeAngleRad) * distanceFromHub    // vertical offset from hub
            val bladePointHorizontal = sin(bladeAngleRad) * distanceFromHub  // horizontal offset from hub

            // Camera offset direction depends on the face being inspected
            val (cameraOffsetHoriz, cameraOffsetDepth) = getCameraOffset(
                face = face,
                bladeAngleDeg = bladeAngleDeg,
                captureDistanceM = captureDistanceM
            )

            // Drone position in local frame (relative to turbine base GPS position)
            // Horizontal offset: along the rotor plane + camera offset
            val droneHorizontalOffset = bladePointHorizontal + cameraOffsetHoriz
            // Depth offset: perpendicular to rotor plane (towards/away from wind)
            val droneDepthOffset = cameraOffsetDepth
            // Altitude: hub height + vertical component of blade point
            val droneAltitude = hubHeightM + bladePointVertical

            // Convert local offsets to GPS coordinates
            // Assuming turbine faces North by default (wind from South)
            // In a real implementation, wind direction would rotate the reference frame
            val (lat, lng) = GeoUtils.offsetToGps(
                centerLat = turbineLat,
                centerLng = turbineLng,
                offsetEastM = droneHorizontalOffset,
                offsetNorthM = droneDepthOffset
            )

            // Calculate gimbal orientation
            val gimbalPitch = getGimbalPitch(face, config)
            val gimbalYaw = calculateGimbalYaw(
                droneLat = lat,
                droneLng = lng,
                targetLat = turbineLat,
                targetLng = turbineLng,
                face = face,
                bladeAngleDeg = bladeAngleDeg
            )

            waypoints.add(
                Waypoint(
                    latitude = lat,
                    longitude = lng,
                    altitudeM = droneAltitude,
                    gimbalPitch = gimbalPitch,
                    gimbalYaw = gimbalYaw,
                    flightSpeedMs = flightSpeedMs,
                    flightPlanOrder = startOrder + i,
                    bladeId = blade.id,
                    bladePosition = blade.position,
                    face = face,
                    radialPosition = radialFraction,
                    actions = listOf(WaypointAction.TAKE_PHOTO)
                )
            )
        }

        return waypoints
    }

    /**
     * Get the camera offset vector for a given blade face.
     * Returns (horizontal_offset, depth_offset) in meters.
     *
     * - LE (Leading Edge): Camera faces the front of the blade → offset towards wind
     * - TE (Trailing Edge): Camera faces the back → offset away from wind
     * - SS (Suction Side): Camera faces one lateral side
     * - PS (Pressure Side): Camera faces the other lateral side
     */
    private fun getCameraOffset(
        face: BladeFace,
        bladeAngleDeg: Double,
        captureDistanceM: Double
    ): Pair<Double, Double> {
        return when (face) {
            // Leading Edge: drone is in front of the rotor (upwind side)
            BladeFace.LEADING_EDGE -> Pair(0.0, captureDistanceM)

            // Trailing Edge: drone is behind the rotor (downwind side)
            BladeFace.TRAILING_EDGE -> Pair(0.0, -captureDistanceM)

            // Suction Side: drone is offset horizontally to one side
            BladeFace.SUCTION_SIDE -> {
                val bladeAngleRad = Math.toRadians(bladeAngleDeg)
                // Perpendicular to the blade direction, in the rotor plane
                val offsetH = cos(bladeAngleRad) * captureDistanceM
                val offsetV = -sin(bladeAngleRad) * captureDistanceM
                Pair(offsetH, offsetV * 0.3) // slight depth offset for better angle
            }

            // Pressure Side: opposite of suction side
            BladeFace.PRESSURE_SIDE -> {
                val bladeAngleRad = Math.toRadians(bladeAngleDeg)
                val offsetH = -cos(bladeAngleRad) * captureDistanceM
                val offsetV = sin(bladeAngleRad) * captureDistanceM
                Pair(offsetH, offsetV * 0.3)
            }
        }
    }

    /**
     * Get gimbal pitch for a given face from the flight config.
     */
    private fun getGimbalPitch(face: BladeFace, config: TurbineModelFlightConfig): Double {
        return when (face) {
            BladeFace.LEADING_EDGE -> config.gimbalPitchLe
            BladeFace.TRAILING_EDGE -> config.gimbalPitchTe
            BladeFace.SUCTION_SIDE -> config.gimbalPitchSs
            BladeFace.PRESSURE_SIDE -> config.gimbalPitchPs
        }
    }

    /**
     * Calculate the gimbal yaw angle to point the camera at the blade surface.
     */
    private fun calculateGimbalYaw(
        droneLat: Double,
        droneLng: Double,
        targetLat: Double,
        targetLng: Double,
        face: BladeFace,
        bladeAngleDeg: Double
    ): Double {
        // Base yaw: bearing from drone to turbine center
        val bearing = GeoUtils.bearingBetween(droneLat, droneLng, targetLat, targetLng)

        // Adjust based on face
        return when (face) {
            BladeFace.LEADING_EDGE -> bearing
            BladeFace.TRAILING_EDGE -> GeoUtils.normalizeAngle(bearing + 180.0)
            BladeFace.SUCTION_SIDE -> GeoUtils.normalizeAngle(bearing + 90.0)
            BladeFace.PRESSURE_SIDE -> GeoUtils.normalizeAngle(bearing - 90.0)
        }
    }

    /**
     * Calculate total distance between all waypoints in order.
     */
    private fun calculateTotalDistance(waypoints: List<Waypoint>): Double {
        if (waypoints.size < 2) return 0.0
        return waypoints.zipWithNext().sumOf { (a, b) ->
            val horizontalDist = GeoUtils.distanceBetween(a.latitude, a.longitude, b.latitude, b.longitude)
            val verticalDist = abs(b.altitudeM - a.altitudeM)
            sqrt(horizontalDist.pow(2) + verticalDist.pow(2))
        }
    }

    /**
     * Estimate total flight duration in minutes.
     * Includes transit between waypoints + hover time for photos.
     */
    private fun estimateFlightDuration(waypoints: List<Waypoint>, flightSpeedMs: Double): Double {
        val totalDistance = calculateTotalDistance(waypoints)
        val transitTimeSeconds = totalDistance / flightSpeedMs
        val photoTimeSeconds = waypoints.size * PHOTO_CAPTURE_TIME_S
        val totalSeconds = transitTimeSeconds + photoTimeSeconds

        return totalSeconds / 60.0
    }

    companion object {
        /** Time to capture a photo and stabilize (seconds) */
        private const val PHOTO_CAPTURE_TIME_S = 3.0
    }
}
