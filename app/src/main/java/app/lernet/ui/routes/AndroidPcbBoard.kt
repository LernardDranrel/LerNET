package app.lernet.ui.routes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import app.lernet.routing.BoardPart
import app.lernet.routing.BoardShift
import app.lernet.routing.RouteBoardLayout
import app.lernet.routing.RouteLayoutNode
import app.lernet.ui.controls.PcbBranchKey
import app.lernet.ui.controls.PcbRulePanel
import app.lernet.ui.controls.clampPcbMount
import app.lernet.ui.controls.rememberPcbPanelHeight

/** Both editors keep their own stable node IDs. This is the translation to the shared layout's rule IDs. */
internal class PcbBoardPlan(
    val root: String,
    val order: List<RouteLayoutNode>,
    val panels: Map<String, PcbRulePanel>,
    val sockets: List<String>,
    val otherwise: Set<String>,
    ruleKey: (String) -> String,
) {
    val ruleKeys = order.associate { it.id to ruleKey(it.id) }
    val parents = order.associate { it.id to it.parentId }

    fun parts(layout: RouteBoardLayout): Map<String, BoardPart> = buildMap {
        put(root, layout.input)
        layout.rules.forEach { (id, part) -> put(ruleKeys.getValue(id), part) }
        sockets.zip(layout.outputs).forEach { (key, part) -> put(key, part) }
    }

    /** Old archives used absolute positions. Always resolve those against the original compact board. */
    fun place(pins: Map<String, CanvasPoint>, panelHeight: (PcbRulePanel, Float) -> Float): AndroidPcbBoard {
        val legacy = RouteBoardLayout.legacyPlacement(order, null, sockets.size, compact = true)
        val anchors = parts(legacy)
        val mounts = legacy.rules.mapNotNull { (id, part) ->
            pins[ruleKeys.getValue(id)]?.takeIf(CanvasPoint::isValid)?.let { id to it.displacement(part.x, part.y) }
        }.toMap()
        val layout = arrangeAndroidPcb(order, sockets.size, mounts) { id, width ->
            panelHeight(panels.getValue(id), width)
        }
        return AndroidPcbBoard(this, layout, pins, anchors)
    }
}

internal class AndroidPcbBoard(
    val plan: PcbBoardPlan,
    val layout: RouteBoardLayout,
    private val pins: Map<String, CanvasPoint>,
    private val anchors: Map<String, BoardPart>,
) {
    val parts = plan.parts(layout)
    private val ruleKeys = plan.ruleKeys.values.toSet()
    val lanes = layout.rules.keys.mapNotNull { id ->
        layout.laneFor(id)?.let { plan.ruleKeys.getValue(id) to it }
    }.toMap()
    val branchKeys = layout.lanes.mapIndexed { index, lane ->
        val rank = if (lane.rootId in plan.otherwise) "—" else (index + 1).toString()
        PcbBranchKey(lane.rootId, plan.panels.getValue(lane.rootId).title, rank)
    }
    val bounds = layout.plate.worldRect()
    val cards = parts.mapValues { (key, part) ->
        // Rule shifts are already included in the lane layout. Only terminals need an extra translation.
        val shift = if (key in ruleKeys) Offset.Zero else pinShift(key)
        part.worldRect(Offset(part.x, part.y) + shift)
    }

    private fun anchor(key: String) = anchors[key] ?: parts.getValue(key)

    private fun pinShift(key: String): Offset {
        val base = anchor(key)
        val delta = pins[key]?.takeIf(CanvasPoint::isValid)?.displacement(base.x, base.y) ?: BoardShift.ZERO
        val shift = Offset(delta.x, delta.y)
        return if (key in ruleKeys) shift else clampPcbMount(shift)
    }

    fun placement(key: String, commit: (CanvasPoint) -> Unit): Map<PcbDirection, () -> Unit> {
        if (key !in parts) return emptyMap()
        val base = anchor(key)
        return pcbPositionActions(Offset.Zero, pinShift(key)) { next ->
            commit(CanvasPoint.mounted(base.x, base.y, next.x, next.y))
        }
    }

    fun selectedTracks(
        edges: List<PcbBoardEdge>,
        selected: String?,
        ancestors: Set<String>,
    ): Set<PcbBoardEdge> = edges.filterTo(mutableSetOf()) { edge ->
        (edge.to in ancestors && edge.from in ancestors) || (edge.from == selected && edge.to in plan.sockets)
    }
}

@Composable
internal fun rememberAndroidBoard(plan: PcbBoardPlan, pins: Map<String, CanvasPoint>): AndroidPcbBoard {
    val height = rememberPcbPanelHeight()
    return remember(plan, pins, height) { plan.place(pins, height) }
}
