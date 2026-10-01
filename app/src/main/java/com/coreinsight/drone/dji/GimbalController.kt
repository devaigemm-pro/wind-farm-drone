package com.coreinsight.drone.dji

import dji.sdk.keyvalue.key.GimbalKey
import dji.sdk.keyvalue.key.KeyTools
import dji.sdk.keyvalue.value.common.ComponentIndexType
import dji.sdk.keyvalue.value.gimbal.GimbalAngleRotation
import dji.sdk.keyvalue.value.gimbal.GimbalAngleRotationMode
import dji.v5.common.callback.CommonCallbacks
import dji.v5.common.error.IDJIError
import dji.v5.manager.KeyManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Controls the gimbal orientation for inspection photography.
 * Ensures the camera is always perpendicular to the blade face being inspected.
 */
@Singleton
class GimbalController @Inject constructor() {

    private val _currentPitch = MutableStateFlow(0.0)
    val currentPitch: StateFlow<Double> = _currentPitch.asStateFlow()

    private val _currentYaw = MutableStateFlow(0.0)
    val currentYaw: StateFlow<Double> = _currentYaw.asStateFlow()

    private val _currentRoll = MutableStateFlow(0.0)
    val currentRoll: StateFlow<Double> = _currentRoll.asStateFlow()

    /**
     * Rotate gimbal to the specified orientation (absolute angles).
     *
     * @param pitch Pitch angle in degrees (-90 down, 0 horizon, 30 up)
     * @param yaw Yaw angle in degrees (0-360, relative to aircraft heading)
     * @param roll Roll angle in degrees (usually 0)
     * @param durationSeconds Time to complete rotation
     */
    suspend fun rotateTo(
        pitch: Double,
        yaw: Double,
        roll: Double = 0.0,
        durationSeconds: Double = 1.0
    ): Result<Unit> = suspendCancellableCoroutine { continuation ->
        val rotation = GimbalAngleRotation().apply {
            mode = GimbalAngleRotationMode.ABSOLUTE_ANGLE
            this.pitch = pitch
            this.yaw = yaw
            this.roll = roll
            this.time = durationSeconds
        }

        val key = KeyTools.createKey(GimbalKey.KeyRotateByAngle, ComponentIndexType.LEFT_OR_MAIN)

        KeyManager.getInstance().performAction(
            key,
            rotation,
            object : CommonCallbacks.CompletionCallbackWithParam<Any?> {
                override fun onSuccess(param: Any?) {
                    _currentPitch.value = pitch
                    _currentYaw.value = yaw
                    _currentRoll.value = roll
                    continuation.resume(Result.success(Unit))
                }

                override fun onFailure(error: IDJIError) {
                    continuation.resume(Result.failure(
                        Exception("Gimbal rotation failed: ${error.description()}")
                    ))
                }
            }
        )
    }

    /**
     * Orient gimbal for a specific blade face inspection.
     * LE/TE: pitch down to look at blade surface from above/below
     * SS/PS: pitch horizontal to look at blade from the side
     */
    suspend fun orientForFace(
        gimbalPitch: Double,
        gimbalYaw: Double
    ): Result<Unit> {
        return rotateTo(
            pitch = gimbalPitch,
            yaw = gimbalYaw,
            roll = 0.0,
            durationSeconds = 1.5
        )
    }

    /**
     * Reset gimbal to neutral position (looking forward and level).
     */
    suspend fun resetToNeutral(): Result<Unit> {
        return rotateTo(pitch = 0.0, yaw = 0.0, roll = 0.0, durationSeconds = 2.0)
    }

    /**
     * Start listening to gimbal attitude updates.
     */
    fun startAttitudeListener() {
        val pitchKey = KeyTools.createKey(GimbalKey.KeyGimbalAttitudePitch, ComponentIndexType.LEFT_OR_MAIN)
        KeyManager.getInstance().listen(pitchKey, this) { _, newValue ->
            (newValue as? Double)?.let { _currentPitch.value = it }
        }

        val yawKey = KeyTools.createKey(GimbalKey.KeyGimbalAttitudeYaw, ComponentIndexType.LEFT_OR_MAIN)
        KeyManager.getInstance().listen(yawKey, this) { _, newValue ->
            (newValue as? Double)?.let { _currentYaw.value = it }
        }
    }

    fun stopAttitudeListener() {
        KeyManager.getInstance().cancelListen(this)
    }
}
