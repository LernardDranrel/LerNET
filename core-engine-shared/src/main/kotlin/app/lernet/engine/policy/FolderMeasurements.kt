package app.lernet.engine.policy

import app.lernet.config.model.FolderConnection
import app.lernet.config.model.MemberMeasurement
import app.lernet.config.model.MemberOrder
import app.lernet.config.model.NormalizedOutbound
import java.security.MessageDigest

/** The same inputs drive the folder preview, startup choice and order of reserve checks. */
data class FolderReadings(
    val paths: Map<String, MemberMeasurement> = emptyMap(),
    val servers: Map<String, BackupHealth> = emptyMap(),
    val resting: Set<String> = emptySet(),
) {
    fun order(policy: FolderConnection, ids: List<String>, previous: String? = null, nowMs: Long): List<String> {
        // With the ordinary order, a recent TCP check can bring a backup forward for verification.
        // It cannot supply an HTTPS latency, a success streak, or override a country restriction.
        val available = if (previous == null) ids else ids.filterNot(resting::contains)
        val queue = if (previous != null && policy.order == MemberOrder.IN_ORDER) {
            BackupHealth.order(available, servers, nowMs)
        } else {
            available
        }
        return policy.ranked(queue, previous, paths, nowMs)
    }

    fun remap(keys: Map<String, String>): FolderReadings = FolderReadings(
        paths.mapNotNull { (id, value) -> keys[id]?.let { it to value } }.toMap(),
        servers.mapNotNull { (id, value) -> keys[id]?.let { it to value } }.toMap(),
        resting.mapNotNull(keys::get).toSet(),
    )
}

/** Short-lived observations. A late check cannot repopulate the new network, or supersede a newer check. */
class FolderMeasurements {
    class Ticket internal constructor(
        internal val id: String,
        internal val revision: String,
        internal val generation: Long,
        internal val sequence: Long,
    )
    private class Entry<T>(val ticket: Ticket, val sample: T)
    private val paths = mutableMapOf<String, Entry<MemberMeasurement>>()
    private val servers = mutableMapOf<String, Entry<BackupHealth>>()
    private var sequence = 0L

    @Volatile var generation = 0L
        private set

    @Synchronized fun begin(id: String, outbound: NormalizedOutbound): Ticket =
        Ticket(id, revision(outbound), generation, ++sequence)

    @Synchronized fun path(ticket: Ticket, latencyMs: Long?, nowMs: Long): Boolean {
        val prior = paths[ticket.id]
        if (ticket.generation != generation || (prior?.ticket?.sequence ?: 0) >= ticket.sequence) return false
        val last = prior?.takeIf { it.ticket.revision == ticket.revision }?.sample?.takeIf { it.freshAt(nowMs) }
        val count = if (latencyMs == null) 0 else (last?.consecutiveSuccesses ?: 0) + 1
        paths[ticket.id] = Entry(ticket, MemberMeasurement(nowMs, latencyMs?.coerceAtLeast(1L), count))
        return true
    }

    @Synchronized fun server(ticket: Ticket, check: BackupHealth) {
        if (ticket.generation == generation && (servers[ticket.id]?.ticket?.sequence ?: 0) < ticket.sequence) {
            servers[ticket.id] = Entry(ticket, check)
        }
    }

    @Synchronized fun clear() {
        generation++
        paths.clear()
        servers.clear()
    }

    @Synchronized fun observedIds(): Set<String> = paths.keys + servers.keys

    /** Only compare revisions for exits with a measurement. Large subscriptions remain cheap to open. */
    @Synchronized fun read(nowMs: Long, resolve: (String) -> NormalizedOutbound?): FolderReadings {
        paths.entries.removeAll { !it.value.sample.freshAt(nowMs) }
        servers.entries.removeAll { !it.value.sample.freshAt(nowMs) }
        val tokens = (paths.keys + servers.keys).associateWith { id -> resolve(id)?.let(::revision) }
        return FolderReadings(
            paths.filterValues { tokens[it.ticket.id] == it.ticket.revision }.mapValues { it.value.sample },
            servers.filterValues { tokens[it.ticket.id] == it.ticket.revision }.mapValues { it.value.sample },
        )
    }

    companion object {
        private fun revision(outbound: NormalizedOutbound): String =
            MessageDigest.getInstance("SHA-256").digest((outbound.id + '\u0000' + outbound.singBoxJson).toByteArray())
                .toString(Charsets.ISO_8859_1)
    }
}
