package com.coreinsight.drone.dji

import com.coreinsight.drone.domain.model.FlightPlan
import com.coreinsight.drone.domain.model.MissionState
import com.coreinsight.drone.flightplan.KmzGenerator
import dji.v5.common.callback.CommonCallbacks
import dji.v5.common.error.IDJIError
import dji.v5.manager.aircraft.waypoint3.WaypointMissionManager as DjiWaypointManager
import dji.v5.manager.aircraft.waypoint3.model.WaypointMissionExecuteState
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Manages waypoint missions using DJI MSDK V5's IWaypointMissionManager.
 * Handles mission upload, execution, pause/resume, and progress monitoring.
 */
@Singleton
class WaypointMissionManager @Inject constructor(
    private val kmzGenerator: KmzGenerator
) {

    private val _missionState = MutableStateFlow(MissionState.IDLE)
    val missionState: StateFlow<MissionState> = _missionState.asStateFlow()

    private val _missionProgress = MutableStateFlow(0f) // 0.0 to 1.0
    val missionProgress: StateFlow<Float> = _missionProgress.asStateFlow()

    private val _currentWaypointIndex = MutableStateFlow(0)
    val currentWaypointIndex: StateFlow<Int> = _currentWaypointIndex.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private var currentKmzFile: File? = null
    private var totalWaypoints: Int = 0
    private var missionListener: DjiWaypointManager.WaypointMissionExecuteStateListener? = null

    /**
     * Prepare a mission from a flight plan.
     * Generates KMZ and uploads it to the aircraft.
     */
    suspend fun prepareMission(flightPlan: FlightPlan): Result<Unit> {
        return try {
            _missionState.value = MissionState.UPLOADING_MISSION
            _errorMessage.value = null
            totalWaypoints = flightPlan.waypoints.size

            // Generate KMZ file
            val kmzFile = kmzGenerator.generateKmz(flightPlan)
            currentKmzFile = kmzFile

            // Upload to aircraft
            val uploadResult = uploadMission(kmzFile)
            if (uploadResult.isFailure) {
                _missionState.value = MissionState.ERROR
                _errorMessage.value = uploadResult.exceptionOrNull()?.message
                return uploadResult
            }

            _missionState.value = MissionState.READY
            Result.success(Unit)
        } catch (e: Exception) {
            _missionState.value = MissionState.ERROR
            _errorMessage.value = e.message
            Result.failure(e)
        }
    }

    /**
     * Upload the KMZ mission file to the aircraft.
     */
    private suspend fun uploadMission(kmzFile: File): Result<Unit> =
        suspendCancellableCoroutine { continuation ->
            DjiWaypointManager.getInstance().pushKMZFileToAircraft(
                kmzFile.absolutePath,
                object : CommonCallbacks.CompletionCallbackWithProgress<Double> {
                    override fun onProgressUpdate(progress: Double) {
                        // Upload progress (0-1)
                    }

                    override fun onSuccess() {
                        continuation.resume(Result.success(Unit))
                    }

                    override fun onFailure(error: IDJIError) {
                        continuation.resume(Result.failure(
                            Exception("Mission upload failed: ${error.description()}")
                        ))
                    }
                }
            )
        }

    /**
     * Start executing the uploaded mission.
     */
    suspend fun startMission(): Result<Unit> {
        return try {
            if (_missionState.value != MissionState.READY) {
                return Result.failure(Exception("Mission not ready. Current state: ${_missionState.value}"))
            }

            startMissionStateListener()

            val result = suspendCancellableCoroutine<Result<Unit>> { continuation ->
                DjiWaypointManager.getInstance().startMission(
                    object : CommonCallbacks.CompletionCallback {
                        override fun onSuccess() {
                            continuation.resume(Result.success(Unit))
                        }

                        override fun onFailure(error: IDJIError) {
                            continuation.resume(Result.failure(
                                Exception("Mission start failed: ${error.description()}")
                            ))
                        }
                    }
                )
            }

            if (result.isSuccess) {
                _missionState.value = MissionState.EXECUTING
            } else {
                _missionState.value = MissionState.ERROR
                _errorMessage.value = result.exceptionOrNull()?.message
            }

            result
        } catch (e: Exception) {
            _missionState.value = MissionState.ERROR
            _errorMessage.value = e.message
            Result.failure(e)
        }
    }

    /**
     * Pause the current mission. The drone will hover in place.
     */
    suspend fun pauseMission(): Result<Unit> =
        suspendCancellableCoroutine { continuation ->
            DjiWaypointManager.getInstance().pauseMission(
                object : CommonCallbacks.CompletionCallback {
                    override fun onSuccess() {
                        _missionState.value = MissionState.PAUSED
                        continuation.resume(Result.success(Unit))
                    }

                    override fun onFailure(error: IDJIError) {
                        continuation.resume(Result.failure(
                            Exception("Pause failed: ${error.description()}")
                        ))
                    }
                }
            )
        }

    /**
     * Resume the paused mission.
     */
    suspend fun resumeMission(): Result<Unit> =
        suspendCancellableCoroutine { continuation ->
            DjiWaypointManager.getInstance().resumeMission(
                object : CommonCallbacks.CompletionCallback {
                    override fun onSuccess() {
                        _missionState.value = MissionState.EXECUTING
                        continuation.resume(Result.success(Unit))
                    }

                    override fun onFailure(error: IDJIError) {
                        continuation.resume(Result.failure(
                            Exception("Resume failed: ${error.description()}")
                        ))
                    }
                }
            )
        }

    /**
     * Stop/cancel the current mission. The drone will hover.
     */
    suspend fun stopMission(): Result<Unit> =
        suspendCancellableCoroutine { continuation ->
            DjiWaypointManager.getInstance().stopMission(
                object : CommonCallbacks.CompletionCallback {
                    override fun onSuccess() {
                        _missionState.value = MissionState.IDLE
                        _missionProgress.value = 0f
                        continuation.resume(Result.success(Unit))
                    }

                    override fun onFailure(error: IDJIError) {
                        continuation.resume(Result.failure(
                            Exception("Stop failed: ${error.description()}")
                        ))
                    }
                }
            )
        }

    /**
     * Listen to mission execution state changes.
     */
    private fun startMissionStateListener() {
        stopMissionStateListener()

        missionListener = DjiWaypointManager.WaypointMissionExecuteStateListener { state ->
            when (state) {
                WaypointMissionExecuteState.READY -> _missionState.value = MissionState.READY
                WaypointMissionExecuteState.EXECUTING -> _missionState.value = MissionState.EXECUTING
                WaypointMissionExecuteState.PAUSED -> _missionState.value = MissionState.PAUSED
                WaypointMissionExecuteState.FINISHED -> {
                    _missionState.value = MissionState.COMPLETED
                    _missionProgress.value = 1f
                    cleanup()
                }
                else -> {}
            }
        }

        DjiWaypointManager.getInstance().addWaypointMissionExecuteStateListener(missionListener)
    }

    private fun stopMissionStateListener() {
        missionListener?.let {
            DjiWaypointManager.getInstance().removeWaypointMissionExecuteStateListener(it)
        }
        missionListener = null
    }

    /**
     * Update progress when a waypoint is reached.
     * Called by the telemetry listener when a photo action is triggered.
     */
    fun onWaypointReached(waypointIndex: Int) {
        _currentWaypointIndex.value = waypointIndex
        if (totalWaypoints > 0) {
            _missionProgress.value = (waypointIndex + 1).toFloat() / totalWaypoints
        }
    }

    /**
     * Clean up mission resources.
     */
    private fun cleanup() {
        currentKmzFile?.let { kmzGenerator.deleteKmz(it) }
        currentKmzFile = null
        stopMissionStateListener()
    }

    fun reset() {
        _missionState.value = MissionState.IDLE
        _missionProgress.value = 0f
        _currentWaypointIndex.value = 0
        _errorMessage.value = null
        cleanup()
    }
}
