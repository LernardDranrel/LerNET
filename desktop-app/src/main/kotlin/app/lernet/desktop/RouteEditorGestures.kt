package app.lernet.desktop

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.dp

private fun PointerEvent.dragPointer(id: PointerId): PointerInputChange? {
    val pointer = changes.singleOrNull { it.id == id } ?: return null
    if (pointer.isConsumed || changes.any { it.id != id && it.pressed }) return null
    return pointer.takeIf { !it.pressed || buttons.isPrimaryPressed }
}

/** Drag callbacks use viewport pixels, including when a node is scaled. Cancellation never commits a drop. */
/** Touch, pen, trackpad scroll and a normal drag always stay with the board. */
@Composable
internal fun Modifier.mountDrag(
    key: String,
    zoom: Float,
    start: () -> Unit,
    move: (Offset) -> Unit,
    finish: (Boolean) -> Unit,
): Modifier {
    val begin by rememberUpdatedState(start)
    val adjust by rememberUpdatedState(move)
    val stop by rememberUpdatedState(finish)
    val scale by rememberUpdatedState(zoom)
    return pointerInput(key) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.type != PointerType.Mouse || !currentEvent.buttons.isPrimaryPressed || down.isConsumed) {
                return@awaitEachGesture
            }
            var moved = false
            var complete = false
            var pending = Offset.Zero
            try {
                while (!complete) {
                    // Stay on the same pass. Main would give us this press again, already consumed by selectable.
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pointer = event.dragPointer(down.id) ?: break
                    if (!pointer.pressed) {
                        if (moved) pointer.consume()
                        complete = true
                    } else {
                        pending += (pointer.position - pointer.previousPosition) * scale
                        if (moved || pending.getDistance() >= 4.dp.toPx()) {
                            pointer.consume()
                            if (!moved) begin()
                            moved = true
                            adjust(pending)
                            pending = Offset.Zero
                        }
                    }
                }
            } finally {
                if (moved) stop(complete)
            }
        }
    }
}

@Composable
internal fun Modifier.routeEditorDrag(
    key: Any,
    zoom: Float = 1f,
    onStart: (Offset) -> Unit = {},
    onDrag: (Offset) -> Unit,
    onEnd: () -> Unit = {},
    onCancel: () -> Unit = {},
): Modifier {
    val start by rememberUpdatedState(onStart)
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onEnd)
    val cancel by rememberUpdatedState(onCancel)
    val scale by rememberUpdatedState(zoom)
    return pointerInput(key) {
        detectDragGestures(onDragStart = { start(it * scale) }, onDragEnd = { end() }, onDragCancel = { cancel() }) { change, delta ->
            change.consume()
            drag(delta * scale)
        }
    }
}

internal fun LayoutCoordinates.routeEditorBounds(): Rect = Rect(
    localToWindow(Offset.Zero),
    localToWindow(Offset(size.width.toFloat(), size.height.toFloat())),
)
