package app.lernet.engine.policy

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Bounded, process-local meter. Only the aggregate core counters and the session's state enter
 * this buffer, never a request, a destination, or a credential. Sampling starts with a session.
 */
class SessionTrail(private val clock: () -> Long = System::currentTimeMillis) {
    data class Point(
        val timeMs: Long,
        val status: VpnStatus,
        val exitId: String?,
        val upBps: Long?,
        val downBps: Long?,
        val changedExit: Boolean,
        val changedState: Boolean,
    )

    private data class Counters(val time: Long, val up: Long, val down: Long, val generation: Long?, val exitId: String?)
    private var last: Counters? = null
    private var lastVerifiedExit: String? = null
    private val points = ArrayDeque<Point>()
    private val signal = MutableStateFlow<Point?>(null)
    val latest = signal.asStateFlow()

    /** Use the recording clock for expiry too. Negative age means the clock moved back. */
    fun ageMs(point: Point): Long = clock() - point.timeMs

    @Synchronized
    fun record(status: VpnStatus, exitId: String?, generation: Long? = null, up: Long? = null, down: Long? = null) {
        val now = clock()
        if (points.lastOrNull()?.let { it.timeMs > now } == true) clear()
        trim(now)
        val previous = points.lastOrNull()
        if (status == VpnStatus.OFF && previous == null) return
        val live = status !in stopped
        val exit = exitId.takeIf { live }
        val switched = status == VpnStatus.ONLINE && exit != null && lastVerifiedExit != null && lastVerifiedExit != exit
        if (status == VpnStatus.OFF) lastVerifiedExit = null
        if (status == VpnStatus.ONLINE && exit != null) lastVerifiedExit = exit
        if (!live || status == VpnStatus.WAITING_NETWORK || last?.exitId != exit) last = null
        val changed = previous?.status != status
        val counters = if (live && status != VpnStatus.WAITING_NETWORK && up != null && down != null && up >= 0 && down >= 0)
            Counters(now, up, down, generation, exit) else null
        val before = last
        if (!changed && previous?.exitId == exit && !switched && counters == null) return
        if (!changed && !switched && before != null && counters != null && before.generation == generation &&
            now - before.time < MIN_MS && counters.up >= before.up && counters.down >= before.down) return
        if (counters != null) last = counters
        val dt = before?.let { now - it.time } ?: 0L
        val measured = counters != null && before != null && before.generation == generation &&
            dt in MIN_MS..MAX_MS && counters.up >= before.up && counters.down >= before.down
        fun rate(total: Long?, old: Long?): Long? = if (!measured || total == null || old == null) null
            else ((total - old) * 1000.0 / dt).toLong()
        val point = Point(now, status, exit, rate(up, before?.up), rate(down, before?.down), switched, changed)
        points.addLast(point)
        if (points.size > LIMIT) points.removeFirst()
        signal.value = point
    }

    private fun trim(now: Long) {
        while (points.firstOrNull()?.let { now - it.timeMs > HISTORY_MS } == true) points.removeFirst()
        if (points.isEmpty()) {
            last = null
            lastVerifiedExit = null
            signal.value = null
        }
    }

    @Synchronized fun snapshot(): List<Point> {
        trim(clock())
        return points.toList()
    }

    @Synchronized fun clear() {
        points.clear()
        last = null
        lastVerifiedExit = null
        signal.value = null
    }

    companion object {
        const val HISTORY_MS = 30 * 60_000L
        const val LIMIT = 1_800
        const val MAX_MS = 6_000L
        private const val MIN_MS = 250L
        private val stopped = setOf(VpnStatus.OFF, VpnStatus.STOPPING, VpnStatus.STOP_FAILED, VpnStatus.FAILED,
            VpnStatus.STARTING, VpnStatus.RECONNECTING)
    }
}
