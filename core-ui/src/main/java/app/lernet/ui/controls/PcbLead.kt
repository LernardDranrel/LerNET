package app.lernet.ui.controls

import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Shortest unblocked candidate through the channels between components. Coordinates are in board units. */
fun routePcbCopper(from: Rect, to: Rect, others: List<Rect>, fromInput: Boolean, toSocket: Boolean): List<Offset> {
    if (from == to) return emptyList()
    val delta = to.center - from.center
    val right = delta.x > 0f
    val down = delta.y > 0f
    val vertical = fromInput || toSocket || abs(delta.y) >= abs(delta.x) * .8f
    val lead = 16f
    val start = contact(from, vertical, right, down)
    val end = contact(to, vertical, !right, !down)
    val displacement = if (vertical) Offset(0f, if (down) lead else -lead) else Offset(if (right) lead else -lead, 0f)
    val walls = others.filter { it != from && it != to }.map { it.inflate(7f) }
    return pcbTrack(PcbLead(from, start, start + displacement), PcbLead(to, end, end - displacement), lead, walls)
}

private fun contact(card: Rect, vertical: Boolean, right: Boolean, down: Boolean): Offset = if (vertical) {
    Offset(card.center.x, if (down) card.bottom - 4f else card.top + 4f)
} else {
    Offset(if (right) card.right - 4f else card.left + 4f, card.center.y)
}

internal data class PcbLead(val card: Rect, val contact: Offset, val tip: Offset)

/** Choose the shortest right-angle path between the two lead ends, penalizing obstructed segments. */
internal fun pcbTrack(
    start: PcbLead,
    end: PcbLead,
    lead: Float,
    walls: List<Rect>,
): List<Offset> {
    val (from, a, q) = start
    val (to, b, r) = end
    val frame = (walls + from + to).reduce { one, two ->
        Rect(min(one.left, two.left), min(one.top, two.top), max(one.right, two.right), max(one.bottom, two.bottom))
    }
    val xs = (
        listOf(q.x, r.x, (q.x + r.x) / 2f, frame.left - lead, frame.right + lead) +
            walls.flatMap { listOf(it.left, it.right) }
        ).distinct().sortedBy { abs(it - (q.x + r.x) / 2f) }.take(18)
    val ys = (
        listOf(q.y, r.y, (q.y + r.y) / 2f, frame.top - lead, frame.bottom + lead) +
            walls.flatMap { listOf(it.top, it.bottom) }
        ).distinct().sortedBy { abs(it - (q.y + r.y) / 2f) }.take(18)
    fun cost(points: List<Offset>): Float = points.zipWithNext().sumOf { (s, e) ->
        val loX = min(s.x, e.x)
        val hiX = max(s.x, e.x)
        val loY = min(s.y, e.y)
        val hiY = max(s.y, e.y)
        val hits = walls.count { w -> loX < w.right && hiX > w.left && loY < w.bottom && hiY > w.top }
        (abs(s.x - e.x) + abs(s.y - e.y) + hits * 10000f).toDouble()
    }.toFloat()
    val candidates = buildList {
        for (x in xs) add(listOf(q, Offset(x, q.y), Offset(x, r.y), r))
        for (y in ys) add(listOf(q, Offset(q.x, y), Offset(r.x, y), r))
        if (size <= 36) {
            for (x in xs.take(6)) {
                for (y in ys.take(6)) {
                    add(listOf(q, Offset(x, q.y), Offset(x, y), Offset(r.x, y), r))
                    add(listOf(q, Offset(q.x, y), Offset(x, y), Offset(x, r.y), r))
                }
            }
        }
    }
    return (listOf(a) + candidates.minBy(::cost) + b).fold(mutableListOf()) { path, next ->
        if (path.lastOrNull() != next) path.add(next)
        path
    }
}
