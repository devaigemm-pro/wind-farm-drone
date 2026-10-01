package com.coreinsight.drone.dji

import dji.sdk.keyvalue.key.FlightControllerKey
import dji.sdk.keyvalue.key.KeyTools
import dji.v5.common.callback.CommonCallbacks
import dji.v5.common.error.IDJIError
import dji.v5.manager.KeyManager
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * High-level flight controller operations.
 * Handles takeoff, landing, return-to-home, and emergency stop.
 */
@Singleton
class FlightController @Inject constructor() {

    /**
     * Command the drone to take off and hover at a safe altitude.
     */
    suspend fun takeoff(): Result<Unit> =
        suspendCancellableCoroutine { continuation ->
            val key = KeyTools.createKey(FlightControllerKey.KeyStartTakeoff)
            KeyManager.getInstance().performAction(
                key,
                null,
                object : CommonCallbacks.CompletionCallbackWithParam<Any?> {
                    override fun onSuccess(param: Any?) {
                        continuation.resume(Result.success(Unit))
                    }

                    override fun onFailure(error: IDJIError) {
                        continuation.resume(Result.failure(
                            Exception("Takeoff failed: ${error.description()}")
                        ))
                    }
                }
            )
        }

    /**
     * Command the drone to land at current position.
     */
    suspend fun land(): Result<Unit> =
        suspendCancellableCoroutine { continuation ->
            val key = KeyTools.createKey(FlightControllerKey.KeyStartAutoLanding)
            KeyManager.getInstance().performAction(
                key,
                null,
                object : CommonCallbacks.CompletionCallbackWithParam<Any?> {
                    override fun onSuccess(param: Any?) {
                        continuation.resume(Result.success(Unit))
                    }

                    override fun onFailure(error: IDJIError) {
                        continuation.resume(Result.failure(
                            Exception("Landing failed: ${error.description()}")
                        ))
                    }
                }
            )
        }

    /**
     * Command the drone to return to the home point.
     * Used for battery critical situations or manual abort.
     */
    suspend fun returnToHome(): Result<Unit> =
        suspendCancellableCoroutine { continuation ->
            val key = KeyTools.createKey(FlightControllerKey.KeyStartGoHome)
            KeyManager.getInstance().performAction(
                key,
                null,
                object : CommonCallbacks.CompletionCallbackWithParam<Any?> {
                    override fun onSuccess(param: Any?) {
                        continuation.resume(Result.success(Unit))
                    }

                    override fun onFailure(error: IDJIError) {
                        continuation.resume(Result.failure(
                            Exception("Return to home failed: ${error.description()}")
                        ))
                    }
                }
            )
        }

    /**
     * Cancel return-to-home and resume manual/mission control.
     */
    suspend fun cancelReturnToHome(): Result<Unit> =
        suspendCancellableCoroutine { continuation ->
            val key = KeyTools.createKey(FlightControllerKey.KeyStopGoHome)
            KeyManager.getInstance().performAction(
                key,
                null,
                object : CommonCallbacks.CompletionCallbackWithParam<Any?> {
                    override fun onSuccess(param: Any?) {
                        continuation.resume(Result.success(Unit))
                    }

                    override fun onFailure(error: IDJIError) {
                        continuation.resume(Result.failure(
                            Exception("Cancel RTH failed: ${error.description()}")
                        ))
                    }
                }
            )
        }

    /**
     * Set the home location to current GPS position.
     */
    suspend fun setHomeLocationToCurrent(): Result<Unit> =
        suspendCancellableCoroutine { continuation ->
            val key = KeyTools.createKey(FlightControllerKey.KeyHomeLocationUsingCurrentAircraftLocation)
            KeyManager.getInstance().performAction(
                key,
                null,
                object : CommonCallbacks.CompletionCallbackWithParam<Any?> {
                    override fun onSuccess(param: Any?) {
                        continuation.resume(Result.success(Unit))
                    }

                    override fun onFailure(error: IDJIError) {
                        continuation.resume(Result.failure(
                            Exception("Set home failed: ${error.description()}")
                        ))
                    }
                }
            )
        }

    /**
     * Set the Return-to-Home altitude in meters.
     */
    suspend fun setRthAltitude(altitudeM: Int): Result<Unit> =
        suspendCancellableCoroutine { continuation ->
            val key = KeyTools.createKey(FlightControllerKey.KeyGoHomeHeight)
            KeyManager.getInstance().setValue(
                key,
                altitudeM,
                object : CommonCallbacks.CompletionCallback {
                    override fun onSuccess() {
                        continuation.resume(Result.success(Unit))
                    }

                    override fun onFailure(error: IDJIError) {
                        continuation.resume(Result.failure(
                            Exception("Set RTH altitude failed: ${error.description()}")
                        ))
                    }
                }
            )
        }
}
