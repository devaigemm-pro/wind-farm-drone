package com.coreinsight.drone.dji

import dji.sdk.keyvalue.key.BatteryKey
import dji.sdk.keyvalue.key.FlightControllerKey
import dji.sdk.keyvalue.key.KeyTools
import dji.sdk.keyvalue.value.common.LocationCoordinate3D
import dji.v5.manager.KeyManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages real-time telemetry data from the drone.
 * Provides battery, GPS, altitude, RTK, and flight state information.
 */
@Singleton
class TelemetryManager @Inject constructor() {

    // ─── Battery ─────────────────────────────────────────────────
    private val _batteryPercent = MutableStateFlow(0)
    val batteryPercent: StateFlow<Int> = _batteryPercent.asStateFlow()

    // ─── GPS Position ────────────────────────────────────────────
    private val _latitude = MutableStateFlow(0.0)
    val latitude: StateFlow<Double> = _latitude.asStateFlow()

    private val _longitude = MutableStateFlow(0.0)
    val longitude: StateFlow<Double> = _longitude.asStateFlow()

    private val _altitudeAgl = MutableStateFlow(0.0)
    val altitudeAgl: StateFlow<Double> = _altitudeAgl.asStateFlow()

    private val _altitudeMsl = MutableStateFlow(0.0)
    val altitudeMsl: StateFlow<Double> = _altitudeMsl.asStateFlow()

    // ─── RTK ─────────────────────────────────────────────────────
    private val _rtkConnected = MutableStateFlow(false)
    val rtkConnected: StateFlow<Boolean> = _rtkConnected.asStateFlow()

    private val _rtkAccuracyH = MutableStateFlow(999.0)
    val rtkAccuracyH: StateFlow<Double> = _rtkAccuracyH.asStateFlow()

    private val _rtkAccuracyV = MutableStateFlow(999.0)
    val rtkAccuracyV: StateFlow<Double> = _rtkAccuracyV.asStateFlow()

    // ─── Flight State ────────────────────────────────────────────
    private val _isFlying = MutableStateFlow(false)
    val isFlying: StateFlow<Boolean> = _isFlying.asStateFlow()

    private val _gpsSignalLevel = MutableStateFlow(0)
    val gpsSignalLevel: StateFlow<Int> = _gpsSignalLevel.asStateFlow()

    private val _satelliteCount = MutableStateFlow(0)
    val satelliteCount: StateFlow<Int> = _satelliteCount.asStateFlow()

    private val _velocityX = MutableStateFlow(0.0)
    val velocityX: StateFlow<Double> = _velocityX.asStateFlow()

    private val _velocityY = MutableStateFlow(0.0)
    val velocityY: StateFlow<Double> = _velocityY.asStateFlow()

    private val _velocityZ = MutableStateFlow(0.0)
    val velocityZ: StateFlow<Double> = _velocityZ.asStateFlow()

    private val _heading = MutableStateFlow(0.0)
    val heading: StateFlow<Double> = _heading.asStateFlow()

    // ─── Wind Estimate ───────────────────────────────────────────
    private val _windSpeedMs = MutableStateFlow(0.0)
    val windSpeedMs: StateFlow<Double> = _windSpeedMs.asStateFlow()

    private val _windDirection = MutableStateFlow(0.0)
    val windDirection: StateFlow<Double> = _windDirection.asStateFlow()

    /**
     * Start listening to all telemetry streams.
     */
    fun startListening() {
        listenBattery()
        listenPosition()
        listenFlightState()
        listenRtk()
    }

    /**
     * Stop all telemetry listeners.
     */
    fun stopListening() {
        KeyManager.getInstance().cancelListen(this)
    }

    private fun listenBattery() {
        val key = KeyTools.createKey(BatteryKey.KeyChargeRemainingInPercent)
        KeyManager.getInstance().listen(key, this) { _, newValue ->
            (newValue as? Int)?.let { _batteryPercent.value = it }
        }
    }

    private fun listenPosition() {
        // Aircraft location (lat/lng/alt)
        val locationKey = KeyTools.createKey(FlightControllerKey.KeyAircraftLocation3D)
        KeyManager.getInstance().listen(locationKey, this) { _, newValue ->
            (newValue as? LocationCoordinate3D)?.let { loc ->
                _latitude.value = loc.latitude
                _longitude.value = loc.longitude
                _altitudeMsl.value = loc.altitude
            }
        }

        // Altitude above ground
        val altKey = KeyTools.createKey(FlightControllerKey.KeyAltitude)
        KeyManager.getInstance().listen(altKey, this) { _, newValue ->
            (newValue as? Double)?.let { _altitudeAgl.value = it }
        }

        // GPS satellite count
        val satKey = KeyTools.createKey(FlightControllerKey.KeyGPSSatelliteCount)
        KeyManager.getInstance().listen(satKey, this) { _, newValue ->
            (newValue as? Int)?.let { _satelliteCount.value = it }
        }

        // Compass heading
        val headingKey = KeyTools.createKey(FlightControllerKey.KeyCompassHeading)
        KeyManager.getInstance().listen(headingKey, this) { _, newValue ->
            (newValue as? Double)?.let { _heading.value = it }
        }
    }

    private fun listenFlightState() {
        val flyingKey = KeyTools.createKey(FlightControllerKey.KeyIsFlying)
        KeyManager.getInstance().listen(flyingKey, this) { _, newValue ->
            (newValue as? Boolean)?.let { _isFlying.value = it }
        }

        // Velocity
        val velXKey = KeyTools.createKey(FlightControllerKey.KeyAircraftVelocity)
        KeyManager.getInstance().listen(velXKey, this) { _, newValue ->
            // Velocity reported as Velocity3D
        }

        // Wind estimation (derived from flight controller compensations)
        val windKey = KeyTools.createKey(FlightControllerKey.KeyWindSpeed)
        KeyManager.getInstance().listen(windKey, this) { _, newValue ->
            (newValue as? Int)?.let { _windSpeedMs.value = it.toDouble() / 10.0 }
        }

        val windDirKey = KeyTools.createKey(FlightControllerKey.KeyWindDirection)
        KeyManager.getInstance().listen(windDirKey, this) { _, newValue ->
            (newValue as? Int)?.let { _windDirection.value = it.toDouble() }
        }
    }

    private fun listenRtk() {
        val rtkKey = KeyTools.createKey(FlightControllerKey.KeyRTKConnected)
        KeyManager.getInstance().listen(rtkKey, this) { _, newValue ->
            (newValue as? Boolean)?.let { _rtkConnected.value = it }
        }

        // RTK positioning accuracy
        val rtkHKey = KeyTools.createKey(FlightControllerKey.KeyRTKPositioningSolution)
        KeyManager.getInstance().listen(rtkHKey, this) { _, newValue ->
            // Parse RTK accuracy from positioning solution
        }
    }

    // ─── Convenience Methods ─────────────────────────────────────

    /**
     * Check if RTK has a valid fix with centimetric precision.
     */
    fun hasRtkFix(): Boolean = _rtkConnected.value && _rtkAccuracyH.value < 0.02

    /**
     * Check if battery is above the minimum threshold for a mission.
     */
    fun isBatteryAboveMinimum(minimumPercent: Int = 80): Boolean =
        _batteryPercent.value >= minimumPercent

    /**
     * Check if battery is at critical level (return to home).
     */
    fun isBatteryCritical(criticalPercent: Int = 25): Boolean =
        _batteryPercent.value <= criticalPercent

    /**
     * Check if wind speed is within safe limits.
     */
    fun isWindSafe(maxWindMs: Double = 12.0): Boolean =
        _windSpeedMs.value < maxWindMs

    /**
     * Get estimated wind speed in m/s.
     */
    fun getWindSpeedEstimate(): Double = _windSpeedMs.value

    /**
     * Get current position as a snapshot.
     */
    fun getCurrentPosition(): TelemetrySnapshot = TelemetrySnapshot(
        latitude = _latitude.value,
        longitude = _longitude.value,
        altitudeAgl = _altitudeAgl.value,
        altitudeMsl = _altitudeMsl.value,
        heading = _heading.value,
        batteryPercent = _batteryPercent.value,
        rtkConnected = _rtkConnected.value,
        rtkAccuracyH = _rtkAccuracyH.value,
        rtkAccuracyV = _rtkAccuracyV.value,
        windSpeedMs = _windSpeedMs.value,
        satelliteCount = _satelliteCount.value
    )
}

data class TelemetrySnapshot(
    val latitude: Double,
    val longitude: Double,
    val altitudeAgl: Double,
    val altitudeMsl: Double,
    val heading: Double,
    val batteryPercent: Int,
    val rtkConnected: Boolean,
    val rtkAccuracyH: Double,
    val rtkAccuracyV: Double,
    val windSpeedMs: Double,
    val satelliteCount: Int
)
