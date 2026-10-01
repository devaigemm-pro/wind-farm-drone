@file:Suppress("unused")
package dji.v5.manager.aircraft.waypoint3

import dji.v5.common.callback.CommonCallbacks
import dji.v5.manager.aircraft.waypoint3.model.WaypointMissionExecuteState

/** Stub for DJI MSDK V5 - No-ops in simulator mode */
class WaypointMissionManager private constructor() {

    fun interface WaypointMissionExecuteStateListener {
        fun onStateChange(state: WaypointMissionExecuteState)
    }

    fun pushKMZFileToAircraft(path: String, callback: CommonCallbacks.CompletionCallbackWithProgress<Double>) {
        callback.onProgressUpdate(1.0)
        callback.onSuccess()
    }

    fun startMission(callback: CommonCallbacks.CompletionCallback) {
        callback.onSuccess()
    }

    fun pauseMission(callback: CommonCallbacks.CompletionCallback) {
        callback.onSuccess()
    }

    fun resumeMission(callback: CommonCallbacks.CompletionCallback) {
        callback.onSuccess()
    }

    fun stopMission(callback: CommonCallbacks.CompletionCallback) {
        callback.onSuccess()
    }

    fun addWaypointMissionExecuteStateListener(listener: WaypointMissionExecuteStateListener?) {}
    fun removeWaypointMissionExecuteStateListener(listener: WaypointMissionExecuteStateListener?) {}

    companion object {
        private val instance = WaypointMissionManager()
        fun getInstance(): WaypointMissionManager = instance
    }
}
