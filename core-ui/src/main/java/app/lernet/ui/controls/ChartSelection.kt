package app.lernet.ui.controls

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import kotlin.math.abs
import kotlin.math.roundToInt

internal class ChartReadout(val tag: String, val name: String, val state: String? = null)

/**
 * The tape, time series and period charts share keyboard and accessibility behavior.
 * A tap or horizontal drag selects an item. Vertical drags still scroll the containing page.
 * [locate] maps an uneven time axis. Otherwise all columns have the same width.
 */
@Composable
internal fun Modifier.seekChart(
    source: Any,
    index: Int,
    last: Int,
    readout: ChartReadout,
    locate: ((x: Float, width: Float) -> Int)? = null,
    change: (Int) -> Unit,
): Modifier {
    val seek by rememberUpdatedState(change)
    val hit by rememberUpdatedState(locate)
    return testTag(readout.tag).semantics {
        contentDescription = readout.name
        stateDescription = readout.state ?: "${index + 1} из ${last + 1}"
        progressBarRangeInfo = ProgressBarRangeInfo(index.toFloat(), 0f..last.toFloat(), (last - 1).coerceAtLeast(0))
        if (last > 0) {
            setProgress { requested ->
                if (!requested.isFinite()) return@setProgress false
                seek(requested.roundToInt().coerceIn(0, last))
                true
            }
        }
    }.onKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
        val target = when (event.key) {
            Key.DirectionLeft -> index - 1
            Key.DirectionRight -> index + 1
            Key.MoveHome -> 0
            Key.MoveEnd -> last
            else -> return@onKeyEvent false
        }
        seek(target.coerceIn(0, last))
        true
    }.focusable().pointerInput(source, last) {
        awaitEachGesture {
            val down = awaitFirstDown()
            var dragging = false
            do {
                val pointer = awaitPointerEvent().changes.singleOrNull() ?: return@awaitEachGesture
                if (pointer.id != down.id || pointer.isConsumed) return@awaitEachGesture
                val delta = pointer.position - down.position
                if (!dragging && delta.getDistance() > viewConfiguration.touchSlop) {
                    if (abs(delta.y) >= abs(delta.x)) return@awaitEachGesture
                    dragging = true
                }
                if (dragging || !pointer.pressed) {
                    val width = size.width.coerceAtLeast(1).toFloat()
                    val x = pointer.position.x
                    val item = hit?.invoke(x, width) ?: (x / width * (last + 1)).toInt()
                    seek(item.coerceIn(0, last))
                    pointer.consume()
                }
            } while (pointer.pressed)
        }
    }
}
