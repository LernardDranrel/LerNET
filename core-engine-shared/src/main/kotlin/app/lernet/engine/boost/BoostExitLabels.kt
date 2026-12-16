package app.lernet.engine.boost

import app.lernet.config.model.DisplayNames

/** A subscription can replace the selected server without changing the cassette id. */
data class BoostRevision(val profileId: String, internal val fingerprint: String) {
    override fun toString() = "BoostRevision"
}

/** The report index only needs the first sighting of each revision and the set of sources.
 * Ordinary counter increments must not trigger re-indexing of a day of HTTPS measurements. */
data class BoostTrafficSources(
    val folder: String,
    internal val firstSeen: Map<BoostRevision, Long>,
    internal val networks: List<BoostNetwork>,
) {
    override fun toString() = "BoostTrafficSources"

    companion object {
        fun from(folder: String, periods: List<BoostPeriod>, minutes: List<BoostMinute> = emptyList()): BoostTrafficSources {
            val first = linkedMapOf<BoostRevision, Long>()
            val names = linkedMapOf<String, BoostNetwork>()
            for (period in periods) {
                if (period.folderId != folder) continue
                val at = first[period.exit] ?: Long.MAX_VALUE
                if (period.startMs < at) first[period.exit] = period.startMs
                names[period.network.id] = period.network
            }
            for (minute in minutes) {
                if (minute.folderId == folder) names.putIfAbsent(minute.network.id, minute.network)
            }
            return BoostTrafficSources(folder, first, names.values.toList())
        }
    }
}

/** Share one numbering across the chart, every service, every network and the detail rows. */
class BoostExitLabels internal constructor(
    members: Map<String, String>,
    internal val active: Map<String, String?>,
    firstSeen: Map<BoostRevision, Long>,
) {
    internal val current = DisplayNames.indexed(members)
    private val byTime = firstSeen.entries.sortedBy { it.value }.map { it.key }
    private val revisions = byTime.groupBy(BoostRevision::profileId)
    private val order = byTime.withIndex().associate { it.value to it.index }
    private val titles: Map<BoostRevision, String>
    val hasRevisions: Boolean

    init {
        val missing = revisions.keys - current.keys
        val archived = DisplayNames.distinct(List(missing.size) { "Прежний конфиг" }, current.values)
        val base = current + missing.zip(archived)
        val direct = mutableMapOf<BoostRevision, String>()
        val extra = linkedMapOf<BoostRevision, String>()
        for ((id, versions) in revisions) {
            val name = base.getValue(id)
            val installed = active[id]
            versions.forEachIndexed { index, exit ->
                when {
                    installed != null && exit.fingerprint != installed -> extra[exit] = "$name · прежняя версия ${index + 1}"
                    installed == null && (versions.size > 1 || id in active) -> extra[exit] = "$name · версия ${index + 1}"
                    else -> direct[exit] = name
                }
            }
        }
        hasRevisions = extra.isNotEmpty()
        titles = direct + extra.keys.zip(DisplayNames.distinct(extra.values.toList(), base.values))
    }

    /** A recent reply may already be visible while the corresponding chart update is still pending. */
    fun liveTitle(exit: BoostRevision): String? =
        titles[exit] ?: current[exit.profileId]?.takeIf { active[exit.profileId] == exit.fingerprint }

    fun title(exit: BoostRevision) = titles.getValue(exit)
    fun position(exit: BoostRevision) = order.getValue(exit)

    internal fun comparable(exit: BoostRevision): Boolean {
        if (exit.profileId !in current) return false
        val installed = active[exit.profileId]
        return if (installed != null) {
            installed == exit.fingerprint
        } else {
            active.isEmpty() && revisions.getValue(exit.profileId).size == 1
        }
    }
}
