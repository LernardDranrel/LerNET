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
    override fun toString() = "BoostTraffic"

    /** Unclassified platform input. Excluded endpoints must never enter the traffic window or a log. */
    class Route(
        val host: String,
        val port: Int,
        val network: String?,
        val inbound: String,
        val outbound: String?,
    ) {
        override fun toString() = "BoostTraffic.Route"
    }

    companion object {
        fun userHttps(
            id: String,
            route: Route,
            startedAt: Long,
            closedAt: Long?,
            sent: Long,
            received: Long,
            omissions: BoostOmissions? = null,
        ): BoostTraffic? {
            val inbound = route.inbound
            if (id.isBlank() || inbound != LocalListeners.USER_TUN_TAG && inbound != LocalListeners.USER_PROXY_TAG) return null
            val reason = when {
                route.port !in 1..65535 -> BoostExclusion.INCOMPLETE
                route.port != 443 -> BoostExclusion.OTHER_PORT
                route.network.equals("udp", ignoreCase = true) -> BoostExclusion.UDP_443
                !route.network.equals("tcp", ignoreCase = true) -> BoostExclusion.INCOMPLETE
                route.outbound.isNullOrBlank() -> BoostExclusion.UNKNOWN_EXIT
                else -> return BoostTraffic(id, route.host, route.outbound, startedAt, closedAt, sent, received)
            }
            omissions?.record(reason, startedAt)
            return null
        }
    }
}

internal const val BOOST_OBSERVATION_MS = 90_000L

enum class BoostExclusion { UDP_443, OTHER_PORT, UNKNOWN_EXIT, INCOMPLETE, SHORT_LIVED, NO_REQUEST }

/** One timestamp per reason. An excluded flow never contributes a host, identifier, byte count or probe. */
class BoostOmissions(private val capturedAt: Long) {
    internal val latest = mutableMapOf<BoostExclusion, Long>()
    internal fun record(reason: BoostExclusion, startedAt: Long) {
        if (startedAt in (capturedAt - BOOST_OBSERVATION_MS)..capturedAt) {
            latest[reason] = maxOf(startedAt, latest[reason] ?: Long.MIN_VALUE)
        }
    }
}

/** In-memory evidence for this observation period. Never persist ordinary browsing destinations. */
data class BoostTrafficCounts(val evaluated: Long = 0, val replied: Long = 0) {
    val unanswered: Long get() = evaluated - replied
    operator fun plus(other: BoostTrafficCounts) = BoostTrafficCounts(evaluated + other.evaluated, replied + other.replied)
}

/** Only aggregate reasons are exposed. A missing domain must never turn into a synthetic probe. */
data class BoostCoverage(
    val waiting: Int = 0,
    val noDomain: Int = 0,
    val otherPath: Int = 0,
    val lastEvaluatedAt: Long? = null,
    val saturated: Boolean = false,
    val feed: BoostFeedState = BoostFeedState.LIVE,
    val interrupted: Boolean = false,
    val exclusions: Set<BoostExclusion> = emptySet(),
    val earlierOverflow: Boolean = false,
)

/** One short-lived sequence per domain and exit. It never leaves this detector. */
private class RecentReplies {
    private var newest: Long? = null
    private var preceding: Long? = null
    private var lastMiss: Long? = null
    private var pendingMiss: Long? = null

    /** Both replies must be newer than the last silence. The caller also sets a per-check lower bound. */
    fun pair(): Long? = preceding?.takeIf { it > (lastMiss ?: Long.MIN_VALUE) }

    fun expired(oldest: Long): Boolean {
        pendingMiss = pendingMiss?.takeIf { it >= oldest }
        preceding = preceding?.takeIf { it >= oldest }
        return maxOf(newest ?: Long.MIN_VALUE, lastMiss ?: Long.MIN_VALUE) < oldest
    }

    /** A late answer from an older socket cannot clear a later, unrelated suspicion. */
    fun answered(at: Long): Boolean {
        val latest = newest
        if (latest == null || at >= latest) {
            preceding = latest
            newest = at
        } else if (at > (preceding ?: Long.MIN_VALUE)) {
            preceding = at
        }
        pendingMiss = pendingMiss?.takeIf { it > at }
        return at >= (lastMiss ?: Long.MIN_VALUE)
    }

    fun unanswered(at: Long): Boolean {
        if ((newest ?: Long.MIN_VALUE) > at) return false
        lastMiss = maxOf(at, lastMiss ?: Long.MIN_VALUE)
        val repeated = pendingMiss != null
        pendingMiss = if (repeated) null else at
        return repeated
    }
}

/** Counts separate attempts, not repeated samples of a single stalled connection. */
internal class BoostTrafficFailures(
    private val since: Long,
    initialFeed: BoostFeedState = BoostFeedState.LIVE,
    private val counted: (String, Long, Boolean) -> BoostLateReply? = { _, _, _ -> null },
) {
    private class Verdict(
        val startedAt: Long,
        val replied: Boolean,
        val path: Path,
        val late: BoostLateReply?,
        var hidden: Boolean,
    )
    private data class Path(val domain: String, val outbound: String) {
        override fun toString() = "BoostPath"
    }

    private val seen = LinkedHashMap<String, Verdict>()
    private val recent = LinkedHashMap<Path, RecentReplies>()
    private var hiddenBefore = Long.MIN_VALUE
    var counts = BoostTrafficCounts()
        private set
    private var interruption = 0L
    var coverage = BoostCoverage(feed = initialFeed)
        private set
    var gapAtPoll = false
        private set

    fun replyingSince(domain: String, outbound: String): Long? =
        if (coverage.feed == BoostFeedState.LIVE && !coverage.saturated) recent[Path(domain, outbound)]?.pair() else null

    /** Hiding rows does not discard the ids used to reject duplicate events or correct a late reply. */
    @Synchronized fun hideObservations(at: Long) {
        hiddenBefore = at
        seen.values.forEach { it.hidden = true }
    }

    /** No second traffic log. Group a short copy only when the owner opens the view. */
    fun inspect(at: Long, exits: Map<String, BoostRevision>): BoostRecentTraffic? {
        val (visible, status) = synchronized(this) {
            if (coverage.feed != BoostFeedState.LIVE) return null
            val window = maxOf(hiddenBefore, since, at - BOOST_OBSERVATION_MS)..at
            seen.values.filter { !it.hidden && it.startedAt in window } to coverage
        }
        val hosts = mutableMapOf<Pair<String, BoostRevision>, BoostVisitedHost>()
        for (verdict in visible) {
            val exit = exits[verdict.path.outbound] ?: continue
            val key = verdict.path.domain to exit
            val previous = hosts[key]
            val count = BoostTrafficCounts(1, if (verdict.replied) 1 else 0)
            hosts[key] = BoostVisitedHost(
                key.first, exit, maxOf(previous?.latestMs ?: Long.MIN_VALUE, verdict.startedAt),
                previous?.counts?.plus(count) ?: count
            )
        }
        val rows = hosts.values.sortedByDescending { it.latestMs }
        return BoostRecentTraffic(at, rows, status.saturated || status.earlierOverflow || status.interrupted)
    }

    @Synchronized fun detect(sample: BoostTrafficSample, now: Long, currentExit: (String, String) -> Boolean): Set<String> {
        gapAtPoll = sample.state == BoostFeedState.RESTORING ||
            sample.interruption != interruption &&
            sample.resumedAt?.let { it in since..now } == true
        if (sample.interruption != interruption) {
            // Keep counted ids for late replies, but never combine observations across a gap.
            recent.clear()
            interruption = sample.interruption
        }
        val oldest = maxOf(since, now - BOOST_OBSERVATION_MS)
        seen.entries.removeIf { it.value.startedAt < oldest }
        val interrupted = sample.state == BoostFeedState.RESTORING || sample.resumedAt?.let { it >= since } == true
        if (sample.state != BoostFeedState.LIVE) {
            recent.clear()
            coverage = BoostCoverage(
                lastEvaluatedAt = coverage.lastEvaluatedAt, feed = sample.state, interrupted = interrupted,
                earlierOverflow = coverage.earlierOverflow || coverage.saturated,
            )
            return emptySet()
        }
        recent.entries.removeIf { it.value.expired(oldest) }
        val pass = ObservationPass(sample, oldest, now, currentExit)
        sample.rows.sortedBy { it.startedAt }.forEach(pass::observe)
        coverage = pass.summary(interrupted)
        return pass.ready.mapTo(linkedSetOf()) { it.domain }
    }

    private inner class ObservationPass(
        private val sample: BoostTrafficSample,
        private val oldest: Long,
        private val now: Long,
        private val currentExit: (String, String) -> Boolean,
    ) {
        val ready = linkedSetOf<Path>()
        private val fresh = maxOf(oldest, sample.resumedAt ?: oldest)
        private val exclusions = sample.omissions.filterValues { it in fresh..now }.keys.toMutableSet()
        private val through = sample.confirmedThrough?.coerceAtMost(now) ?: now
        private var waiting = 0
        private var unknown = 0
        private var other = 0
        private var limited = sample.limited
        private var last = coverage.lastEvaluatedAt

        fun summary(interrupted: Boolean) = BoostCoverage(
            waiting, unknown, other, last, limited, sample.state, interrupted, exclusions,
            earlierOverflow = coverage.earlierOverflow || coverage.saturated,
        )

        fun observe(flow: BoostTraffic) {
            val replied = flow.receivedBytes > 0
            if (flow.id.isBlank() || flow.startedAt !in oldest..now || (!replied && flow.startedAt < fresh)) return
            val known = seen[flow.id]
            if (known != null && (known.replied || !replied || known.startedAt != flow.startedAt)) return
            val path = eligiblePath(flow, known) ?: return
            if (!replied && !silent(flow)) return
            record(flow, path, known, replied)
            if (flow.startedAt >= fresh && (known == null || currentExit(path.domain, path.outbound))) {
                trackReplies(path, flow.startedAt, replied)
            }
        }

        private fun record(flow: BoostTraffic, path: Path, known: Verdict?, replied: Boolean) {
            val hidden = known?.hidden == true || flow.startedAt < hiddenBefore
            val late = when {
                hidden -> null
                known == null -> counted(flow.outbound, flow.startedAt, replied)
                else -> {
                    known.late?.confirm()
                    null
                }
            }
            seen[flow.id] = Verdict(flow.startedAt, replied, path, late, hidden)
            last = now
            counts = BoostTrafficCounts(
                counts.evaluated + if (known == null) 1 else 0,
                counts.replied + if (replied) 1 else 0,
            )
        }

        private fun trackReplies(path: Path, startedAt: Long, replied: Boolean) {
            val sequence = recent.getOrPut(path, ::RecentReplies)
            if (replied) {
                if (sequence.answered(startedAt)) ready.remove(path)
            } else if (sequence.unanswered(startedAt)) {
                ready += path
            }
        }

        private fun eligiblePath(flow: BoostTraffic, known: Verdict?): Path? {
            val domain = BoostService.observedDomain(flow.domain)
            return when {
                known == null && seen.size >= MAX_SEEN -> {
                    limited = true
                    null
                }
                domain == null -> {
                    unknown++
                    null
                }
                known != null -> known.path.takeIf { it.outbound == flow.outbound && it.domain == domain }
                currentExit(domain, flow.outbound) -> Path(domain, flow.outbound)
                else -> {
                    other++
                    null
                }
            }
        }

        private fun silent(flow: BoostTraffic): Boolean = when {
            flow.sentBytes <= 0 -> {
                exclusions += BoostExclusion.NO_REQUEST
                false
            }
            (flow.closedAt ?: through) - flow.startedAt >= SILENCE_MS -> true
            else -> {
                if (flow.closedAt == null) waiting++ else exclusions += BoostExclusion.SHORT_LIVED
                false
            }
        }
    }

    private companion object {
        const val SILENCE_MS = 4_000L
        const val MAX_SEEN = 4_096
    }
}
