package app.lernet.desktop

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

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
            val gesture = LibraryGesture(down, source, threshold, viewConfiguration.longPressTimeoutMillis)
            try {
                while (!gesture.finished) {
                    gesture.receive(awaitPointerEvent(), start, update, release)
                }
            } finally {
                if (gesture.moving) abort()
            }
        }
    }
}

/** The first pointer owns the drag. A second pointer or a scroll cancels it without committing a drop. */
private class LibraryGesture(
    private val down: PointerInputChange,
    private val source: LibraryGrip,
    private val threshold: Float,
    private val holdMs: Long,
) {
    var moving = false
        private set
    var finished = false
        private set

    fun receive(
        event: PointerEvent,
        start: (LibraryGrip, Offset) -> Unit,
        update: (Offset) -> Unit,
        release: (Offset) -> Unit,
    ) {
        val point = event.changes.firstOrNull { it.id == down.id }
        when {
            point == null || event.changes.any { it.id != down.id && it.pressed } -> finished = true
            !point.pressed -> finish(point, release)
            point.isConsumed -> finished = true
            moving || canStart(point) -> {
                if (!moving) {
                    start(source, down.position)
                    moving = true
                }
                point.consume()
                update(point.position)
            }
        }
    }

    private fun canStart(point: PointerInputChange): Boolean {
        if ((point.position - down.position).getDistance() < threshold) return false
        if (down.type == PointerType.Mouse || point.uptimeMillis - down.uptimeMillis >= holdMs) return true
        finished = true
        return false
    }

    private fun finish(point: PointerInputChange, release: (Offset) -> Unit) {
        finished = true
        if (moving) {
            point.consume()
            release(point.position)
            moving = false
        }
    }
}
