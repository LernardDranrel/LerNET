package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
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
    return semantics {
        onLongClick(label) {
            latest()
            true
        }
    }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val down = event.contextPress() ?: continue
                val secondary = event.buttons.isSecondaryPressed
                if (secondary) down.consume()
                if (awaitContextRelease(down, secondary)) latest()
            }
        }
    }
}

private fun PointerEvent.contextPress(): PointerInputChange? {
    if (type != PointerEventType.Press) return null
    return changes.firstOrNull()?.takeIf { buttons.isSecondaryPressed || it.type == PointerType.Touch }
}

// Open on release so a held move remains a drag and the popup cannot eat its opening click.
private suspend fun AwaitPointerEventScope.awaitContextRelease(down: PointerInputChange, secondary: Boolean): Boolean {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val point = event.changes.firstOrNull { it.id == down.id } ?: return false
        val multiTouch = event.changes.any { it.id != down.id && it.pressed }
        if (multiTouch || (point.position - down.position).getDistance() > viewConfiguration.touchSlop) return false
        if (event.type == PointerEventType.Release) {
            val held = point.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis
            val showMenu = if (secondary) !event.buttons.isSecondaryPressed else held && !point.pressed
            if (showMenu) point.consume()
            return showMenu
        }
    }
}

/** Place the keys next to the selected part at the application's touch target size. */
@Composable
fun PcbPartControls(
    bounds: Rect,
    viewport: IntSize,
    actions: Int,
    menuOpen: Boolean,
    modifier: Modifier = Modifier,
    avoid: Collection<Rect> = emptyList(),
    content: @Composable () -> Unit
) {
    val screen = Rect(Offset.Zero, Size(viewport.width.toFloat(), viewport.height.toFloat()))
    if (screen.isEmpty || (!menuOpen && !screen.overlaps(bounds))) return
    val length = (42 * actions + 4 * (actions - 1) + 6).dp
    val (longSide, shortSide, margin) = with(LocalDensity.current) { Triple(length.toPx(), 48.dp.toPx(), 6.dp.toPx()) }
    val across = pcbPartControlsPosition(bounds, screen, Size(longSide, shortSide), margin, avoid)
    val down = if (across.obstruction > 0) {
        pcbPartControlsPosition(bounds, screen, Size(shortSide, longSide), margin, avoid)
    } else {
        across
    }
    val vertical = down.obstruction < across.obstruction
    val position = if (vertical) down.point else across.point
    val shape = InstrumentShapes.small
    val tray = modifier.offset {
        IntOffset(position.x.roundToInt(), position.y.roundToInt())
    }.background(LightGuide.well, shape).border(1.dp, LightGuide.rim, shape).padding(3.dp)
    if (vertical) {
        Column(tray, verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            content()
        }
    } else {
        Row(tray, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            content()
        }
    }
}

private data class PcbControlsMount(val point: Offset, val obstruction: Float)

private fun pcbPartControlsPosition(
    part: Rect,
    screen: Rect,
    size: Size,
    gap: Float,
    avoid: Collection<Rect>
): PcbControlsMount {
    val center = part.center.x - size.width / 2f
    val right = part.right + gap
    val left = part.left - size.width - gap
    val bottom = part.bottom + gap
    val positions = listOf(
        Offset(center, bottom), Offset(right, part.top), Offset(left, part.top),
        Offset(center, part.top - size.height - gap), Offset(right, part.bottom - size.height),
        Offset(left, part.bottom - size.height), Offset(right, bottom), Offset(left, bottom),
        Offset(screen.right - size.width - gap, screen.top + gap),
        Offset(screen.left + gap, screen.top + gap),
    )
    val rightLimit = (screen.right - size.width - gap).coerceAtLeast(gap)
    val bottomLimit = (screen.bottom - size.height - gap).coerceAtLeast(gap)
    fun overlap(frame: Rect, other: Rect): Float {
        val shared = frame.intersect(other)
        return if (shared.isEmpty) 0f else shared.width * shared.height
    }
    return positions.map { startingPoint ->
        val point = Offset(startingPoint.x.coerceIn(gap, rightLimit), startingPoint.y.coerceIn(gap, bottomLimit))
        val frame = Rect(point, size)
        PcbControlsMount(point, overlap(frame, part) * 3f + avoid.fold(0f) { sum, card -> sum + overlap(frame, card) })
    }.minBy(PcbControlsMount::obstruction)
}
