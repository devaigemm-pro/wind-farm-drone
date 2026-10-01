@file:Suppress("unused")
package dji.v5.manager

import dji.sdk.keyvalue.value.product.ProductType
import dji.v5.manager.interfaces.SDKManagerCallback

/** Stub for DJI MSDK V5 - Simulator mode returns mock data */
class SDKManager private constructor() {

    var productType: ProductType = ProductType.UNKNOWN

    fun registerApp(callback: SDKManagerCallback) {
        // In simulator mode, immediately report success
        callback.onRegisterSuccess()
    }

    companion object {
        private val instance = SDKManager()
        fun getInstance(): SDKManager = instance
    }
}
