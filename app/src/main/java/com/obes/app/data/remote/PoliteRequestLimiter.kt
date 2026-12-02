package com.obes.app.data.remote

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class PoliteRequestLimiter(
    private val nowMillis: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) },
) {
    private val startGate = Mutex()
    private var lastStart: Long? = null

    suspend fun awaitStart() = startGate.withLock {
        lastStart?.let { previous ->
            val remaining = 400 - (nowMillis() - previous)
            if (remaining > 0) delay(remaining)
        }
        lastStart = nowMillis()
    }
}
