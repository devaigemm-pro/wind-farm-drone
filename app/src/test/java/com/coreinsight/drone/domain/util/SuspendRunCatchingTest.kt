package com.coreinsight.drone.domain.util

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SuspendRunCatchingTest {

    @Test
    fun `returns success value`() {
        assertEquals(42, suspendRunCatching { 42 }.getOrNull())
    }

    @Test
    fun `wraps regular exceptions as failure`() {
        val result = suspendRunCatching { error("boom") }
        assertTrue(result.isFailure)
        assertEquals("boom", result.exceptionOrNull()?.message)
    }

    @Test(expected = CancellationException::class)
    fun `rethrows CancellationException instead of wrapping it`() {
        suspendRunCatching { throw CancellationException("cancelled") }
    }

    @Test
    fun `cancelled coroutine is really cancelled and not reported as failure`() = runTest {
        var completedNormally = false
        val job = async(start = CoroutineStart.UNDISPATCHED) {
            suspendRunCatching { delay(10_000) }
            completedNormally = true
        }
        job.cancel()
        try { job.await() } catch (_: CancellationException) { }
        assertTrue(job.isCancelled)
        assertEquals(false, completedNormally)
    }
}
