@file:Suppress("unused")
package dji.v5.common.callback

import dji.v5.common.error.IDJIError

/** Stub for DJI MSDK V5 */
object CommonCallbacks {
    interface CompletionCallback {
        fun onSuccess()
        fun onFailure(error: IDJIError)
    }

    interface CompletionCallbackWithParam<T> {
        fun onSuccess(param: T?)
        fun onFailure(error: IDJIError)
    }

    interface CompletionCallbackWithProgress<T> {
        fun onProgressUpdate(progress: T)
        fun onSuccess()
        fun onFailure(error: IDJIError)
    }
}
