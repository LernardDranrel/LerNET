package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.routing.RouteStep
import app.lernet.routing.RouteSteps

@Composable
fun RouteHistoryKeys(steps: RouteSteps, enabled: Boolean, compact: Boolean = false, change: (RouteStep) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val size = if (compact) 40.dp else 48.dp
        InstrumentIconKey(
            { change(RouteStep.UNDO) }, Modifier.size(size).testTag("routes_undo"),
            enabled = enabled && steps.undo > 0
        ) {
            KeyIcon(KeyGlyph.Undo, description = "Отменить правку")
        }
        InstrumentIconKey(
            { change(RouteStep.REDO) }, Modifier.size(size).testTag("routes_redo"),
            enabled = enabled && steps.redo > 0
        ) {
            KeyIcon(KeyGlyph.Redo, description = "Вернуть правку")
        }
    }
}

/** Bubble after the focused field, so its native text editing always wins. */
@Composable
fun Modifier.routeHistoryShortcuts(steps: RouteSteps, enabled: Boolean, change: (RouteStep) -> Unit): Modifier {
    if (!enabled || !steps.available) return this
    val board = remember { FocusRequester() }
    val inside = remember { mutableStateOf(false) }
    // A mouse edit may replace the focused inspector. Keep shortcuts on the board
    // without replacing a field's own focus while the user is typing.
    LaunchedEffect(Unit) { if (!inside.value) board.requestFocus() }
    return onKeyEvent { event ->
        val direction = event.historyStep(steps) ?: return@onKeyEvent false
        // Undo or redo may disable the very button that owns focus.
        board.requestFocus()
        change(direction)
        true
    }.focusRequester(board).onFocusChanged { inside.value = it.hasFocus }.focusTarget()
}

private fun KeyEvent.historyStep(steps: RouteSteps): RouteStep? {
    if (type != KeyEventType.KeyDown || !isCtrlPressed || isAltPressed || isMetaPressed) return null
    val undo = key == Key.Z && !isShiftPressed
    val redo = (key == Key.Z && isShiftPressed) || (key == Key.Y && !isShiftPressed)
    return when {
        undo && steps.undo > 0 -> RouteStep.UNDO
        redo && steps.redo > 0 -> RouteStep.REDO
        else -> null
    }
}
