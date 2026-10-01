@file:Suppress("unused")
package dji.v5.manager.interfaces

import dji.v5.common.error.IDJIError

/** Stub for DJI MSDK V5 */
interface SDKManagerCallback {
    fun onRegisterSuccess()
    fun onRegisterFailure(error: IDJIError?)
    fun onProductConnect(productId: Int)
    fun onProductDisconnect(productId: Int)
    fun onProductChanged(productId: Int)
    fun onInitProcess(event: SDKManagerEvent?, totalProcess: Int)
    fun onDatabaseDownloadProgress(current: Long, total: Long)

    enum class SDKManagerEvent {
        SDK_REGISTRATION_DOING,
        SDK_REGISTRATION_SUCCESS
    }
}
