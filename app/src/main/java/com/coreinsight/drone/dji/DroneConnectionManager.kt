package com.coreinsight.drone.dji

import dji.sdk.keyvalue.key.FlightControllerKey
import dji.sdk.keyvalue.key.ProductKey
import dji.sdk.keyvalue.key.RemoteControllerKey
import dji.sdk.keyvalue.value.product.ProductType
import dji.v5.common.callback.CommonCallbacks
import dji.v5.common.error.IDJIError
import dji.v5.manager.SDKManager
import dji.v5.manager.aircraft.perception.PerceptionManager
import dji.v5.manager.interfaces.SDKManagerCallback
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages the connection to the DJI drone via MSDK V5.
 * Handles SDK registration, product connection state, and basic device info.
 */
@Singleton
class DroneConnectionManager @Inject constructor() {

    private val _connectionState = MutableStateFlow(DroneConnectionState.DISCONNECTED)
    val connectionState: StateFlow<DroneConnectionState> = _connectionState.asStateFlow()

    private val _productType = MutableStateFlow<ProductType?>(null)
    val productType: StateFlow<ProductType?> = _productType.asStateFlow()

    private val _sdkRegistered = MutableStateFlow(false)
    val sdkRegistered: StateFlow<Boolean> = _sdkRegistered.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    /**
     * Initialize the DJI SDK and begin monitoring connection state.
     * Should be called from Application.onCreate() after SDK manager init.
     */
    fun initialize() {
        SDKManager.getInstance().registerApp(object : SDKManagerCallback {
            override fun onRegisterSuccess() {
                _sdkRegistered.value = true
                _errorMessage.value = null
            }

            override fun onRegisterFailure(error: IDJIError?) {
                _sdkRegistered.value = false
                _errorMessage.value = "SDK Registration failed: ${error?.description()}"
            }

            override fun onProductConnect(productId: Int) {
                _connectionState.value = DroneConnectionState.CONNECTED
                updateProductType()
            }

            override fun onProductDisconnect(productId: Int) {
                _connectionState.value = DroneConnectionState.DISCONNECTED
                _productType.value = null
            }

            override fun onProductChanged(productId: Int) {
                updateProductType()
            }

            override fun onInitProcess(event: dji.v5.manager.interfaces.SDKManagerCallback.SDKManagerEvent?, totalProcess: Int) {
                if (event == dji.v5.manager.interfaces.SDKManagerCallback.SDKManagerEvent.SDK_REGISTRATION_DOING) {
                    _connectionState.value = DroneConnectionState.CONNECTING
                }
            }

            override fun onDatabaseDownloadProgress(current: Long, total: Long) {
                // Database download for fly-safe zones
            }
        })
    }

    private fun updateProductType() {
        try {
            val type = SDKManager.getInstance().productType
            _productType.value = type
        } catch (e: Exception) {
            _productType.value = null
        }
    }

    /**
     * Check if the connected drone is a Matrice 4 Enterprise series.
     */
    fun isMatrice4E(): Boolean {
        val type = _productType.value ?: return false
        return type.name.contains("MATRICE_4", ignoreCase = true)
    }

    /**
     * Check if the drone is connected and ready for operations.
     */
    fun isConnected(): Boolean = _connectionState.value == DroneConnectionState.CONNECTED

    fun teardown() {
        // Cleanup if needed
    }
}

enum class DroneConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED
}
