package app.lernet.ui.routes

import app.lernet.config.repo.RuleNodeRecord
import app.lernet.routing.RouteTree
import app.lernet.routing.policy.PolicyCanvasPoint
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

typealias CanvasPoint = PolicyCanvasPoint

data class CanvasLink(val fromId: String, val toId: String)

data class GraphApply(
    val nodes: List<RuleNodeRecord>,
    val rejectedCycle: Boolean,
    val rejectedTerminal: Boolean = false,
)

object CanvasIds {
    const val ROOT = "node-root"
    const val SYSTEM = "node-system"

    /** Kept for reading older saved layouts; the current diagram is always vertical. */
    const val AXIS = "axis"

    fun pin(key: String) = "pin:$key"

    fun rule(id: String): String = "rule:$id"

    fun pipe(name: String): String = "pipe:$name"

    fun isRule(id: String): Boolean = id.startsWith("rule:")

    fun ruleKey(id: String): String = id.removePrefix("rule:")

    fun isPipe(id: String): Boolean = id.startsWith("pipe:")

    fun pipeKey(id: String): String = id.removePrefix("pipe:")
}

object CanvasGraph {
    private val json = Json { ignoreUnknownKeys = true }

    fun pipeNames(nodes: List<RuleNodeRecord>, extra: List<String>): List<String> {
        val named = namedPipeLinks(nodes).map { CanvasIds.pipeKey(it.toId) }
        return (named + extra.filter { it.isNotBlank() }).distinct()
    }

    fun savedPipeNames(layout: Map<String, CanvasPoint>): List<String> =
        layout.keys.map { it.removePrefix("pin:") }.filter(CanvasIds::isPipe)
            .map(CanvasIds::pipeKey).filter(String::isNotBlank).distinct()

    /**
     * Tree edges only. Action color is drawn on the node.
     * A blank pipe is the auto yellow stub, not a canvas node.
     * Placement is purely visual. [RuleNodeRecord.sortIndex] is the priority.
     */
    fun links(nodes: List<RuleNodeRecord>): Set<CanvasLink> = buildSet {
        RouteFolders.attached(nodes).forEach { node ->
            val parent = node.parentId?.let { CanvasIds.rule(it) } ?: CanvasIds.ROOT
            add(CanvasLink(parent, CanvasIds.rule(node.id)))
        }
    }

    /** A separate-channel link exists only for a proxy leaf with a named pipe. */
    fun namedPipeLinks(nodes: List<RuleNodeRecord>): List<CanvasLink> {
        val withKids = nodes.mapNotNull { it.parentId }.toSet()
        return RouteFolders.attached(nodes).mapNotNull { node ->
            val named = node.action.equals("proxy", ignoreCase = true) && node.pipeName.isNotBlank()
            if (!named || node.id in withKids) {
                null
            } else {
                CanvasLink(CanvasIds.rule(node.id), CanvasIds.pipe(node.pipeName))
            }
        }
    }

    fun applyLinks(nodes: List<RuleNodeRecord>, links: Set<CanvasLink>): GraphApply {
        if (links.isEmpty()) return GraphApply(nodes, rejectedCycle = false, rejectedTerminal = false)
        var rejectedCycle = false
        var rejectedTerminal = false
        val parents = nodes.associate { it.id to it.parentId }.toMutableMap()
        val byId = nodes.associateBy { it.id }
        val next = nodes.map { node ->
            val requested = requestedParent(node, links)
            val choice = chooseParent(node, requested, parents, byId[requested])
            if (choice.cycle) rejectedCycle = true
            if (choice.terminal) rejectedTerminal = true
            parents[node.id] = choice.parentId
            val id = CanvasIds.rule(node.id)
            val pipeLink = links.lastOrNull { it.fromId == id && CanvasIds.isPipe(it.toId) }
            val pipe = if (pipeLink == null) {
                node.pipeName
            } else if (!node.action.equals("proxy", true) || nodes.any { it.parentId == node.id }) {
                // A raw wiring projection has no authority to change a terminal action.
                rejectedTerminal = true
                node.pipeName
            } else {
                CanvasIds.pipeKey(pipeLink.toId)
            }
            node.copy(parentId = choice.parentId, pipeName = pipe)
        }
        return GraphApply(next, rejectedCycle, rejectedTerminal)
    }

    private fun requestedParent(node: RuleNodeRecord, links: Set<CanvasLink>): String? {
        val id = CanvasIds.rule(node.id)
        val incoming = links.filter { link ->
            link.toId == id && (link.fromId == CanvasIds.ROOT || CanvasIds.isRule(link.fromId))
        }
        return when (val from = incoming.lastOrNull()?.fromId) {
            null -> node.parentId
            CanvasIds.ROOT -> null
            else -> CanvasIds.ruleKey(from)
        }
    }

    private fun chooseParent(
        node: RuleNodeRecord,
        requested: String?,
        parents: Map<String, String?>,
        requestedNode: RuleNodeRecord?,
    ): ParentChoice {
        if (RouteTree.wouldCycle(parents, node.id, requested)) {
            return ParentChoice(node.parentId, cycle = true, terminal = false)
        }
        val blocked = requested != node.parentId &&
            requested != null &&
            requestedNode?.canAdoptChild() != true
        return if (blocked) {
            ParentChoice(node.parentId, cycle = false, terminal = true)
        } else {
            ParentChoice(requested, cycle = false, terminal = false)
        }
    }

    private data class ParentChoice(val parentId: String?, val cycle: Boolean, val terminal: Boolean)

    fun encode(layout: Map<String, CanvasPoint>): String = json.encodeToString(layout)

    fun decode(raw: String?): Map<String, CanvasPoint> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { json.decodeFromString<Map<String, CanvasPoint>>(raw) }.getOrDefault(emptyMap())
    }
}
