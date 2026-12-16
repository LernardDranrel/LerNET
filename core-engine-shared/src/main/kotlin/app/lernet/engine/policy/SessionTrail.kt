package app.lernet.engine.policy

import app.lernet.config.redact.SecretRedactor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Bounded, process-local meter. Only aggregate counters, session state and the safe launch
 * caption enter this buffer. Never attach a request, connection address or credential.
 */
class SessionTrail(private val clock: () -> Long = System::currentTimeMillis) {
    data class Interval(val durationMs: Long, val uploaded: Long, val downloaded: Long)
    enum class Break { NEW_COUNTERS, RESET, PAUSE, UNAVAILABLE, NETWORK }

    /** Capture once per launch. Do not retain, print or look up a replacement for a rejected name. */
    class ExitName private constructor(val text: String) {
        override fun toString() = "ExitName"

        companion object {
            private val controls = Regex("""[\p{Cc}\u061c\u200e\u200f\u202a-\u202e\u2066-\u2069]""")

            fun of(raw: String?): ExitName? {
                val name = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
                val unsafe = name.length > 256 ||
                    "://" in name ||
                    '@' in name ||
                    controls.containsMatchIn(name) ||
                    SecretRedactor.redact(name) != name
                return ExitName(if (unsafe) "Название скрыто" else name)
            }
        }
    }

    data class Point(
        val timeMs: Long,
        val status: VpnStatus,
        val exitId: String?,
        val upBps: Long?,
        val downBps: Long?,
        val changedExit: Boolean,
        val changedState: Boolean,
        val interval: Interval? = null,
        val interruption: Break? = null,
        val counters: Counters? = null,
        val exitName: ExitName? = null,
    )

    /** The totals and the rates on screen must refer to the same core instance and reading. */
    @ConsistentCopyVisibility
    data class Counters internal constructor(val time: Long, val up: Long, val down: Long, val generation: Long?, val exitId: String?)
    private var last: Counters? = null
    private var lastVerifiedExit: String? = null
    private val points = ArrayDeque<Point>()
    private val signal = MutableStateFlow<Point?>(null)
    val latest = signal.asStateFlow()

    /** Use the recording clock for expiry too. Negative age means the clock moved back. */
    fun ageMs(point: Point): Long = clock() - point.timeMs

    @Synchronized
    fun record(
        status: VpnStatus,
        exitId: String?,
        generation: Long? = null,
        up: Long? = null,
        down: Long? = null,
        exitName: ExitName? = null,
    ) {
        val now = clock()
        if (points.lastOrNull()?.let { it.timeMs > now } == true) clear()
        trim(now)
        val previous = points.lastOrNull()
        if (status == VpnStatus.OFF && previous == null) return
        val live = status !in stopped
        val exit = exitId.takeIf { live }
        val switched = status == VpnStatus.ONLINE && exit != null && lastVerifiedExit != null && lastVerifiedExit != exit
        if (status == VpnStatus.OFF || status == VpnStatus.STOPPING) lastVerifiedExit = null
        if (status == VpnStatus.ONLINE && exit != null) lastVerifiedExit = exit
        if (!live || status == VpnStatus.WAITING_NETWORK || last?.exitId != exit) last = null
        val changed = previous?.status != status
        val counters = if (live && status != VpnStatus.WAITING_NETWORK && up != null && down != null && up >= 0 && down >= 0) {
            Counters(now, up, down, generation, exit)
        } else {
            null
        }
        if (counters == null && (up != null || down != null)) {
            if (!changed && previous.exitId == exit && !switched) interruptSample() else last = null
        }
        val before = last
        if (!changed && previous.exitId == exit && !switched && counters == null) return
        if (!changed &&
            !switched &&
            before != null &&
            counters != null &&
            before.generation == generation &&
            now - before.time < MIN_MS &&
            counters.up >= before.up &&
            counters.down >= before.down
        ) {
            return
        }
        if (counters != null) last = counters
        val dt = before?.let { now - it.time } ?: 0L
        val measured = counters != null &&
            before != null &&
            before.generation == generation &&
            dt in MIN_MS..MAX_MS &&
            counters.up >= before.up &&
            counters.down >= before.down
        fun rate(total: Long?, old: Long?): Long? = if (!measured || total == null || old == null) {
            null
        } else if (total == old) {
            0L
        } else {
            ((total - old) * 1000.0 / dt).toLong().coerceAtLeast(1L)
        }
        val interval = if (measured) {
            Interval(dt, counters.up - before.up, counters.down - before.down)
        } else {
            null
        }
        val interruption = when {
            before == null || counters == null || measured -> null
            before.generation != generation -> Break.NEW_COUNTERS
            counters.up < before.up || counters.down < before.down -> Break.RESET
            dt > MAX_MS -> Break.PAUSE
            else -> null
        }
        append(
            Point(
                now, status, exit, rate(up, before?.up), rate(down, before?.down), switched, changed,
                interval, interruption, counters, exitName.takeIf { exit != null }
            )
        )
    }

    private fun append(point: Point) {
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
        val now = clock()
        if (points.lastOrNull()?.let { it.timeMs > now } == true) clear() else trim(now)
        return points.toList()
    }

    /** A failed counter read must not create either a zero reading or a rate across the gap. */
    @Synchronized fun interruptSample(networkChanged: Boolean = false) {
        if (last == null) return
        last = null
        val now = clock()
        if (points.lastOrNull()?.let { it.timeMs > now } == true) return clear()
        trim(now)
        val previous = points.lastOrNull() ?: return
        // A reset or a new generation already opened a gap at this instant. Withdraw
        // the live total without counting the same gap twice or mutating older snapshots.
        if (!networkChanged && previous.timeMs == now && previous.interruption != null) {
            points.removeLast()
            append(previous.copy(counters = null))
            return
        }
        append(
            Point(
                now, previous.status, previous.exitId, null, null, changedExit = false, changedState = false,
                interruption = if (networkChanged) Break.NETWORK else Break.UNAVAILABLE,
                exitName = previous.exitName
            )
        )
    }

    @Synchronized fun clear() {
        points.clear()
        last = null
        lastVerifiedExit = null
        signal.value = null
    }

    companion object {
        /** Exact deltas on complete measured intervals. A partial interval at the left
         * edge is not extrapolated. A measured idle interval is a real zero. */
        fun measured(points: List<Point>): Interval? {
            val start = points.firstOrNull()?.timeMs ?: return null
            var elapsed = 0L
            var up = 0L
            var down = 0L
            var measuredUntil = start
            for (point in points) {
                val value = point.interval ?: continue
                if (value.durationMs !in 1L..MAX_MS || point.timeMs - measuredUntil < value.durationMs) continue
                elapsed += value.durationMs
                up += value.uploaded.coerceIn(0L, Long.MAX_VALUE - up)
                down += value.downloaded.coerceIn(0L, Long.MAX_VALUE - down)
                measuredUntil = point.timeMs
            }
            return if (elapsed == 0L) null else Interval(elapsed, up, down)
        }

        const val HISTORY_MS = 30 * 60_000L
        const val LIMIT = 1_800
        const val MAX_MS = 6_000L
        private const val MIN_MS = 250L
        private val stopped = setOf(
            VpnStatus.OFF, VpnStatus.STOPPING, VpnStatus.STOP_FAILED, VpnStatus.FAILED,
            VpnStatus.STARTING, VpnStatus.RECONNECTING
        )
    }
}
