package app.lernet.ui.controls

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerInputScope
import kotlin.math.abs

/** Select on tap or horizontal drag. Leave vertical scroll and multi-touch to the parent. */
internal suspend fun PointerInputScope.horizontalSeek(seek: (x: Float, width: Float) -> Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        var dragging = false
        do {
            val pointer = awaitPointerEvent().changes.singleOrNull() ?: return@awaitEachGesture
            if (pointer.id != down.id || pointer.isConsumed) return@awaitEachGesture
            val delta = pointer.position - down.position
            if (!dragging && delta.getDistance() >= viewConfiguration.touchSlop) {
                if (abs(delta.y) >= abs(delta.x)) return@awaitEachGesture
                dragging = true
            }
            if (dragging || !pointer.pressed) {
                seek(pointer.position.x, size.width.coerceAtLeast(1).toFloat())
                pointer.consume()
            }
        } while (pointer.pressed)
    }
}
