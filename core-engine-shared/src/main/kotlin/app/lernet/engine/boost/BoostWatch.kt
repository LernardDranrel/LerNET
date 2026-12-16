package app.lernet.engine.boost

/** The presence of a minute is evidence of a poll. An empty minute is not a failed HTTPS check. */
enum class BoostMark { OBSERVED, INTERRUPTED, OVERLOAD, TRUNCATED }

data class BoostMinute(
    val folderId: String,
    val network: BoostNetwork,
    val startMs: Long,
    val marks: Set<BoostMark>,
) {
    override fun toString() = "BoostMinute($startMs, $marks)"
}

/** One emission for both layers. An inspected bar cannot mix two different snapshots. */
data class BoostHistory(val periods: List<BoostPeriod> = emptyList(), val minutes: List<BoostMinute> = emptyList()) {
    val hasHistory: Boolean get() = periods.isNotEmpty() || minutes.isNotEmpty()

    /** Prefer the latest connections over a more recent period with only idle observations. */
    fun initialRange(folder: String, network: String?, now: Long): BoostRange {
        val day = BoostRange.DAY.startAt(now)..now
        fun applies(id: String, source: BoostNetwork, at: Long) =
            id == folder && (network == null || network == source.id) && at in day

        val last = periods.asSequence()
            .filter { applies(it.folderId, it.network, it.startMs) && it.counts.evaluated > 0 }
            .maxOfOrNull { it.startMs }
            ?: minutes.asSequence()
                .filter { applies(it.folderId, it.network, it.startMs) }
                .maxOfOrNull { it.startMs }
            ?: return BoostRange.HOUR
        return if (last < BoostRange.HOUR.startAt(now)) BoostRange.DAY else BoostRange.HOUR
    }

    fun recent(folder: String, now: Long): BoostHistory {
        val window = BoostRange.DAY.startAt(now)..now
        return BoostHistory(
            periods.filter { it.folderId == folder && it.startMs in window },
            minutes.filter { it.folderId == folder && it.startMs in window },
        )
    }

    override fun toString() = "BoostHistory(${periods.size}, ${minutes.size})"
}

/** In-memory minute markers. No profile, host, flow identifier or byte count is needed. */
internal class BoostWatch {
    private data class Key(val folder: String, val networkId: String, val at: Long)
    private val slots = linkedMapOf<Key, BoostMinute>()

    fun snapshot() = slots.values.toList()

    fun mark(folder: String, network: BoostNetwork, at: Long, reason: BoostMark): Boolean {
        val start = at - at.mod(BoostTrafficHistory.PERIOD_MS)
        val key = Key(folder, network.id, start)
        val existing = slots[key]
        if (existing != null && reason in existing.marks) return false
        slots[key] = BoostMinute(folder, network, start, existing?.marks.orEmpty() + reason)
        while (slots.size > MAX_MINUTES) slots.remove(slots.keys.first())
        return true
    }

    fun clear(folder: String) {
        slots.keys.removeAll { it.folder == folder }
    }

    fun prune(now: Long): Boolean {
        val window = BoostRange.DAY.startAt(now)..now
        return slots.keys.removeAll { it.at !in window }
    }

    private companion object {
        const val MAX_MINUTES = 8_192
    }
}
