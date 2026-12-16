package app.lernet.engine.boost

import app.lernet.config.model.BoostService
import app.lernet.config.model.DisplayNames
import java.net.URI

/** Index for a local report, independent of routing decisions. A service can keep its
 * name and id when its check address changes. Never merge those measurements. */
class BoostProbeIndex(
    private val folderId: String,
    services: List<BoostService>,
    observations: List<BoostObservation>,
    now: Long,
    traffic: BoostTrafficSources? = null,
) {
    private data class Point(val id: String, val digest: String) {
        val key get() = boostFingerprint("${id.length}:$id$digest")
        override fun toString() = "Point"
    }

    /** Status belongs to an installed service, never just a matching display name or an older URL. */
    class LivePath internal constructor(val status: BoostServiceStatus, val automatic: Boolean)

    private class Current(val key: String, val domains: List<String>)

    class Target internal constructor(
        val key: String,
        val label: String,
        val previous: Boolean,
        internal val samples: List<BoostObservation>,
    ) {
        fun attempts(network: String?): Int = if (network == null) {
            samples.size
        } else {
            samples.count { it.network.id == network }
        }
    }

    val targets: List<Target>
    val networks: List<BoostNetwork>
    val hasSamples: Boolean
    private val sources: Map<String, String>
    val trafficNetworks: List<BoostNetwork>
    private val firstSeen: Map<BoostRevision, Long>
    private val currentPoints: Map<Point, Current>

    init {
        val recent = observations.filter { it.folderId == folderId && it.atMs in (now - BoostJournal.DAY_MS)..now }
            .sortedByDescending { it.atMs }
        hasSamples = recent.isNotEmpty()
        val volume = traffic?.takeIf { it.folder == folderId }
        val events = recent.map { it.network }
        val flow = volume?.networks.orEmpty()
        val all = uniqueNetworkLabels(events + flow)
        val probed = events.mapTo(mutableSetOf()) { it.id }
        val used = flow.mapTo(mutableSetOf()) { it.id }
        networks = all.filter { it.id in probed }
        trafficNetworks = all.filter { it.id in used }
        sources = networks.associate { it.id to it.label }
        firstSeen = buildMap {
            putAll(volume?.firstSeen.orEmpty())
            for (record in recent) {
                val key = record.revision()
                put(key, minOf(get(key) ?: Long.MAX_VALUE, record.atMs))
            }
        }
        val byPoint = recent.groupBy { Point(it.serviceId, it.addressKey) }
        val active = services.associateBy { Point(it.id, boostFingerprint(it.probeUrl)) }
        currentPoints = active.mapValues { (point, service) -> Current(point.key, service.domains) }
        val points = (active.keys + byPoint.keys).toList()
        val names = points.map { point ->
            val known = active[point]?.name
            val automatic = byPoint[point]?.firstOrNull()?.automaticDomain?.let(BoostService::observedDomain)
            val host = if (known == null && automatic == null) {
                runCatching {
                    URI(byPoint[point]?.firstOrNull()?.probeUrl.orEmpty()).host
                }.getOrNull()
                    ?.let(BoostService::observedDomain)
            } else {
                null
            }
            known ?: automatic ?: host?.let { "Прежний · $it" } ?: "Прежний сервис"
        }
        val labels = DisplayNames.distinct(names)
        targets = points.mapIndexed { number, point ->
            val rows = byPoint[point].orEmpty()
            val old = point !in active && rows.none { it.automaticDomain != null }
            Target(point.key, labels[number], old, rows)
        }
    }

    fun livePaths(activity: BoostActivity?, network: String?): Map<String, LivePath> {
        val installed = activity?.installed ?: return emptyMap()
        val source = activity.network ?: return emptyMap()
        val active = activity.folderId == folderId && activity.pauseReason == null && !activity.resetFailed
        if (!active || network != null && network != source.id) return emptyMap()

        return buildMap {
            fun include(service: BoostService, automatic: Boolean) {
                val reference = currentPoints[Point(service.id, boostFingerprint(service.probeUrl))] ?: return
                if (reference.domains != service.domains) return
                val path = activity.services[service.id] ?: return
                put(reference.key, LivePath(path, automatic))
            }
            installed.services.forEach { include(it, false) }
            if (installed.automatic) activity.discovered.forEach { include(it, true) }
        }
    }

    /** Default to evidence, even when the first saved service has never been measured. */
    fun selected(wanted: String?, network: String?): Target? =
        targets.firstOrNull { it.key == wanted }
            ?: targets.firstOrNull { !it.previous && it.attempts(network) > 0 }
            ?: targets.firstOrNull { it.attempts(network) > 0 }
            ?: targets.firstOrNull()

    private fun BoostObservation.revision() = BoostRevision(profileId, fingerprint)

    fun measuredMembers(members: List<Pair<String, String>>): Set<String> {
        val known = members.mapTo(mutableSetOf()) { it.first }
        return firstSeen.keys.mapNotNullTo(mutableSetOf()) { it.profileId.takeIf(known::contains) }
    }

    fun labels(members: List<Pair<String, String>>, active: Map<String, String?>) =
        BoostExitLabels(members.toMap(), active, firstSeen)

    fun table(
        target: Target?,
        network: String?,
        members: List<Pair<String, String>>,
        active: Map<String, String?> = emptyMap(),
    ): BoostProbeTable = read(target?.takeIf { it in targets }, network, labels(members, active), true)

    /** Use exactly the comparison from the opened table. Do not expand an N×M grid of idle profiles. */
    fun services(
        network: String?,
        members: List<Pair<String, String>>,
        active: Map<String, String?> = emptyMap(),
    ): List<BoostServiceReading> {
        val roster = labels(members, active)
        return targets.map { target ->
            val evidence = read(target, network, roster, false)
            BoostServiceReading(target.key, target.label, target.previous, evidence)
        }
    }

    private fun read(
        target: Target?,
        network: String?,
        roster: BoostExitLabels,
        includeEmpty: Boolean,
    ): BoostProbeTable {
        val records = target?.samples.orEmpty()
        val selected = if (network == null) records else records.filter { it.network.id == network }
        val rows = selected.groupBy { it.revision() }
        val measured = rows.keys.groupBy(BoostRevision::profileId)
        val named = roster.current
        val keys = if (includeEmpty) {
            named.keys + records.map { it.profileId }
        } else {
            selected.mapTo(linkedSetOf()) { it.profileId }
        }
        val results = ArrayList<BoostProbeRow>()
        fun detail(reading: BoostObservation, label: String) = BoostProbeDetail(
            label, sources.getValue(reading.network.id), reading.atMs, reading.outcome, reading.delayMs, reading.issue,
        )
        var without = 0
        for (id in keys) {
            val current = roster.active[id]
            val recorded = measured[id].orEmpty()
            val absent = recorded.isEmpty() || current != null && recorded.none { it.fingerprint == current }
            if (includeEmpty && absent && id in named) {
                if (named.size <= 12) {
                    results += BoostProbeRow(named.getValue(id), BoostCounts.of(emptyList()), false)
                } else {
                    without++
                }
            }
            for (exit in recorded.sortedBy(roster::position)) {
                val title = roster.title(exit)
                val comparable = target?.previous == false && roster.comparable(exit)
                val samples = rows.getValue(exit)
                results += BoostProbeRow(title, BoostCounts.of(samples), comparable, detail(samples.first(), title))
            }
        }
        val latest = selected.take(12).map { reading ->
            detail(reading, roster.title(reading.revision()))
        }
        return BoostProbeTable(results, without, latest, selected.asSequence().map { it.network.id }.distinct().take(2).count())
    }

    companion object {
        fun uniqueNetworkLabels(values: List<BoostNetwork>): List<BoostNetwork> {
            val networks = values.distinctBy { it.id }.sortedBy { it.id }
            val labels = DisplayNames.distinct(networks.map { it.label.ifBlank { "Сеть" } })
            return networks.mapIndexed { index, network -> network.copy(label = labels[index]) }
        }
    }
}

/** One row of the service chooser. No request URLs or exit credentials. */
class BoostServiceReading internal constructor(
    val key: String,
    val label: String,
    val previous: Boolean,
    table: BoostProbeTable,
) {
    val attempts = table.rows.sumOf { it.counts.attempts }
    val replies = table.rows.sumOf { it.counts.replies }
    val timeouts = table.rows.sumOf { it.counts.timeouts }
    val errors = attempts - replies - timeouts
    val hasFailures = replies < attempts
    val splitNetworks = table.splitNetworks
    val mostReplies = table.mostReplies
}

class BoostProbeRow(
    val label: String,
    val counts: BoostCounts,
    internal val comparable: Boolean,
    val latest: BoostProbeDetail? = null,
)
class BoostProbeDetail(
    val label: String,
    val network: String,
    val atMs: Long,
    val outcome: BoostOutcome,
    val delayMs: Int?,
    val issue: BoostIssue? = null,
)

class BoostProbeTable internal constructor(
    val rows: List<BoostProbeRow>,
    val hiddenEmpty: Int,
    val latest: List<BoostProbeDetail>,
    private val networkCount: Int,
) {
    val splitNetworks get() = networkCount > 1

    /** Descriptive only. Never combine providers, substitute old configurations or claim a winner in a tie. */
    val mostReplies: BoostProbeRow? = rows.filter { it.comparable && it.counts.attempts >= 5 }
        .takeIf { it.size >= 2 && !splitNetworks }
        ?.sortedWith { a, b -> proportion(b.counts, a.counts) }
        ?.let { order -> order.first().takeIf { proportion(it.counts, order[1].counts) > 0 } }

    private fun proportion(a: BoostCounts, b: BoostCounts) =
        (a.replies.toLong() * b.attempts).compareTo(b.replies.toLong() * a.attempts)
}
