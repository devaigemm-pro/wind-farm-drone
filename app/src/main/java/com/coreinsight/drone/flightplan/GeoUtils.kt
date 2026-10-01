package com.coreinsight.drone.flightplan

import kotlin.math.*

/**
 * Geodetic utility functions for waypoint calculations.
 * Uses WGS84 ellipsoid approximations suitable for short distances (<10km).
 */
object GeoUtils {

    private const val EARTH_RADIUS_M = 6_371_000.0

    /**
     * Calculate a destination point given start, bearing, and distance.
     * Uses the Vincenty direct formula simplified for short distances.
     *
     * @param lat Starting latitude in degrees
     * @param lng Starting longitude in degrees
     * @param bearingDeg Bearing in degrees (0=North, 90=East)
     * @param distanceM Distance in meters
     * @return Pair of (latitude, longitude) in degrees
     */
    fun destinationPoint(lat: Double, lng: Double, bearingDeg: Double, distanceM: Double): Pair<Double, Double> {
        val latRad = Math.toRadians(lat)
        val lngRad = Math.toRadians(lng)
        val bearingRad = Math.toRadians(bearingDeg)
        val angularDistance = distanceM / EARTH_RADIUS_M

        val destLat = asin(
            sin(latRad) * cos(angularDistance) +
                cos(latRad) * sin(angularDistance) * cos(bearingRad)
        )

        val destLng = lngRad + atan2(
            sin(bearingRad) * sin(angularDistance) * cos(latRad),
            cos(angularDistance) - sin(latRad) * sin(destLat)
        )

        return Pair(Math.toDegrees(destLat), Math.toDegrees(destLng))
    }

    /**
     * Calculate distance between two GPS points using Haversine formula.
     */
    fun distanceBetween(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return EARTH_RADIUS_M * c
    }

    /**
     * Calculate bearing from point 1 to point 2.
     * @return Bearing in degrees (0-360)
     */
    fun bearingBetween(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val lat1Rad = Math.toRadians(lat1)
        val lat2Rad = Math.toRadians(lat2)
        val dLng = Math.toRadians(lng2 - lng1)

        val y = sin(dLng) * cos(lat2Rad)
        val x = cos(lat1Rad) * sin(lat2Rad) - sin(lat1Rad) * cos(lat2Rad) * cos(dLng)

        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    /**
     * Normalize an angle to 0-360 range.
     */
    fun normalizeAngle(degrees: Double): Double = ((degrees % 360) + 360) % 360

    /**
     * Convert a 3D offset (x, y relative to turbine center) to GPS coordinates.
     * X = East-West (positive = East), Y = North-South (positive = North)
     *
     * @param centerLat Turbine center latitude
     * @param centerLng Turbine center longitude
     * @param offsetEastM Offset in meters towards East
     * @param offsetNorthM Offset in meters towards North
     * @return Pair of (lat, lng)
     */
    fun offsetToGps(
        centerLat: Double,
        centerLng: Double,
        offsetEastM: Double,
        offsetNorthM: Double
    ): Pair<Double, Double> {
        // Meters per degree at this latitude
        val metersPerDegreeLat = 111_132.92 - 559.82 * cos(2 * Math.toRadians(centerLat)) +
            1.175 * cos(4 * Math.toRadians(centerLat))
        val metersPerDegreeLng = 111_412.84 * cos(Math.toRadians(centerLat)) -
            93.5 * cos(3 * Math.toRadians(centerLat))

        val newLat = centerLat + (offsetNorthM / metersPerDegreeLat)
        val newLng = centerLng + (offsetEastM / metersPerDegreeLng)

        return Pair(newLat, newLng)
    }

    /**
     * Estimate total flight distance from a list of waypoints.
     */
    fun totalFlightDistance(waypoints: List<Pair<Double, Double>>): Double {
        if (waypoints.size < 2) return 0.0
        return waypoints.zipWithNext().sumOf { (a, b) ->
            distanceBetween(a.first, a.second, b.first, b.second)
        }
    }
}
