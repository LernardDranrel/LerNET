package app.lernet.ui.controls

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Copper tracks can share a trunk. Never choose between coincident segments by declaration order. */
fun <E : Any> pcbWireHits(
    touch: Offset,
    paths: Map<E, List<Offset>>,
    radius: Float,
    tolerance: Float,
): List<E> {
    var nearest = radius
    val candidates = mutableListOf<Pair<E, Float>>()
    for ((edge, points) in paths) {
        var distance = radius
        for (i in 1..points.lastIndex) {
            val a = points[i - 1]
            val delta = points[i] - a
            val lengthSquared = delta.x * delta.x + delta.y * delta.y
            if (lengthSquared <= .01f) continue
            val projection = ((touch.x - a.x) * delta.x + (touch.y - a.y) * delta.y) / lengthSquared
            distance = minOf(distance, (touch - (a + delta * projection.coerceIn(0f, 1f))).getDistance())
        }
        if (distance < radius && distance <= nearest + tolerance) {
            nearest = minOf(nearest, distance)
            candidates += edge to distance
        }
    }
    return candidates.filter { it.second <= nearest + tolerance }.sortedBy { it.second }.map { it.first }
}

/** Listen after child controls have seen the down event. Never select through a component or after panning. */
@Composable
fun <E : Any> Modifier.pcbEdgeInput(
    cards: List<Rect>,
    paths: Map<E, List<Offset>>,
    panning: Boolean,
    selected: E?,
    side: Dp,
    board: Any?,
    onSelect: (List<E>) -> Unit,
): Modifier {
    val latestCards by rememberUpdatedState(cards)
    val latestPaths by rememberUpdatedState(paths)
    val latestPanning by rememberUpdatedState(panning)
    val latestSelected by rememberUpdatedState(selected)
    val latestSelect by rememberUpdatedState(onSelect)
    return pointerInput(board, side) {
        val size = side.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
            if (latestPanning || down.isConsumed) return@awaitEachGesture
            val touch = down.position
            val breakCenter = latestSelected?.let(latestPaths::get)?.let { pcbPointAt(it, .5f) }
            if (breakCenter != null && Rect(center = breakCenter, radius = size / 2f).contains(touch)) return@awaitEachGesture
            if (latestCards.any { it.contains(touch) }) return@awaitEachGesture
            val pathsAtDown = latestPaths
            var isTap = true
            do {
                val event = awaitPointerEvent(PointerEventPass.Final)
                if (event.changes.size > 1 || event.changes.any { (it.position - touch).getDistance() > viewConfiguration.touchSlop }) {
                    isTap = false
                }
            } while (event.changes.any { it.pressed })
            if (isTap && !latestPanning && pathsAtDown == latestPaths) {
                latestSelect(pcbWireHits(touch, pathsAtDown, size / 2f, 3.dp.toPx()))
            }
        }
    }
}

@Composable
fun PcbConnectionBreak(
    path: List<Offset>,
    side: Dp,
    onBreak: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val at = pcbPointAt(path, .5f) ?: return
    InstrumentIconKey(
        onBreak,
        Modifier.offset {
            val half = side.toPx() / 2f
            IntOffset((at.x - half).roundToInt(), (at.y - half).roundToInt())
        }.size(side).testTag("pcb-edge-break"),
        content = icon
    )
}

/** Keep the action reachable even if the midpoint is off screen after a pan or zoom. */
@Composable
fun SelectedWireBar(
    label: String,
    onBreak: () -> Unit,
    clear: () -> Unit,
    modifier: Modifier = Modifier,
    deselectLabel: String = "Снять выделение",
    actionLabel: String = "Отсоединить",
) {
    Row(
        modifier.widthIn(max = 544.dp).instrumentGlass().padding(4.dp).testTag("wire_selected"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        InstrumentIconKey(clear, Modifier.testTag("wire_unselect")) {
            KeyIcon(KeyGlyph.Close, description = deselectLabel)
        }
        Text(
            label, Modifier.weight(1f).testTag("wire_selected_path"), style = MaterialTheme.typography.bodyMedium,
            color = LightGuide.ink, maxLines = 3, overflow = TextOverflow.Ellipsis
        )
        InstrumentAuxKey(onBreak, Modifier.testTag("wire_selected_break")) {
            Text(actionLabel)
        }
    }
}
