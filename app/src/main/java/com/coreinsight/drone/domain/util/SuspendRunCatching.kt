package com.coreinsight.drone.domain.util

import kotlin.coroutines.cancellation.CancellationException

/**
 * Like [runCatching], but never swallows [CancellationException].
 *
 * Plain `runCatching`/`catch (e: Exception)` inside a coroutine also catches the
 * CancellationException used to cancel it, turning a cancelled job into a "failure" and
 * breaking structured concurrency (viewModelScope, WorkManager, withTimeout...).
 * Use this in any code that calls suspend functions.
 */
inline fun <T> suspendRunCatching(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
