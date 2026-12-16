package app.lernet.engine.policy

import app.lernet.routing.policy.NetworkPolicy

/**
 * The native ring can report a stream from a previous generation long after a hot Apply.
 * Index only acknowledged immutable policies, with a single owner tunnel. Never persist these
 * references or attach a whole program, library or payload to each history row.
 */
class ExpertPolicyHistory private constructor(
    private val owner: TunIdentity?,
    private val entries: Map<Long, Version>,
) {
    private class Version(val policy: NetworkPolicy) {
        val known = HashSet<String>()
        val protected = HashSet<String>()
        val cost: Long

        init {
            // Bound old snapshots by rule and condition volume as well as by version count.
            var units = 1L + policy.channels.size * 8L + policy.profilePolicies.size + policy.folderPolicies.size
            for (tree in listOf(policy.device) + policy.trees) {
                units += tree.positions.size + 1
                for (node in tree.nodes) {
                    units += 12L + (node.id.length + node.title.length) / 16
                    known.add(node.id)
                    if (node.protected) protected.add(node.id)
                    for (block in node.conditions.blocks) {
                        units += 3
                        for (value in block.values) units += 1L + value.length / 16
                    }
                }
            }
            cost = units
        }
    }

    private fun version(tunnel: TunIdentity?, revision: Long?): Version? =
        if (owner == null || owner != tunnel || revision == null) null else entries[revision]

    fun policy(tunnel: TunIdentity?, revision: Long?): NetworkPolicy? = version(tunnel, revision)?.policy

    fun protected(tunnel: TunIdentity?, revision: Long?, nodes: List<String>): Boolean {
        val version = version(tunnel, revision) ?: return false
        return nodes.any { it in version.protected } && nodes.all { it in version.known }
    }

    fun pathKnown(tunnel: TunIdentity?, revision: Long?, nodes: List<String>): Boolean {
        val version = version(tunnel, revision) ?: return false
        return nodes.all { it in version.known }
    }

    internal fun acknowledged(tunnel: TunIdentity, policy: NetworkPolicy): ExpertPolicyHistory {
        if (this.policy(tunnel, policy.revision) == policy) return this
        val latest = Version(policy)
        val keep = linkedMapOf(policy.revision to latest)
        var budget = MAX_UNITS - latest.cost
        if (owner == tunnel) {
            for ((revision, version) in entries) {
                if (keep.size == MAX_REVISIONS || budget < 1L) break
                if (revision != policy.revision && version.cost <= budget) {
                    keep[revision] = version
                    budget -= version.cost
                }
            }
        }
        return ExpertPolicyHistory(tunnel, keep)
    }

    internal fun afterClear(active: NetworkPolicy?, retained: List<ExpertConnectionObservation>): ExpertPolicyHistory {
        val revisions = retained.filter { it.identity == owner }.mapNotNullTo(HashSet()) { it.policyRevision }
        active?.let { revisions.add(it.revision) }
        val remaining = entries.filterKeys { it in revisions }
        return when {
            remaining.isEmpty() -> Empty
            remaining.size == entries.size -> this
            else -> ExpertPolicyHistory(owner, remaining)
        }
    }

    companion object {
        const val MAX_REVISIONS = 8
        private const val MAX_UNITS = 96_000L
        val Empty = ExpertPolicyHistory(null, emptyMap())
    }
}
