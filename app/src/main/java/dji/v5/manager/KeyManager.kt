@file:Suppress("unused")
package dji.v5.manager

import dji.v5.common.callback.CommonCallbacks

/** Stub for DJI MSDK V5 - All operations are no-ops in simulator mode */
class KeyManager private constructor() {

    fun <T> setValue(key: Any, value: T, callback: CommonCallbacks.CompletionCallback) {
        callback.onSuccess()
    }

    fun <T> performAction(key: Any, param: T?, callback: CommonCallbacks.CompletionCallbackWithParam<Any?>) {
        callback.onSuccess(null)
    }

    fun listen(key: Any, holder: Any, listener: (Any?, Any?) -> Unit) {
        // No-op in simulator mode
    }

    fun cancelListen(holder: Any) {
        // No-op in simulator mode
    }

    companion object {
        private val instance = KeyManager()
        fun getInstance(): KeyManager = instance
    }
}
