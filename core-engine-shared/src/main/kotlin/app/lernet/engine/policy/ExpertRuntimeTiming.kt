package app.lernet.engine.policy

import kotlin.random.Random

/** Monotonic time controls deadlines. Wall time is attached only to evidence shown to the user. */
class ExpertRuntimeTiming(
    val clockMs: () -> Long = { System.nanoTime() / 1_000_000 },
    val probeSchedule: ExpertProbeSchedule? = null,
    val nextProbeIntervalMs: (() -> Long)? = null,
    /** Pause before an unavailable exit is looked at again; argument is the folder cooldown. */
    val nextRecheckMs: (Long) -> Long = { atLeast -> RecheckJitter.nextMs(atLeastMs = atLeast) },
    val maintenanceIntervalMs: Long? = 1_000,
    val wallClockMs: () -> Long = { System.currentTimeMillis() },
) {
    init {
        require(maintenanceIntervalMs == null || maintenanceIntervalMs > 0)
    }

    internal fun probeInterval(schedule: ExpertProbeSchedule): Long {
        val interval = nextProbeIntervalMs?.invoke()
            ?: Random.nextLong(schedule.minimumIntervalMs, schedule.maximumIntervalMs + 1)
        return interval.coerceIn(schedule.minimumIntervalMs, schedule.maximumIntervalMs)
    }
}
