@file:Suppress("unused")
package dji.sdk.keyvalue.value.gimbal

/** Stub for DJI MSDK V5 */
data class GimbalAngleRotation(
    var mode: GimbalAngleRotationMode = GimbalAngleRotationMode.ABSOLUTE_ANGLE,
    var pitch: Double = 0.0,
    var yaw: Double = 0.0,
    var roll: Double = 0.0,
    var time: Double = 1.0
)

enum class GimbalAngleRotationMode { ABSOLUTE_ANGLE, RELATIVE_ANGLE }
