package app.lernet.ui.routes

import androidx.compose.ui.geometry.Offset
import app.lernet.R
import app.lernet.routing.BoardShift
import app.lernet.routing.RouteBoardLayout
import app.lernet.routing.RouteLayoutNode
import kotlin.math.abs

private const val STEP = 8f
private const val UP_CLEARANCE = 4f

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
    val dx = (shift.x + direction.step.x).coerceIn(
        minOf(shift.x, -RouteBoardLayout.MOUNT_TRAVEL_X), maxOf(shift.x, RouteBoardLayout.MOUNT_TRAVEL_X),
    )
    val dy = (shift.y + direction.step.y).coerceIn(
        minOf(shift.y, -UP_CLEARANCE), maxOf(shift.y, RouteBoardLayout.MOUNT_TRAVEL_Y),
    )
    return origin + Offset(dx, dy)
}

/** Small moves fit inside the lane gutters. Older free placements still use the expanding layout. */
internal fun arrangeAndroidPcb(
    order: List<RouteLayoutNode>, socketCount: Int, mounts: Map<String, BoardShift>, panelHeight: (String, Float) -> Float,
): RouteBoardLayout {
    val wide = mounts.filterValues { abs(it.x) > RouteBoardLayout.MOUNT_TRAVEL_X || abs(it.y) > RouteBoardLayout.MOUNT_TRAVEL_Y }
    val board = RouteBoardLayout.arrange(order, null, socketCount, compact = true, mounted = wide, panelHeight = panelHeight)
    if (wide.size == mounts.size) return board
    return board.copy(rules = board.rules.mapValues { (id, part) ->
        val shift = mounts[id]?.takeIf { id !in wide } ?: return@mapValues part
        part.copy(x = part.x + shift.x, y = part.y + shift.y.coerceAtLeast(-UP_CLEARANCE))
    })
}
