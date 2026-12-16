package app.lernet.ui.controls

import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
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
import kotlin.math.roundToInt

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
        val target = readout.target(event.key, index, last) ?: return@onKeyEvent false
        seek(target)
        true
    }.focusable().pointerInput(source, last) {
        horizontalSeek { x, width ->
            val item = hit?.invoke(x, width) ?: (x / width * (last + 1)).toInt()
            seek(item.coerceIn(0, last))
        }
    }
}
