package app.lernet.ui.routes

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.routing.RouteLayoutNode
import app.lernet.ui.controls.PcbRulePanel
import app.lernet.ui.controls.PcbSocket
import app.lernet.ui.controls.pcbRuleReadout

/** Only attached rules have terminals or wires on the Simple board. */
internal class RouteTopology(nodes: List<RuleNodeRecord>, extraPipes: List<String>) {
    val visible = RouteFolders.attached(nodes)
    val children = visible.groupBy { it.parentId }
    val inactive = androidInactiveRuleIds(visible)
    val pipes = CanvasGraph.pipeNames(visible, extraPipes)
    val sockets = visible.filter { it.id !in children && routeTone(it.action, it.pipeName) != RouteTone.NAMED }
        .groupBy { routeTone(it.action, it.pipeName).socket }.toSortedMap()
    val socketKeys = sockets.keys.map(::socketKey) + pipes.map(CanvasIds::pipe)
    private val order = visible.sortedWith(compareBy({ it.sortIndex }, { it.id })).map { RouteLayoutNode(it.id, it.parentId) }
    val edges = SchemaEdges.edges(visible).map { PcbBoardEdge(it.fromId, it.toId, it) } + sockets.flatMap { (socket, rules) ->
        rules.map { PcbBoardEdge(CanvasIds.rule(it.id), socketKey(socket)) }
    }

    fun plan(titles: Map<String, String>): PcbBoardPlan {
        val panels = visible.associate { node ->
            node.id to PcbRulePanel(
                titles.getValue(node.id),
                pcbRuleReadout(
                    node.shownConditions(), node.isElseRule(),
                    children[node.id].orEmpty().map { titles.getValue(it.id) }
                )
            )
        }
        return PcbBoardPlan(
            CanvasIds.ROOT, order, panels, socketKeys, visible.filter { it.isElseRule() }.mapTo(hashSetOf()) { it.id }, CanvasIds::rule
        )
    }

    fun ancestors(selected: String?): Set<String> {
        val parent = edges.filter { it.editable?.kind == SchemaEdgeKind.TREE }.associateBy { it.to }
        return generateSequence(selected) { parent[it]?.from }.take(visible.size + 1).toSet()
    }
}

internal val RouteTone.socket: PcbSocket get() = when (this) {
    RouteTone.DIRECT -> PcbSocket.DIRECT
    RouteTone.BLOCK -> PcbSocket.BLOCK
    RouteTone.VIA -> PcbSocket.VPN
    RouteTone.NAMED -> PcbSocket.CHANNEL
}

internal fun socketKey(socket: PcbSocket): String = "socket:" + socket.name
