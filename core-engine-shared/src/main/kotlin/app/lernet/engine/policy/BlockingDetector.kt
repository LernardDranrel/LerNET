package app.lernet.engine.policy

/** One connection as the core reports it; only connections through the VPN exit matter. */
data class FlowSample(
    val id: String,
    val proxied: Boolean,
    val uplink: Long,
    val downlink: Long,
    val open: Boolean = true,
    val startedAt: Long = 0L,
)

enum class BlockingSign {
    /** A connection received ~16 KB and then nothing more, while we kept sending. */
    FROZEN_AFTER_16KB,

    /** The network cut the server connection right after our first TLS message. */
    RESET_AFTER_HELLO,
}

/**
 * Passive block detector. It only watches ordinary traffic and core log lines: no test file on
 * the server, no extra requests. Two known filter patterns:
 *
 * - "freeze after ~16 KB": a connection gets 8–32 KB of replies, then not one byte more for
 *   [stallMs], although our side keeps sending. One such connection proves nothing (a server can
 *   be slow); [flowsToFlag] different connections inside [windowMs] are a pattern.
 * - "reset right after the first TLS message": the core reports a TLS/Reality handshake that
 *   ended with a reset or EOF. [resetsToFlag] of them inside [windowMs].
 *
 * A dead server looks different (timeouts, refused connections, no bytes at all), so it does
 * not trigger either sign. Pure logic on a caller clock, shared by Android and Windows.
 */
class BlockingDetector(
    private val stallMs: Long = 10_000L,
    private val band: LongRange = 8_000L..32_000L,
    private val flowsToFlag: Int = 2,
    private val resetsToFlag: Int = 3,
    private val windowMs: Long = 60_000L,
) {
    private class Flow(val startedAt: Long, var down: Long, var up: Long) {
        var waitingSince: Long? = null
        var flagged = false
    }

    private val flows = HashMap<String, Flow>()
    private val frozenAt = ArrayDeque<Long>()
    private val resetAt = ArrayDeque<Long>()
    private var incidentAt: Long? = null

    /** Feeds the current connection list. Returns at most one sign per continuous incident. */
    fun onFlows(nowMs: Long, rows: List<FlowSample>, complete: Boolean = true): BlockingSign? {
        if (complete) {
            val alive = rows.mapTo(HashSet()) { it.id }
            flows.keys.retainAll(alive)
        }
        var found = false
        // Always consume the full batch so later sockets retain their baselines after the first incident.
        for (row in rows) {
            if (newlyFrozen(row, nowMs) && record(frozenAt, nowMs, flowsToFlag)) found = true
        }
        return if (found) BlockingSign.FROZEN_AFTER_16KB else null
    }

    private fun newlyFrozen(row: FlowSample, nowMs: Long): Boolean {
        if (!row.proxied || !row.open) {
            flows.remove(row.id)
            return false
        }
        val flow = flows[row.id]
        if (flow == null || row.startedAt > 0L && flow.startedAt != row.startedAt) {
            if (flow != null || flows.size < MAX_TRACKED) flows[row.id] = Flow(row.startedAt, row.downlink, row.uplink)
            return false
        }
        return flow.recordSample(row, nowMs)
    }

    private fun Flow.recordSample(row: FlowSample, nowMs: Long): Boolean {
        // Idle time belongs to the previous, answered request. A new wait can start only
        // when additional upload is actually observed. A reset is a new baseline too.
        if (row.downlink != down || row.uplink < up) {
            waitingSince = null
        } else if (row.uplink > up && waitingSince == null && row.downlink in band) {
            waitingSince = nowMs
        }
        down = row.downlink
        up = row.uplink
        val since = waitingSince ?: return false
        if (flagged || nowMs - since < stallMs) return false
        flagged = true
        return true
    }

    /** Feeds one core log line. */
    fun onLogLine(nowMs: Long, line: String): BlockingSign? = if (isHandshakeReset(line) && record(resetAt, nowMs, resetsToFlag)) {
        BlockingSign.RESET_AFTER_HELLO
    } else {
        null
    }

    /** Never count a gap in connection observations as an interval of proven stalling. */
    fun interruptFlows() {
        flows.clear()
        frozenAt.clear()
    }

    /** New config or new network: forget everything. */
    fun reset() {
        interruptFlows()
        resetAt.clear()
        incidentAt = null
    }

    /** A burst occupies at most the threshold number of timestamps. After a quiet window,
     * a new burst must be able to request its own independent check on the same connection. */
    private fun record(events: ArrayDeque<Long>, nowMs: Long, threshold: Int): Boolean {
        val last = incidentAt
        if (last != null && nowMs - last in 0L..windowMs) {
            incidentAt = nowMs
            return false
        }
        incidentAt = null
        while (events.isNotEmpty() && nowMs - events.first() !in 0L..windowMs) events.removeFirst()
        events.addLast(nowMs)
        if (events.size < threshold) return false
        incidentAt = nowMs
        frozenAt.clear()
        resetAt.clear()
        return true
    }

    companion object {
        private const val MAX_TRACKED = 4_096

        internal fun isHandshakeReset(line: String): Boolean {
            val text = line.lowercase()
            if ("handshake" !in text && "reality" !in text) return false
            return "connection reset" in text ||
                "reset by peer" in text ||
                "forcibly closed" in text ||
                text.trimEnd().endsWith(": eof") ||
                "unexpected eof" in text
        }

        /** Honest, region-neutral text for the user. */
        fun message(sign: BlockingSign): String = when (sign) {
            BlockingSign.FROZEN_AFTER_16KB ->
                "Несколько соединений получили по 8–32 КБ и перестали отвечать на новые запросы. " +
                    "Возможны перегрузка или фильтрация. Проверьте путь через VPN."
            BlockingSign.RESET_AFTER_HELLO ->
                "Повторяются обрывы в начале защищённого соединения (TLS). " +
                    "Причина может быть в сервере, сети или фильтрации. Проверьте путь через VPN."
        }
    }
}
