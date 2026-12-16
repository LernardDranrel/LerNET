package app.lernet.ui.expert

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import app.lernet.routing.RouteLayoutNode
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.PcbRulePanel
import app.lernet.ui.controls.PcbSocket
import app.lernet.ui.controls.pcbRuleReadout
import app.lernet.ui.routes.PcbBoardEdge
import app.lernet.ui.routes.PcbBoardPlan

/** Structural projection of a policy. Screen titles are resolved separately using the current locale. */
internal class ExpertTopology(val tree: PolicyTree, policy: NetworkPolicy) {
    val root = PolicyCanvasKeys.ROOT
    val ordered = tree.nodes.distinctBy(PolicyNode::id).sortedWith(compareBy(PolicyNode::sortIndex, PolicyNode::id))
    private val byId = ordered.associateBy(PolicyNode::id)
    val children = ordered.filterNot(PolicyNode::detached).groupBy(PolicyNode::parentId)
    val channels = policy.channels.filter { it.owner == tree.scope }
    val channelKeys = channels.associate { it.id to PolicyCanvasKeys.channel(it.id) }
    val terminalTargets = ordered.filter { !it.detached && it.id !in children && (it.target as? PolicyTarget.Channel)?.id !in channelKeys }
        .groupBy(PolicyNode::target).entries.sortedBy { PcbSocket.forTarget(it.key).ordinal }
    val terminalKeys = terminalTargets.mapIndexed { index, _ ->
        var id = "outlet:$index"
        while (id in byId) id += ":"
        id
    }
    val socketKeys = terminalKeys + channelKeys.values
    private val order = ordered.map { node ->
        RouteLayoutNode(node.id, node.parentId?.takeIf { it in byId && it != node.id && !node.detached })
    }

    fun plan(titles: Map<String, String>): PcbBoardPlan {
        val panels = ordered.associate { node ->
            node.id to PcbRulePanel(
                titles.getValue(node.id),
                pcbRuleReadout(
                    node.conditions, PolicyOtherwise.isOtherwise(node),
                    children[node.id].orEmpty().map { titles.getValue(it.id) }
                )
            )
        }
        return PcbBoardPlan(
            root, order, panels, socketKeys, ordered.filter(PolicyOtherwise::isOtherwise).mapTo(hashSetOf(), PolicyNode::id),
            PolicyCanvasKeys::node
        )
    }

    fun edges(parts: Set<String>): List<PcbBoardEdge> = buildList {
        ordered.filterNot(PolicyNode::detached).forEach { node ->
            val key = PolicyCanvasKeys.node(node.id)
            val from = node.parentId?.let(PolicyCanvasKeys::node)?.takeIf(parts::contains) ?: root
            if (key in parts && from != key) add(PcbBoardEdge(from, key))
            (node.target as? PolicyTarget.Channel)?.id?.let(channelKeys::get)?.let { add(PcbBoardEdge(key, it)) }
        }
        terminalTargets.forEachIndexed { index, (_, sources) ->
            sources.forEach { add(PcbBoardEdge(PolicyCanvasKeys.node(it.id), terminalKeys[index])) }
        }
        channels.forEach { channel ->
            (channel.target as? PolicyTarget.Channel)?.id?.let(channelKeys::get)?.let {
                if (it != channelKeys.getValue(channel.id)) add(PcbBoardEdge(channelKeys.getValue(channel.id), it))
            }
        }
    }

    fun ancestors(selected: String?, edges: List<PcbBoardEdge>): Set<String> {
        val parents = edges.filter { it.to !in socketKeys }.associateBy { it.to }
        return generateSequence(selected) { parents[it]?.from }.take(ordered.size + 1).toSet()
    }
}
