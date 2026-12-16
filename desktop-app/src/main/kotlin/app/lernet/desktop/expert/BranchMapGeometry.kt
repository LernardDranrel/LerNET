package app.lernet.desktop.expert

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import app.lernet.routing.BoardPart
import app.lernet.routing.RouteBoardLayout
import app.lernet.routing.RouteLayoutNode
import app.lernet.routing.RouteTreeLayout
import app.lernet.routing.RouteVerticalLayout
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.routing.policy.PolicyTarget
import app.lernet.ui.controls.PcbBranchKey
import app.lernet.ui.controls.PcbRulePanel
import app.lernet.ui.controls.PcbSocket
import app.lernet.ui.controls.PcbTrackEnd
import app.lernet.ui.controls.clampPcbMount
import app.lernet.ui.controls.pcbBoardTrack
import app.lernet.ui.controls.pcbRect
import app.lernet.ui.controls.pcbRuleReadout
import app.lernet.ui.controls.rememberPcbPanelHeight

internal data class BoardOutlet(
    val id: String,
    val label: String,
    val socket: PcbSocket,
    val sources: List<String>,
    val target: PolicyTarget? = null,
)

@Composable
internal fun rememberBoardGeometry(
    model: BranchMapModel,
    view: BranchMapView,
    dragging: String?,
    dragDelta: Offset,
): BranchMapGeometry {
    val tree = model.tree
    val branches = model.branches
    val channels = model.channels
    val focusId = view.focusId
    val visible = remember(branches, focusId, view.expanded, view.collapsedOrigin) {
        if (view.collapsedOrigin) emptyList() else branches.visible(focusId, view.expanded)
    }
    // Keep saved coordinates relative to the complete tree even when a branch is folded.
    val original = remember(branches) {
        RouteTreeLayout.vertical(branches.ordered.map { RouteLayoutNode(it.id, it.parentId) }, 274f, 146f)
    }
    val ruleMounts = remember(tree.positions, original) {
        original.nodes.mapNotNull { (id, point) ->
            tree.positions[PolicyCanvasKeys.node(id)]?.takeIf(PolicyCanvasPoint::isValid)?.let {
                id to it.displacement(point.x, point.y, swapped = true)
            }
        }.toMap()
    }
    val outlets = remember(visible, channels, model.targetName, branches, focusId, view.collapsedOrigin) {
        model.outlets(visible, focusId, view.collapsedOrigin)
    }
    val panels = remember(visible, branches) {
        visible.associate { node ->
            node.id to PcbRulePanel(
                policyNodeTitle(node),
                pcbRuleReadout(
                    node.conditions, PolicyOtherwise.isOtherwise(node),
                    branches.children[node.id].orEmpty().filterNot(PolicyNode::detached).map(::policyNodeTitle)
                )
            )
        }
    }
    val panelHeight = rememberPcbPanelHeight()
    val layout = remember(visible, focusId, outlets.size, panels, panelHeight, ruleMounts) {
        RouteBoardLayout.withMounts(
            visible.map { node -> RouteLayoutNode(node.id, node.parentId.takeUnless { node.detached }) },
            focusId, outlets.size, compact = false, mounted = ruleMounts
        ) { id, width ->
            panelHeight(panels.getValue(id), width)
        }
    }
    return BranchMapGeometry(model, view, visible, outlets, panels, layout, original, dragging, dragDelta)
}

private fun BranchMapModel.outlets(
    visible: List<PolicyNode>,
    focusId: String?,
    collapsedOrigin: Boolean,
): List<BoardOutlet> {
    val visibleIds = visible.mapTo(mutableSetOf(), PolicyNode::id)
    val roots = if (collapsedOrigin) {
        emptyList()
    } else {
        channels.filter { c ->
            focusId == null || c.sources.any { it in visibleIds || it == focusId }
        }
    }
    val channelsById = channels.associateBy(BoardChannel::id)
    val attached = linkedSetOf<BoardChannel>()
    roots.forEach { first ->
        var next: BoardChannel? = first
        while (next != null && attached.add(next)) next = channelsById[next.nextChannel]
    }
    val leaves = visible.filter { !it.detached && branches.children[it.id].orEmpty().none { child -> !child.detached } }
    val attachedIds = attached.mapTo(hashSetOf(), BoardChannel::id)
    val endPoints = leaves.filter { node -> (node.target as? PolicyTarget.Channel)?.id !in attachedIds }
        .groupBy(PolicyNode::target).entries.sortedBy { PcbSocket.forTarget(it.key).ordinal }.mapIndexed { index, (_, sources) ->
            val node = sources.first()
            var key = "outlet:$index"
            while (key in branches.byId) key += ":"
            val socket = PcbSocket.forTarget(node.target)
            val label = when (node.target) {
                PolicyTarget.Direct, PolicyTarget.Block, PolicyTarget.CurrentExit -> socket.caption
                else -> targetName(node)
            }
            BoardOutlet(key, label, socket, sources.map { PolicyCanvasKeys.node(it.id) }, node.target)
        }
    return endPoints + attached.map { c ->
        BoardOutlet(PolicyCanvasKeys.channel(c.id), c.name, PcbSocket.CHANNEL, c.sources.map(PolicyCanvasKeys::node))
    }
}

internal class BranchMapGeometry(
    model: BranchMapModel,
    view: BranchMapView,
    val visible: List<PolicyNode>,
    val outlets: List<BoardOutlet>,
    val panels: Map<String, PcbRulePanel>,
    val layout: RouteBoardLayout,
    private val original: RouteVerticalLayout,
    dragging: String?,
    dragDelta: Offset,
) {
    private val tree = model.tree
    private val branches = model.branches
    private val channels = model.channels
    val rootKey = view.focusId?.let(PolicyCanvasKeys::node) ?: PolicyCanvasKeys.ROOT
    val channelByKey = channels.associateBy { PolicyCanvasKeys.channel(it.id) }
    val outletByKey = outlets.associateBy(BoardOutlet::id)
    val boardLanes =
        layout.rules.keys.mapNotNull { id -> layout.laneFor(id)?.let { PolicyCanvasKeys.node(id) to it } }.toMap()

    val branchKeys =
        layout.lanes.mapIndexed { index, lane ->
            PcbBranchKey(
                lane.rootId, panels.getValue(lane.rootId).title,
                if (PolicyOtherwise.isOtherwise(branches.byId.getValue(lane.rootId))) "—" else (index + 1).toString()
            )
        }

    val outletRow = (original.nodes.values.maxOfOrNull { it.y } ?: original.root.y) + 146f
    val channelBaselines = channels.mapIndexed { i, c -> PolicyCanvasKeys.channel(c.id) to Offset(40f + i * 274f, outletRow) }.toMap()
    fun baseline(key: String): Offset {
        channelBaselines[key]?.let { return it }
        val p = if (key == PolicyCanvasKeys.ROOT) original.root else original.nodes.getValue(PolicyCanvasKeys.nodeId(key))
        return Offset(p.x, p.y)
    }
    fun storedOffset(key: String): Offset {
        val old = tree.positions[key]?.takeIf { it.isValid() } ?: return Offset.Zero
        val base = baseline(key)
        val delta = old.displacement(base.x, base.y, swapped = true)
        return Offset(delta.x, delta.y)
    }
    val cards = buildMap<String, Rect> {
        fun card(key: String, part: BoardPart) {
            val staticShift = if (key in boardLanes) Offset.Zero else clampPcbMount(storedOffset(key))
            val shift = staticShift + if (key == dragging) dragDelta else Offset.Zero
            put(key, Rect(Offset(part.x, part.y) + shift, Size(part.width, part.height)))
        }
        card(rootKey, layout.input)
        layout.rules.forEach { (id, part) -> card(PolicyCanvasKeys.node(id), part) }
        outlets.zip(layout.outputs).forEach { (outlet, part) -> card(outlet.id, part) }
    }
    val edges = buildList {
        addAll(
            visible.mapNotNull { node ->
                if (node.detached || (node.parentId != null && node.parentId !in branches.byId)) return@mapNotNull null
                val parent = node.parentId?.takeIf { it in branches.byId }?.let(PolicyCanvasKeys::node) ?: rootKey
                (parent to PolicyCanvasKeys.node(node.id)).takeIf { (from, to) -> from in cards && to in cards }
            }
        )
        for (outlet in outlets) outlet.sources.filter(cards::containsKey).forEach { add(it to outlet.id) }
        for ((key, c) in channelByKey) {
            if (key !in cards) continue
            c.nextChannel?.let(PolicyCanvasKeys::channel)?.takeIf(cards::containsKey)?.let { add(key to it) }
        }
    }
    val bounds = layout.plate.pcbRect()

    @Composable
    fun tracks() = remember(cards, edges, rootKey, outletByKey.keys, layout, boardLanes) {
        val obstacles = cards.values.toList()
        edges.associateWith { (from, to) ->
            pcbBoardTrack(
                layout,
                PcbTrackEnd(cards.getValue(from), lane = boardLanes[from]),
                PcbTrackEnd(cards.getValue(to), lane = boardLanes[to]),
                from == rootKey,
                to in outletByKey,
                obstacles,
            )
        }
    }
}
