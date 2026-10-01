@file:Suppress("unused")
package dji.v5.manager.datacenter.media

/** Stub for DJI MSDK V5 */
data class MediaFile(
    val fileName: String = "",
    val fileSize: Long = 0,
    val timeCreated: Long = 0
)

class MediaManager private constructor() {
    companion object {
        private val instance = MediaManager()
        fun getInstance(): MediaManager = instance
    }
}
