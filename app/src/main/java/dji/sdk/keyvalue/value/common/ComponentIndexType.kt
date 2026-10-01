@file:Suppress("unused")
package dji.sdk.keyvalue.value.common

/** Stub for DJI MSDK V5 */
enum class ComponentIndexType {
    LEFT_OR_MAIN,
    RIGHT,
    UP
}

data class LocationCoordinate3D(
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val altitude: Double = 0.0
)
