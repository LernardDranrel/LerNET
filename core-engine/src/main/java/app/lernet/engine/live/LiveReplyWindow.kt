package app.lernet.engine.live

import app.lernet.engine.policy.TunnelProbeSchedule

/**
 * One view of the bounded live feed. The immediate counts are diagnostic data, not a tunnel verdict.
 * Only continuously observed, still-open streams can contribute to the user-facing delay count.
 */
data class LiveReplyWindow(val active: Int, val unanswered: Int, val delayed: Int)

/** Owned by the controller mutex. No addresses, payloads, wall-clock ages or closed sockets retained. */
internal class LiveReplyTracker {
    private data class Wait(val created: Long, val sent: Long, val since: Long?)

    private val waits = HashMap<String, Wait>()
    private var active = 0

    /** [rows] is the final state of the primary exit after LiveFeed has merged the native deltas. */
    fun observe(rows: List<LiveConn>, now: Long, baseline: Boolean = false): LiveReplyWindow {
        active = 0
        val present = HashSet<String>()
        for (row in rows) {
            if (row.status == LiveConnStatus.OPEN) {
                active++
                if (row.uplink > 0L && row.downlink <= 0L) {
                    present += row.id
                    recordWait(row, now, baseline)
                }
            }
        }
        waits.keys.retainAll(present)
        return reading(now)
    }

    private fun recordWait(row: LiveConn, now: Long, baseline: Boolean) {
        val previous = waits[row.id]?.takeIf { it.created == row.createdAt && row.uplink >= it.sent }
        val since = when {
            // A datagram may legitimately be one-way. No reply is not a timeout.
            baseline || row.transport.equals("udp", ignoreCase = true) -> null
            previous == null -> now
            previous.since != null -> minOf(previous.since, now)
            row.uplink > previous.sent -> now
            else -> null
        }
        waits[row.id] = Wait(row.createdAt, row.uplink, since)
    }

    /** Do not bill time spent before a successful probe, network switch or subscription interruption. */
    fun rebase() {
        for (entry in waits.entries) entry.setValue(entry.value.copy(since = null))
    }

    fun clear() {
        active = 0
        waits.clear()
    }

    fun reading(now: Long) = LiveReplyWindow(
        active, waits.size,
        waits.values.count { row ->
            row.since?.let { now >= it && now - it >= TunnelProbeSchedule.SILENCE_MS } == true
        }
    )
}
