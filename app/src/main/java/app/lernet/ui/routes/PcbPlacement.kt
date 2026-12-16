package app.lernet.ui.routes

import androidx.compose.ui.geometry.Offset
import app.lernet.R
import app.lernet.routing.BoardShift
import app.lernet.routing.RouteBoardLayout
import app.lernet.routing.RouteLayoutNode

private const val STEP = 8f

internal enum class PcbDirection(val label: Int, val rotation: Float, val step: Offset) {
    LEFT(R.string.pcb_move_left, 0f, Offset(-STEP, 0f)),
    UP(R.string.pcb_move_up, 90f, Offset(0f, -STEP)),
    DOWN(R.string.pcb_move_down, -90f, Offset(0f, STEP)),
    RIGHT(R.string.pcb_move_right, 180f, Offset(STEP, 0f)),
}

internal fun pcbPositionActions(origin: Offset, stored: Offset, commit: (Offset) -> Unit): Map<PcbDirection, () -> Unit> =
    PcbDirection.entries.mapNotNull { direction ->
        val next = pcbPositionStep(origin, stored, direction)
        if (next == stored) null else direction to { commit(next) }
    }.toMap()

internal fun pcbPositionStep(origin: Offset, stored: Offset, direction: PcbDirection): Offset {
    val shift = stored - origin
    val next = BoardShift(shift.x, shift.y).step(direction.step.x, direction.step.y)
    return origin + Offset(next.x, next.y)
}

/** Small moves fit inside the lane gutters. Older free placements still use the expanding layout. */
internal fun arrangeAndroidPcb(
    order: List<RouteLayoutNode>,
    socketCount: Int,
    mounts: Map<String, BoardShift>,
    panelHeight: (String, Float) -> Float,
): RouteBoardLayout = RouteBoardLayout.withMounts(order, null, socketCount, compact = true, mounts, panelHeight)
