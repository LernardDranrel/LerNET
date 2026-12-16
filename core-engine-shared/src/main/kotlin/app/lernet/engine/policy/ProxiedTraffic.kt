package app.lernet.engine.policy

/**
 * Monotonic counters of traffic through the VPN exit only, built from connection snapshots
 * (connections come and go, so plain sums would jump back). Direct traffic never counts: sites
 * the rules send past the tunnel say nothing about the tunnel.
 */
class ProxiedTraffic {
    private class Counters(val start: Long, var sent: Long = 0, var received: Long = 0)
    private val seen = HashMap<String, Counters>()
    private var overflow = false
    private var interrupted = false

    var uplink: Long = 0
        private set

    /** Grows by one for every snapshot in which some proxied connection received new bytes. */
    var replies: Long = 0
        private set

    /** Individual growth events, for the Android connection feed. */
    var receivedUpdates: Long = 0
        private set

    /** The next complete observation will include bytes from an unknown interval. */
    fun interrupt() {
        interrupted = true
    }

    fun observe(rows: List<FlowSample>, complete: Boolean = true, baseline: Boolean = false) {
        if (complete) {
            val alive = rows.mapTo(HashSet()) { it.id }
            seen.keys.retainAll(alive)
        }
        var grew = false
        var omitted = false
        for (row in rows) {
            when (observeRow(row, baseline || interrupted)) {
                Change.RECEIVED -> grew = true
                Change.OMITTED -> omitted = true
                Change.NO_REPLY -> Unit
            }
        }
        if (grew && replies < Long.MAX_VALUE) replies++
        overflow = omitted || !complete && overflow
        if (complete) interrupted = false
    }

    private enum class Change { RECEIVED, OMITTED, NO_REPLY }

    private fun observeRow(row: FlowSample, baseline: Boolean): Change {
        if (!row.proxied) {
            seen.remove(row.id)
            return Change.NO_REPLY
        }
        val previous = seen[row.id]?.takeIf { row.startedAt == 0L || it.start == row.startedAt }
        if (previous == null && row.open && seen.size >= MAX_TRACKED && row.id !in seen) return Change.OMITTED
        // Retain tracked baselines during overload. When space returns, a previously omitted
        // socket may still carry old bytes. Its first reading cannot count as a fresh reply.
        val startHere = baseline || previous == null && overflow
        val last = previous ?: Counters(row.startedAt)
        val change = if (startHere) {
            last.sent = row.uplink.coerceAtLeast(0)
            last.received = row.downlink.coerceAtLeast(0)
            Change.NO_REPLY
        } else {
            accumulate(row, last)
        }
        if (row.open) seen[row.id] = last else seen.remove(row.id)
        return change
    }

    private fun accumulate(row: FlowSample, last: Counters): Change {
        if (row.uplink > last.sent) {
            uplink += (row.uplink - last.sent).coerceAtMost(Long.MAX_VALUE - uplink)
            last.sent = row.uplink
        }
        if (row.downlink <= last.received) return Change.NO_REPLY
        if (receivedUpdates < Long.MAX_VALUE) receivedUpdates++
        last.received = row.downlink
        return Change.RECEIVED
    }

    fun clear() {
        seen.clear()
        overflow = false
        interrupted = false
    }

    private companion object {
        const val MAX_TRACKED = 4_096
    }
}
