package app.lernet.engine

data class SampledRate(
    val uplinkBps: Long,
    val downlinkBps: Long,
)

/**
 * When the native rate is unavailable, derive it from two adjacent counter readings.
 * A frozen counter contributes no progress.
 */
class RateSampler {
    private var previousUp: Long = 0L
    private var previousDown: Long = 0L
    private var previousAtMs: Long = 0L
    private var primed: Boolean = false

    fun reset() {
        previousUp = 0L
        previousDown = 0L
        previousAtMs = 0L
        primed = false
    }

    fun sample(
        reportedUpBps: Long,
        reportedDownBps: Long,
        uplinkTotal: Long,
        downlinkTotal: Long,
        nowMs: Long,
    ): SampledRate {
        if (uplinkTotal < 0 || downlinkTotal < 0) {
            reset()
            return SampledRate(0, 0)
        }
        val up = direction(reportedUpBps, uplinkTotal, previousUp, nowMs)
        val down = direction(reportedDownBps, downlinkTotal, previousDown, nowMs)
        previousUp = uplinkTotal
        previousDown = downlinkTotal
        previousAtMs = nowMs
        primed = true
        return SampledRate(uplinkBps = up, downlinkBps = down)
    }

    private fun direction(reported: Long, total: Long, previous: Long, nowMs: Long): Long {
        if (reported > 0L) return reported
        val elapsed = nowMs - previousAtMs
        val delta = total - previous
        if (!primed || delta <= 0L || elapsed !in 1L..app.lernet.engine.policy.SessionTrail.MAX_MS) return 0L
        return (delta.toDouble() * MILLIS_PER_SECOND / elapsed).toLong().coerceAtLeast(1L)
    }

    private companion object {
        const val MILLIS_PER_SECOND = 1_000L
    }
}
