package app.lernet.desktop.expert

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import app.lernet.desktop.RouteMapOverview
import app.lernet.desktop.WireToolbar
import app.lernet.routing.BoardShift
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyNode
import app.lernet.ui.controls.PcbDirectory

internal class BranchMapFrame(
    val model: BranchMapModel,
    val view: BranchMapView,
    val actions: BranchMapActions,
    val preview: BranchMapPreview,
    val tools: BranchMapTools,
    movement: BranchMovement,
    val geometry: BranchMapGeometry,
    val wire: BranchMapWires,
    val paths: BoardPaths,
) {
    val tree = model.tree
    val branches = model.branches
    val selectedId = view.selectedId
    val selectedKey = view.selectedKey
    val selectedChannel = view.selectedChannel
    val focusId = view.focusId
    val layoutEnabled = tools.layoutEnabled
    val wireTools = tools.wireTools
    val density = movement.density
    val pulse = BoardPulse(preview.packet, branches, geometry, paths)
    var dragging by movement.dragging
    var actionKey by movement.actionKey
    var menuOpen by movement.menuOpen
    var placement by movement.placement
    var dragDelta by movement.dragDelta
    var revealChild by movement.revealChild
    val adjusting = placement?.takeIf { layoutEnabled && it == selectedKey && it in geometry.cards }
    private val trail = branches.path(selectedId).mapTo(mutableSetOf()) { PolicyCanvasKeys.node(it.id) }

    fun writeShift(key: String, delta: Offset) {
        val base = geometry.baseline(key)
        actions.move(key, PolicyCanvasPoint.mounted(base.x, base.y, delta.x, delta.y, swapped = true))
    }
    fun step(key: String, delta: Offset): Offset {
        val stored = geometry.storedOffset(key)
        val next = BoardShift(stored.x, stored.y).step(delta.x, delta.y)
        return Offset(next.x, next.y)
    }
    fun nudge(key: String, delta: Offset) {
        val next = step(key, delta)
        if (next != geometry.storedOffset(key)) writeShift(key, next)
    }
    fun lit(edge: Pair<String, String>): Boolean {
        if (wire.selectedWire != null) return edge == wire.selectedWire.ends
        if (pulse.packetMatched) return edge in pulse.packetEdges
        val (from, to) = edge
        return to in trail ||
            PolicyCanvasKeys.nodeId(to) in preview.highlighted ||
            (to in geometry.outletByKey && (from == selectedKey || PolicyCanvasKeys.nodeId(from) in preview.highlighted))
    }

    fun pick(key: String, node: PolicyNode?, menu: Boolean) {
        wire.wiring = null
        actionKey = key
        placement = null
        menuOpen = menu
        actions.select(node)
    }

    private fun moveSelected(): ((Offset) -> Unit)? {
        val editable = wire.plan == null && layoutEnabled && selectedKey in geometry.cards && dragging == null
        return if (!editable || (actionKey != selectedKey && selectedChannel == null)) null else ({ nudge(selectedKey, it) })
    }

    fun overview(): RouteMapOverview {
        val initiallyHighlighted = geometry.visible.firstOrNull { it.id in preview.highlighted }?.id?.let(geometry.layout::laneFor)?.rootId
        return RouteMapOverview(
            geometry.cards, geometry.edges, selectedKey, dragging != null, geometry.layout,
            geometry.branchKeys, geometry.boardLanes[selectedKey]?.rootId ?: initiallyHighlighted, preview.packet?.run,
            pulse.packetNodes.lastOrNull()?.let(geometry.boardLanes::get)?.rootId, { id ->
                actionKey = null
                menuOpen = false
                branches.byId[id]?.let(actions.onBranch)
            },
            directory = if (geometry.layout.rules.isEmpty() && geometry.outlets.isEmpty()) {
                null
            } else {
                (
                    {
                        PcbDirectory(
                            geometry.panels, geometry.visible.associate { it.id to it.parentId },
                            geometry.outlets.map { it.label }, branches.byId[focusId]?.let(::policyNodeTitle) ?: "Весь трафик"
                        )
                    }
                    )
            },
            onLocate = { address ->
                if (tools.foldEnabled) {
                    val node = branches.byId[address.rule]
                    when {
                        node != null -> pick(PolicyCanvasKeys.node(node.id), node, false)
                        address.input -> pick(geometry.rootKey, branches.byId[focusId], false)
                        else -> {
                            actionKey = null
                            menuOpen = false
                        }
                    }
                }
            },
            addFirst = if (branches.byId.isEmpty() && layoutEnabled) actions.onAddPart(null) else null,
            moveSelected = moveSelected(),
            wires = if (wire.plan == null) {
                null
            } else {
                WireToolbar(
                    { wire.chooseInput = true }, { wire.wiring = null }, wire.inspection, wire.chooseInput || wire.candidates != null,
                )
            },
        )
    }
}
