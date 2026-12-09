package app.lernet.engine.boost

import app.lernet.config.model.BoostService
import app.lernet.engine.compile.LocalListeners

/** Transport metadata for a user connection already classified as TCP/443 by the platform. */
data class BoostTraffic(
    val id: String,
    val domain: String,
    val outbound: String,
    val startedAt: Long,
    val closedAt: Long?,
    val sentBytes: Long,
    val receivedBytes: Long,
) {
    companion object {
        fun userHttps(
            id: String, host: String, port: Int, network: String?, inbound: String, outbound: String,
            startedAt: Long, closedAt: Long?, sent: Long, received: Long,
        ): BoostTraffic? {
            if (port != 443 || network != "tcp" || (inbound != LocalListeners.USER_TUN_TAG && inbound != LocalListeners.USER_PROXY_TAG)) {
                return null
            }
            return BoostTraffic(id, host, outbound, startedAt, closedAt, sent, received)
        }
    }
}

/** Counts separate attempts, not repeated samples of a single stalled connection. */
internal class BoostTrafficFailures(private val since: Long) {
    private data class Verdict(val startedAt: Long, val replied: Boolean)
    private val seen = LinkedHashMap<String, Verdict>()
    private val misses = LinkedHashMap<String, Long>()

    fun detect(traffic: List<BoostTraffic>, now: Long, currentExit: (String, String) -> Boolean): Set<String> {
        val oldest = maxOf(since, now - WINDOW_MS)
        seen.entries.removeIf { it.value.startedAt < oldest }
        misses.entries.removeIf { it.value < now - WINDOW_MS }
        val ready = linkedSetOf<String>()
        traffic.sortedBy { it.startedAt }.forEach { flow ->
            if (flow.id.isBlank() || flow.startedAt !in oldest..now) return@forEach
            val known = seen[flow.id]
            val replied = flow.receivedBytes > 0
            if (known?.replied == true || (known != null && !replied) || (known == null && seen.size >= MAX_SEEN)) {
                return@forEach
            }
            if (!replied && (flow.sentBytes <= 0 || (flow.closedAt ?: now) - flow.startedAt < SILENCE_MS)) return@forEach
            val domain = BoostService.observedDomain(flow.domain) ?: return@forEach
            if (!currentExit(domain, flow.outbound)) return@forEach
            seen[flow.id] = Verdict(flow.startedAt, replied)
            if (replied) {
                misses.remove(domain)
                ready.remove(domain)
            } else if (misses.remove(domain) == null) {
                misses[domain] = now
            } else {
                ready += domain
            }
        }
        return ready
    }

    private companion object {
        const val SILENCE_MS = 4_000L
        const val WINDOW_MS = 90_000L
        const val MAX_SEEN = 4_096
    }
}
