package app.lernet.desktop.expert

import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyTree

internal class DesktopRuleBranches(tree: PolicyTree) {
    val ordered = tree.nodes.distinctBy { it.id }.sortedWith(compareBy<PolicyNode> { it.sortIndex }.thenBy { it.id })
    val byId = ordered.associateBy { it.id }
    val children = ordered.groupBy { it.parentId?.takeIf(byId::containsKey) }

    fun path(id: String?): List<PolicyNode> {
        val trail = mutableListOf<PolicyNode>()
        val visited = mutableSetOf<String>()
        var node = byId[id]
        while (node != null && visited.add(node.id)) {
            trail += node
            node = byId[node.parentId]
        }
        return trail.asReversed()
    }

    fun visible(origin: String?, expanded: Set<String>): List<PolicyNode> = buildList {
        fun appendChildren(id: String?) {
            for (child in children[id].orEmpty()) {
                add(child)
                if (child.id in expanded) appendChildren(child.id)
            }
        }
        appendChildren(origin)
    }
}
