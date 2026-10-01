package com.coreinsight.drone.dji

import com.coreinsight.drone.domain.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Simulator mode for testing the app on a regular smartphone without a DJI drone.
 * Mocks all drone hardware responses: telemetry, camera, gimbal, waypoint missions.
 *
 * Enable by setting SimulatorMode.enabled = true in the app settings or via build config.
 *
 * This allows full end-to-end testing of:
 * - Flight plan generation and visualization
 * - Photo capture pipeline (with dummy images)
 * - Upload/sync to Supabase
 * - Mission state transitions
 * - UI behavior during mission
 */
@Singleton
class SimulatorMode @Inject constructor() {

    companion object {
        /** Set to true to enable simulator mode (no drone hardware needed) */
        var enabled: Boolean = true
    }

    // ─── Simulated Telemetry State ───────────────────────────────

    private val _batteryPercent = MutableStateFlow(95)
    val batteryPercent: StateFlow<Int> = _batteryPercent.asStateFlow()

    private val _latitude = MutableStateFlow(40.4168)   // Madrid default
    val latitude: StateFlow<Double> = _latitude.asStateFlow()

    private val _longitude = MutableStateFlow(-3.7038)
    val longitude: StateFlow<Double> = _longitude.asStateFlow()

    private val _altitudeAgl = MutableStateFlow(0.0)
    val altitudeAgl: StateFlow<Double> = _altitudeAgl.asStateFlow()

    private val _rtkConnected = MutableStateFlow(true)
    val rtkConnected: StateFlow<Boolean> = _rtkConnected.asStateFlow()

    private val _windSpeedMs = MutableStateFlow(3.5)
    val windSpeedMs: StateFlow<Double> = _windSpeedMs.asStateFlow()

    private val _isFlying = MutableStateFlow(false)
    val isFlying: StateFlow<Boolean> = _isFlying.asStateFlow()

    private val _missionState = MutableStateFlow(MissionState.IDLE)
    val missionState: StateFlow<MissionState> = _missionState.asStateFlow()

    private val _missionProgress = MutableStateFlow(0f)
    val missionProgress: StateFlow<Float> = _missionProgress.asStateFlow()

    private val _currentWaypoint = MutableStateFlow(0)
    val currentWaypoint: StateFlow<Int> = _currentWaypoint.asStateFlow()

    private var simulationJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    // ─── Simulated Flight Plan Execution ─────────────────────────

    private var waypoints: List<Waypoint> = emptyList()

    /**
     * Simulate preparing and uploading a mission.
     */
    suspend fun prepareMission(flightPlan: FlightPlan): Result<Unit> {
        waypoints = flightPlan.waypoints
        _missionState.value = MissionState.UPLOADING_MISSION
        delay(2000) // Simulate upload time
        _missionState.value = MissionState.READY
        return Result.success(Unit)
    }

    /**
     * Simulate starting a mission. Flies through waypoints with realistic timing.
     */
    fun startMission(
        onWaypointReached: suspend (Int, Waypoint) -> Unit = { _, _ -> }
    ) {
        if (waypoints.isEmpty()) return

        _missionState.value = MissionState.EXECUTING
        _isFlying.value = true
        _currentWaypoint.value = 0

        simulationJob = scope.launch {
            for ((index, waypoint) in waypoints.withIndex()) {
                if (!isActive) break

                // Simulate flying to waypoint
                _latitude.value = waypoint.latitude
                _longitude.value = waypoint.longitude
                _altitudeAgl.value = waypoint.altitudeM
                _currentWaypoint.value = index
                _missionProgress.value = (index + 1).toFloat() / waypoints.size

                // Simulate battery drain (~0.3% per waypoint)
                _batteryPercent.value = (95 - (index * 0.3)).toInt().coerceAtLeast(20)

                // Simulate wind variation
                _windSpeedMs.value = 3.0 + Random.nextDouble(0.0, 2.0)

                // Notify waypoint reached (triggers photo capture in real flow)
                onWaypointReached(index, waypoint)

                // Time at waypoint (photo capture + stabilization)
                delay(1500)

                // Transit time to next waypoint
                if (index < waypoints.size - 1) {
                    delay(800)
                }
            }

            // Mission complete
            _missionState.value = MissionState.COMPLETED
            _missionProgress.value = 1f
            _isFlying.value = false
        }
    }

    fun pauseMission() {
        simulationJob?.cancel()
        _missionState.value = MissionState.PAUSED
    }

    fun resumeMission(onWaypointReached: suspend (Int, Waypoint) -> Unit = { _, _ -> }) {
        val resumeIndex = _currentWaypoint.value
        val remaining = waypoints.drop(resumeIndex)

        _missionState.value = MissionState.EXECUTING

        simulationJob = scope.launch {
            for ((i, waypoint) in remaining.withIndex()) {
                if (!isActive) break
                val globalIndex = resumeIndex + i

                _latitude.value = waypoint.latitude
                _longitude.value = waypoint.longitude
                _altitudeAgl.value = waypoint.altitudeM
                _currentWaypoint.value = globalIndex
                _missionProgress.value = (globalIndex + 1).toFloat() / waypoints.size

                onWaypointReached(globalIndex, waypoint)
                delay(1500)

                if (globalIndex < waypoints.size - 1) delay(800)
            }

            _missionState.value = MissionState.COMPLETED
            _missionProgress.value = 1f
            _isFlying.value = false
        }
    }

    fun stopMission() {
        simulationJob?.cancel()
        _missionState.value = MissionState.IDLE
        _missionProgress.value = 0f
        _isFlying.value = false
    }

    fun returnToHome() {
        simulationJob?.cancel()
        _missionState.value = MissionState.IDLE
        _isFlying.value = false
        _altitudeAgl.value = 0.0

        scope.launch {
            // Simulate RTH descent
            for (alt in 80 downTo 0 step 5) {
                _altitudeAgl.value = alt.toDouble()
                delay(500)
            }
        }
    }

    // ─── Simulated Camera ────────────────────────────────────────

    /**
     * Simulate a photo capture. Returns a fake file path.
     * In a real smartphone test, this creates a small dummy JPEG.
     */
    suspend fun capturePhoto(): Result<String> {
        delay(300) // Simulate shutter delay
        return Result.success("simulated_photo_${System.currentTimeMillis()}.jpg")
    }

    /**
     * Get a simulated sharpness score (usually good).
     */
    fun getSimulatedSharpnessScore(): Double {
        return Random.nextDouble(60.0, 95.0)
    }

    // ─── Simulated Gimbal ────────────────────────────────────────

    private val _gimbalPitch = MutableStateFlow(0.0)
    val gimbalPitch: StateFlow<Double> = _gimbalPitch.asStateFlow()

    private val _gimbalYaw = MutableStateFlow(0.0)
    val gimbalYaw: StateFlow<Double> = _gimbalYaw.asStateFlow()

    suspend fun rotateGimbal(pitch: Double, yaw: Double): Result<Unit> {
        delay(500) // Simulate rotation time
        _gimbalPitch.value = pitch
        _gimbalYaw.value = yaw
        return Result.success(Unit)
    }

    // ─── Telemetry Snapshot ──────────────────────────────────────

    fun getCurrentPosition(): TelemetrySnapshot = TelemetrySnapshot(
        latitude = _latitude.value,
        longitude = _longitude.value,
        altitudeAgl = _altitudeAgl.value,
        altitudeMsl = _altitudeAgl.value + 650, // Assume 650m base elevation
        heading = 0.0,
        batteryPercent = _batteryPercent.value,
        rtkConnected = _rtkConnected.value,
        rtkAccuracyH = 0.015,
        rtkAccuracyV = 0.025,
        windSpeedMs = _windSpeedMs.value,
        satelliteCount = 18
    )

    // ─── Configuration ───────────────────────────────────────────

    /**
     * Set the simulated home position (turbine location for testing).
     */
    fun setHomePosition(lat: Double, lng: Double) {
        _latitude.value = lat
        _longitude.value = lng
    }

    fun reset() {
        simulationJob?.cancel()
        _batteryPercent.value = 95
        _altitudeAgl.value = 0.0
        _isFlying.value = false
        _missionState.value = MissionState.IDLE
        _missionProgress.value = 0f
        _currentWaypoint.value = 0
        _windSpeedMs.value = 3.5
    }
}
