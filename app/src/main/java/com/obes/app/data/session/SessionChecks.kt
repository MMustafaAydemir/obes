package com.obes.app.data.session

import com.obes.app.domain.academic.StudyAccount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A check lives only while at least one caller is waiting for this account. */
internal class SessionChecks {
    private class Check(val result: Deferred<Boolean>, var waiters: Int = 0)
    private val pending = mutableMapOf<StudyAccount.Real, Check>()

    suspend fun verify(account: StudyAccount.Real, check: suspend () -> Boolean): Boolean =
        checkNotNull(join(account, check))

    suspend fun awaitPending(account: StudyAccount.Real) {
        join(account, null)
    }

    private suspend fun join(account: StudyAccount.Real, start: (suspend () -> Boolean)?): Boolean? {
        val context = currentCoroutineContext()
        context.ensureActive()
        val check = synchronized(pending) {
            val existing = pending[account]
            val selected = if (existing != null && !existing.result.isCompleted) existing else {
                if (start == null) return null
                // The first caller may leave before other callers. The last waiter owns cancellation.
                val scope = CoroutineScope(context.minusKey(Job))
                Check(scope.async(start = CoroutineStart.LAZY) { start() }).also { pending[account] = it }
            }
            selected.waiters++
            selected
        }
        try {
            return check.result.await()
        } finally {
            val last = synchronized(pending) {
                check.waiters--
                if (check.waiters == 0 && pending[account] === check) pending.remove(account)
                check.waiters == 0
            }
            if (last) check.result.cancel()
        }
    }

    fun invalidate(account: StudyAccount.Real) {
        synchronized(pending) { pending.remove(account) }?.result?.cancel()
    }
}
