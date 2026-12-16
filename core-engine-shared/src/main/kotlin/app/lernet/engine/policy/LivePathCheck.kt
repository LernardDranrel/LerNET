package app.lernet.engine.policy

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Information about an actual request through the selected path, separate from the server TCP dial. */
sealed interface PathReading {
    data object Ready : PathReading
    data object Checking : PathReading
    data class Waiting(val seconds: Long) : PathReading
    data class Result(val latencyMs: Long?, val atMs: Long, val routeConflict: Boolean = false, val httpStatus: Int? = null) : PathReading
    val busy: Boolean get() = this is Checking || this is Waiting
}

/**
 * The quick panel uses the same scheduler, connection budget and proof as automatic recovery.
 * One owner per native session and network. An already-running check satisfies a button press.
 */
class LivePathCheck {
    private var owner: TunnelProbeSchedule? = null
    private var requested = false
    private var scheduled = false
    private val current = MutableStateFlow<PathReading?>(null)
    val reading = current.asStateFlow()

    @Synchronized fun attach(schedule: TunnelProbeSchedule?) {
        owner = schedule
        requested = false
        scheduled = false
        current.value = schedule?.let { PathReading.Ready }
    }

    @Synchronized fun request() {
        val value = current.value ?: return
        if (value.busy) return
        requested = true
        current.value = PathReading.Checking
    }

    /** Called only by the owning monitor, before reserving a connection budget slot. */
    @Synchronized fun takeDue(schedule: TunnelProbeSchedule, now: Long): TunnelProbeSchedule.Reason? {
        if (owner !== schedule) return null
        return synchronized(schedule) {
            if (requested) {
                requested = false
                scheduled = true
                schedule.onRequest(now)
            }
            val due = schedule.takeDue(now)
            if (due != null) {
                scheduled = false
                current.value = PathReading.Checking
            } else if (scheduled) {
                val next = schedule.nextCheckAt()
                if (next == null) {
                    // Incoming traffic can withdraw a silence-only probe while it waits for budget.
                    scheduled = false
                    current.value = PathReading.Ready
                } else if (next > now) {
                    current.value = PathReading.Waiting((next - now + 999) / 1_000)
                }
            }
            due
        }
    }

    @Synchronized fun deferred(schedule: TunnelProbeSchedule, reason: TunnelProbeSchedule.Reason, now: Long, waitMs: Long) {
        if (owner !== schedule) return
        val next = synchronized(schedule) {
            schedule.defer(reason, now + waitMs)
            schedule.nextCheckAt()
        }
        scheduled = next != null
        current.value = if (next == null) PathReading.Ready else PathReading.Waiting((next - now + 999) / 1_000)
    }

    @Synchronized fun complete(
        schedule: TunnelProbeSchedule,
        at: Long,
        ms: Long?,
        routeConflict: Boolean = false,
        httpStatus: Int? = null
    ) {
        if (owner !== schedule) return
        requested = false
        scheduled = false
        val latency = ms?.coerceAtLeast(1L)?.takeUnless { routeConflict }
        current.value = PathReading.Result(latency, at, routeConflict, httpStatus?.takeIf { latency != null && it in 200..599 })
    }
}
