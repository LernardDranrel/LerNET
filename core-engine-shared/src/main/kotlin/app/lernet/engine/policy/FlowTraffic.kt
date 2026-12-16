package app.lernet.engine.policy

data class FlowCounters(
    val id: String,
    val startedAtMs: Long?,
    val observedAtMs: Long?,
    val uploadedBytes: Long,
    val downloadedBytes: Long,
)

data class FlowTrafficRate(val upload: Long, val download: Long) {
    companion object {
        fun total(values: List<FlowTrafficRate>): FlowTrafficRate? {
            if (values.isEmpty()) return null
            fun add(before: Long, delta: Long) = before + delta.coerceIn(0L, Long.MAX_VALUE - before)
            return FlowTrafficRate(
                values.fold(0L) { total, rate -> add(total, rate.upload) },
                values.fold(0L) { total, rate -> add(total, rate.download) },
            )
        }
    }
}

/** UI clocks do not create bandwidth evidence: rates require two confirmed counter snapshots. */
class FlowTrafficSampler {
    private val previous = mutableMapOf<String, FlowCounters>()
    private val rates = mutableMapOf<String, FlowTrafficRate>()

    fun update(flows: List<FlowCounters>): Map<String, FlowTrafficRate> {
        val ids = flows.groupingBy { it.id }.eachCount()
        previous.keys.retainAll(ids.keys)
        rates.keys.retainAll(ids.keys)
        flows.forEach { point ->
            val id = point.id
            if (id.isBlank() || ids[id] != 1 || !point.usable()) {
                previous.remove(id)
                rates.remove(id)
            } else {
                measure(point)
            }
        }
        return rates.toMap()
    }

    private fun FlowCounters.usable(): Boolean {
        val start = startedAtMs ?: return false
        val stamp = observedAtMs ?: return false
        return start > 0 && stamp >= start && uploadedBytes >= 0 && downloadedBytes >= 0
    }

    private fun measure(point: FlowCounters) {
        val id = point.id
        val stamp = requireNotNull(point.observedAtMs)
        val before = previous[id]
        // A recomposition can reuse an identical snapshot. Equal timestamps with
        // different counters have no measurable duration and must lose the old rate.
        if (point == before) return
        val elapsed = before?.observedAtMs?.let { stamp - it } ?: 0L
        if (elapsed < 0) previous.remove(id) else previous[id] = point
        val sameLifetime = before?.startedAtMs == point.startedAtMs && elapsed in 1L..SessionTrail.MAX_MS
        if (!sameLifetime ||
            before == null ||
            point.uploadedBytes < before.uploadedBytes ||
            point.downloadedBytes < before.downloadedBytes
        ) {
            rates.remove(id)
            return
        }
        rates[id] = FlowTrafficRate(
            ((point.uploadedBytes - before.uploadedBytes).toDouble() * 1000 / elapsed).toLong(),
            ((point.downloadedBytes - before.downloadedBytes).toDouble() * 1000 / elapsed).toLong(),
        )
    }
}
