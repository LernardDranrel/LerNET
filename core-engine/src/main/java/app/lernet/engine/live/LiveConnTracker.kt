package app.lernet.engine.live

/**
 * Keeps the last full row of every open connection so byte updates can be turned into rows.
 *
 * The core sends a full connection only when it opens and when it closes; in between it sends
 * UPDATE events with the id and the byte deltas alone. Without this tracker those updates were
 * dropped, so the block detector and the reply counter never saw a connection that stalled
 * half-way (it looked like 0 bytes until it closed).
 */
class LiveConnTracker(private val maxTracked: Int = MAX_TRACKED) {
    private val rows = LinkedHashMap<String, LiveConn>()

    fun reset() {
        rows.clear()
    }

    /** A full row (NEW, or CLOSED with data): remembered while open, forgotten when [closed]. */
    fun onRow(row: LiveConn, closed: Boolean): LiveConn {
        val ended = closed || row.closedAt != null
        val next = row.copy(status = LiveConnStatus.of(ended, row.uplink, row.downlink))
        if (ended) {
            rows.remove(row.id)
        } else {
            rows[row.id] = next
            if (rows.size > maxTracked) rows.remove(rows.keys.first())
        }
        return next
    }

    /** UPDATE without a row: the known row plus the deltas; null for a connection never seen in full. */
    fun onUpdate(id: String, uplinkDelta: Long, downlinkDelta: Long): LiveConn? {
        val known = rows[id] ?: return null
        fun add(base: Long, delta: Long): Long {
            val knownBytes = base.coerceAtLeast(0L)
            return knownBytes + delta.coerceIn(0L, Long.MAX_VALUE - knownBytes)
        }
        val uplink = add(known.uplink, uplinkDelta)
        val downlink = add(known.downlink, downlinkDelta)
        val next = known.copy(uplink = uplink, downlink = downlink)
        rows[id] = next
        return next
    }

    /** CLOSED without a row: the known row marked closed; null for a connection never seen in full. */
    fun onClosed(id: String, closedAt: Long? = null): LiveConn? {
        val known = rows.remove(id) ?: return null
        val status = LiveConnStatus.of(true, known.uplink, known.downlink)
        return known.copy(status = status, closedAt = closedAt)
    }

    companion object {
        const val MAX_TRACKED = 2_048
    }
}
