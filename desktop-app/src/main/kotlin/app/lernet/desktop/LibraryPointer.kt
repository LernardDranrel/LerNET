package app.lernet.desktop

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

internal data class LibraryGrip(val id: String, val folder: Boolean)

/** Observe on the fixed shelf so scrolling a source row out of view cannot finish the drag. */
@Composable
internal fun Modifier.libraryPointer(
    sourceAt: (Offset) -> LibraryGrip?,
    begin: (LibraryGrip, Offset) -> Unit,
    move: (Offset) -> Unit,
    finish: (Offset) -> Unit,
    cancel: () -> Unit,
): Modifier {
    val hit by rememberUpdatedState(sourceAt)
    val start by rememberUpdatedState(begin)
    val update by rememberUpdatedState(move)
    val release by rememberUpdatedState(finish)
    val abort by rememberUpdatedState(cancel)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val mouse = down.type == PointerType.Mouse
            if (mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            val source = hit(down.position) ?: return@awaitEachGesture
            val threshold = if (mouse) 8.dp.toPx() else maxOf(8.dp.toPx(), viewConfiguration.touchSlop)
            var moving = false
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val point = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (event.changes.any { it.id != down.id && it.pressed }) break
                    if (!point.pressed) {
                        if (moving) {
                            point.consume()
                            release(point.position)
                            moving = false
                        }
                        break
                    }
                    if (point.isConsumed) break
                    if (!moving) {
                        if ((point.position - down.position).getDistance() < threshold) continue
                        if (!mouse && point.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) break
                        start(source, down.position)
                        moving = true
                    }
                    point.consume()
                    update(point.position)
                }
            } finally {
                if (moving) abort()
            }
        }
    }
}
