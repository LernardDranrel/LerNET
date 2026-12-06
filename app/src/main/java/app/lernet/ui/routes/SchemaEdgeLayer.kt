package app.lernet.ui.routes

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import app.lernet.R
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.pcbPointAt
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.theme.LerNetDimens
import kotlin.math.roundToInt

@Composable
internal fun Modifier.pcbEdgeInput(
    cards: List<Rect>, paths: Map<SchemaEdge, List<Offset>>, panning: Boolean,
    selected: SchemaEdge?, onSelect: (SchemaEdge?) -> Unit,
): Modifier {
    val latestCards by rememberUpdatedState(cards)
    val latestPaths by rememberUpdatedState(paths)
    val latestPanning by rememberUpdatedState(panning)
    val latestSelected by rememberUpdatedState(selected)
    val latestSelect by rememberUpdatedState(onSelect)
    return pointerInput(Unit) {
        val side = LerNetDimens.iconButtonSize.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
            if (latestPanning || down.isConsumed) return@awaitEachGesture
            val touch = down.position
            val breakCenter = latestSelected?.let(latestPaths::get)?.let { pcbPointAt(it, .5f) }
            if (breakCenter != null && Rect(center = breakCenter, radius = side / 2f).contains(touch)) return@awaitEachGesture
            if (latestCards.any { it.contains(touch) }) return@awaitEachGesture
            var nearest = side / 2f
            var hit: SchemaEdge? = null
            for ((edge, points) in latestPaths) {
                for (i in 1..points.lastIndex) {
                    val a = points[i - 1]
                    val delta = points[i] - a
                    val lengthSquared = delta.x * delta.x + delta.y * delta.y
                    if (lengthSquared <= .01f) continue
                    val projection = ((touch.x - a.x) * delta.x + (touch.y - a.y) * delta.y) / lengthSquared
                    val distance = (touch - (a + delta * projection.coerceIn(0f, 1f))).getDistance()
                    if (distance < nearest) {
                        nearest = distance
                        hit = edge
                    }
                }
            }
            var isTap = true
            do {
                val event = awaitPointerEvent(PointerEventPass.Final)
                if (event.changes.size > 1 || event.changes.any { (it.position - touch).getDistance() > viewConfiguration.touchSlop }) {
                    isTap = false
                }
            } while (event.changes.any { it.pressed })
            if (isTap) latestSelect(hit)
        }
    }
}

@Composable
internal fun PcbEdgeBreakButton(edge: SchemaEdge, path: List<Offset>, onBreak: (SchemaEdge) -> Unit) {
    val at = pcbPointAt(path, .5f) ?: return
    val side = LerNetDimens.iconButtonSize
    InstrumentIconKey({ onBreak(edge) }, Modifier.offset {
        val half = side.toPx() / 2f
        IntOffset((at.x - half).roundToInt(), (at.y - half).roundToInt())
    }) {
        Icon(LerNetSymbols.close(), stringResource(R.string.edge_break), tint = MaterialTheme.colorScheme.error)
    }
}
