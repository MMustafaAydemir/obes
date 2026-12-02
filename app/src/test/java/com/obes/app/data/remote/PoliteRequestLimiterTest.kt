package com.obes.app.data.remote

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PoliteRequestLimiterTest {
    @Test
    fun `concurrent requests are spaced by at least 400 milliseconds`() = runTest {
        val limiter = PoliteRequestLimiter { testScheduler.currentTime }
        val starts = mutableListOf<Long>()
        repeat(4) {
            launch {
                limiter.awaitStart()
                starts += testScheduler.currentTime
            }
        }
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(0L, 400L, 800L, 1_200L), starts)
    }

    @Test
    fun `all account clients share the two request dispatch limit`() {
        val base = obsHttpClient()
        val other = base.newBuilder().build()
        assertEquals(2, base.dispatcher.maxRequests)
        assertEquals(2, base.dispatcher.maxRequestsPerHost)
        assertSame(base.dispatcher, other.dispatcher)
    }
}
