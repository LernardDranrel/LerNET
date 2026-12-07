package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun Modifier.pcbContextMenu(onOpen: (() -> Unit)?, label: String = "Команды платы"): Modifier {
    if (onOpen == null) return this
    val latest by rememberUpdatedState(onOpen)
    return semantics { onLongClick(label) { latest(); true } }.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (currentEvent.buttons.isSecondaryPressed) {
                down.consume()
                latest()
            } else if (down.type == PointerType.Touch) {
                // Distinguish a stationary hold from a drag, a pan or a pinch using the actual event times.
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val touch = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (event.changes.any { it.id != down.id && it.pressed } ||
                        (touch.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                    if (!touch.pressed) {
                        if (touch.previousPressed && touch.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) {
                            touch.consume()
                            latest()
                        }
                        break
                    }
                }
            }
        }
    }
}

/** Place the keys next to the selected part at the application's touch target size. */
@Composable
fun PcbPartControls(bounds: Rect, viewport: IntSize, actions: Int, menuOpen: Boolean, modifier: Modifier = Modifier,
    avoid: Collection<Rect> = emptyList(),
    content: @Composable RowScope.() -> Unit) {
    val screen = Rect(Offset.Zero, Size(viewport.width.toFloat(), viewport.height.toFloat()))
    if (screen.isEmpty || (!menuOpen && !screen.overlaps(bounds))) return
    val width = (42 * actions + 4 * (actions - 1) + 6).dp
    val shape = InstrumentShapes.small
    Row(modifier.offset {
        val margin = 6.dp.toPx()
        val height = 50.dp.toPx()
        val footprint = Size(width.toPx(), height)
        val position = pcbPartControlsPosition(bounds, screen, footprint, margin, avoid)
        IntOffset(position.x.roundToInt(), position.y.roundToInt())
    }.background(LightGuide.well, shape).border(1.dp, LightGuide.rim, shape).padding(3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), content = content)
}

private fun pcbPartControlsPosition(part: Rect, screen: Rect, size: Size, gap: Float,
    avoid: Collection<Rect>): Offset {
    val center = part.center.x - size.width / 2f
    val right = part.right + gap
    val left = part.left - size.width - gap
    val bottom = part.bottom + gap
    val positions = listOf(
        Offset(center, bottom), Offset(right, part.top), Offset(left, part.top),
        Offset(center, part.top - size.height - gap), Offset(right, part.bottom - size.height),
        Offset(left, part.bottom - size.height), Offset(screen.right - size.width - gap, screen.top + gap),
        Offset(screen.left + gap, screen.top + gap),
    )
    val rightLimit = (screen.right - size.width - gap).coerceAtLeast(gap)
    val bottomLimit = (screen.bottom - size.height - gap).coerceAtLeast(gap)
    fun overlap(frame: Rect, other: Rect): Float {
        val shared = frame.intersect(other)
        return if (shared.isEmpty) 0f else shared.width * shared.height
    }
    return positions.map { Offset(it.x.coerceIn(gap, rightLimit), it.y.coerceIn(gap, bottomLimit)) }.minBy { point ->
        val frame = Rect(point, size)
        overlap(frame, part) * 2f + avoid.fold(0f) { sum, card -> sum + overlap(frame, card) }
    }
}
