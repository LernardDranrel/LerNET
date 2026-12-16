package app.lernet.desktop

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal inline fun cancelExpertScopeAfterShutdown(scope: CoroutineScope, shutdown: () -> Unit) {
    try {
        shutdown()
    } finally {
        scope.cancel()
    }
}

/** Stop invalidates Start requests waiting behind a previous operation, before its coroutine is scheduled. */
internal class DesktopExpertStartGate(private val mutex: Mutex) {
    private val desiredEpoch = AtomicLong()
    private var stopping: Long? = null

    fun snapshot(): Long = desiredEpoch.get()

    @Synchronized fun requestIfCurrent(expected: Long): Long? =
        if (stopping == null && desiredEpoch.compareAndSet(expected, expected + 1)) expected + 1 else null

    fun requestStart(): Long = desiredEpoch.incrementAndGet()

    fun requestStop() {
        desiredEpoch.incrementAndGet()
    }

    /** Serialize receipt publication with revocation, without delaying native cancellation on the operation mutex. */
    @Synchronized fun beginStop(): Long? {
        if (stopping != null) return null
        return desiredEpoch.incrementAndGet().also { stopping = it }
    }

    @Synchronized fun finishStop(ticket: Long) {
        if (ticket == stopping) stopping = null
    }

    @Synchronized fun whileAdmitted(action: () -> Unit) {
        if (stopping == null) action()
    }

    fun isCurrent(ticket: Long): Boolean = ticket == desiredEpoch.get()

    suspend fun runIfCurrent(ticket: Long, action: suspend () -> Unit) = mutex.withLock {
        if (isCurrent(ticket)) action()
    }
}
