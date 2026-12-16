package app.lernet.ui.controls

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.lernet.ui.routes.RouteMapHop

/** Restore the cursor and the inspected hop, but never start playback after recreation. */
@Composable
internal fun rememberTracePlayer(target: String): TracePlayer {
    val position = rememberSaveable(target) { mutableFloatStateOf(Float.POSITIVE_INFINITY) }
    val choice = rememberSaveable(target) { mutableStateOf<Int?>(null) }
    return remember(target) { TracePlayer(position, choice) }
}

internal class TracePlayer(positionState: MutableFloatState, choice: MutableState<Int?>) {
    var position by positionState
    var playing by mutableStateOf(false)
    var userChoice by choice

    fun choose(hop: RouteMapHop) {
        playing = false
        position = Float.POSITIVE_INFINITY
        userChoice = hop.number
    }

    fun seek(cursor: Float) {
        playing = false
        position = cursor
        userChoice = null
    }

    fun toggle(frame: TraceFrame, reduced: Boolean) {
        when {
            reduced -> {
                position = frame.maximum
                userChoice = frame.mapped.lastOrNull()?.number
            }
            playing -> playing = false
            else -> {
                position = if (frame.playhead >= frame.maximum) 0f else frame.playhead
                userChoice = null
                playing = true
            }
        }
    }
}
