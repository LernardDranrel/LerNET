package app.lernet.engine.policy

import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.UnavailableFallback

/** Relative order is meaningful only between siblings that survived in the same branch. */
internal class PolicyNodeChange private constructor(
    val index: Int,
    val before: PolicyNode?,
    val after: PolicyNode?,
    val oldOrder: Int?,
    val newOrder: Int?,
    private val guarded: Boolean,
) {
    val node = after ?: requireNotNull(before)
    val reordered = oldOrder != newOrder
    val cosmetic = before != null &&
        after != null &&
        !reordered &&
        before.copy(title = after.title, sortIndex = after.sortIndex) == after
    val onlyRenumbered = cosmetic && before?.title == after?.title

    fun reviewProtection(): Boolean {
        val newBypass = after?.target?.bypass() == true &&
            (before?.target?.bypass() != true || reordered || before.conditions != after.conditions)
        val newRedirect = after?.redirect != null && after.redirect != before?.redirect
        return (!cosmetic && guarded) || newBypass || newRedirect
    }

    override fun toString() = "PolicyNodeChange(index=$index, reordered=$reordered)"

    companion object {
        fun compare(before: PolicyTree?, after: PolicyTree?): List<PolicyNodeChange> {
            val left = before?.nodes.orEmpty().associateBy { it.id }
            val right = after?.nodes.orEmpty().associateBy { it.id }
            val peers = left.keys.intersect(right.keys).filterTo(mutableSetOf()) { left[it]?.parentId == right[it]?.parentId }
            val oldOrder = order(left, peers)
            val newOrder = order(right, peers)
            val guarded = critical(left)
            return (left.keys + right.keys).mapIndexedNotNull { index, id ->
                val old = left[id]
                val new = right[id]
                if (old == new && oldOrder[id] == newOrder[id]) {
                    null
                } else {
                    PolicyNodeChange(index, old, new, oldOrder[id], newOrder[id], id in guarded)
                }
            }
        }

        private fun order(rows: Map<String, PolicyNode>, peers: Set<String>) = buildMap<String, Int> {
            rows.values.filter { it.id in peers }.groupBy { it.parentId }.values.forEach { siblings ->
                siblings.sortedWith(compareBy({ it.sortIndex }, { it.id })).forEachIndexed { index, node ->
                    put(node.id, index + 1)
                }
            }
        }

        // Removed/disabled parents can disable a protected descendant. Walk up iteratively,
        // including malformed and circular drafts, without relying on successful compilation.
        private fun critical(rows: Map<String, PolicyNode>): Set<String> {
            val seen = hashSetOf<String>()
            rows.values.filter { it.protected || it.target == PolicyTarget.Block }.forEach { node ->
                var cursor: PolicyNode? = node
                while (cursor != null && seen.add(cursor.id)) cursor = cursor.parentId?.let(rows::get)
            }
            return seen
        }
    }
}

internal fun PolicyTarget.bypass() = this == PolicyTarget.Direct ||
    this is PolicyTarget.Profile &&
    fallback == UnavailableFallback.DIRECT ||
    this is PolicyTarget.Folder &&
    fallback == UnavailableFallback.DIRECT
