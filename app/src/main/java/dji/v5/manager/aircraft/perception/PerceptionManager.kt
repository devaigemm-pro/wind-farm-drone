@file:Suppress("unused")
package dji.v5.manager.aircraft.perception

/** Stub for DJI MSDK V5 */
class PerceptionManager private constructor() {
    companion object {
        private val instance = PerceptionManager()
        fun getInstance(): PerceptionManager = instance
    }
}
