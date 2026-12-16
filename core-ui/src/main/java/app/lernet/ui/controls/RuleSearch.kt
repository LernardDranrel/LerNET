package app.lernet.ui.controls

import app.lernet.routing.policy.PolicyNode

/** Prepared only for the open search panel. Preserve tree order and show the
 * actual matching condition when two hits have the same title. */
class RuleSearch(
    nodes: Collection<PolicyNode>,
    label: (PolicyNode) -> String,
    description: (PolicyNode) -> String = { "" },
) {
    class Hit(val node: PolicyNode, val value: String?)

    private class Entry(val node: PolicyNode, val title: String, val details: String) {
        val values = node.conditions.blocks.map { it.displayValues() }

        fun match(term: String): Hit? {
            if (term.isEmpty()) return Hit(node, null)
            val value = values.firstNotNullOfOrNull { rows -> rows.firstOrNull { it.contains(term, true) } }
            return if (value != null ||
                title.contains(term, true) ||
                node.title.contains(term, true) ||
                details.contains(term, true)
            ) {
                Hit(node, value?.takeUnless { it.equals(title, true) })
            } else {
                null
            }
        }
    }

    private val entries = nodes.map { Entry(it, label(it), description(it)) }

    fun find(raw: String): List<Hit> {
        val term = raw.trim()
        return entries.mapNotNull { it.match(term) }
    }
}
