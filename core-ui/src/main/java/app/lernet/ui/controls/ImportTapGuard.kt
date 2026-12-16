package app.lernet.ui.controls

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass.Initial
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * A quick download can put Save or a different control under the pointer.
 * Match the second press of a double click in window coordinates, even if the
 * form moved. Other controls, keyboard and accessibility actions stay available.
 */
class ImportTapGuard {
    private var form: LayoutCoordinates? = null
    private var button: LayoutCoordinates? = null
    private var releasedAt = 0L
    private var point: Offset? = null

    val submit = Modifier.onGloballyPositioned { button = it }

    val surface = Modifier.onGloballyPositioned { form = it }.pointerInput(this) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = Initial)
            val layout = form?.takeIf { it.isAttached } ?: return@awaitEachGesture
            val start = layout.localToWindow(down.position)
            val previous = point
            point = null
            if (previous != null &&
                down.uptimeMillis - releasedAt in 0..viewConfiguration.doubleTapTimeoutMillis &&
                (start - previous).getDistance() <= 2 * viewConfiguration.touchSlop
            ) {
                point = previous
                releasedAt = down.uptimeMillis
                down.consume()
                return@awaitEachGesture
            }
            val key = button?.takeIf { it.isAttached }?.boundsInWindow() ?: return@awaitEachGesture
            if (start !in key) return@awaitEachGesture
            val up = waitForUpOrCancellation(Initial) ?: return@awaitEachGesture
            if (!layout.isAttached) return@awaitEachGesture
            val end = layout.localToWindow(up.position)
            if (end in key) {
                point = end
                releasedAt = up.uptimeMillis
            }
        }
    }
}
