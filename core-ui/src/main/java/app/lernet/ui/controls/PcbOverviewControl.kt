package app.lernet.ui.controls

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** One explicit aim should reach a readable module, even with the whole tree fitted. */
fun pcbOverviewScale(current: Float, widthDp: Float): Float =
    maxOf(current, (widthDp / 365f).coerceIn(.60f, .92f))

/** Dragging the viewport on the overview must never arm a loose module or modify the board. */
@Composable
fun Modifier.pcbOverviewControl(
    label: String,
    fitLabel: String,
    fit: () -> Unit,
    step: (Offset) -> Unit,
    aim: (Offset, Size) -> Unit,
): Modifier {
    var focused by remember { mutableStateOf(false) }
    val navigate by rememberUpdatedState(aim)
    return this.testTag("branch-map-overview")
        .then(if (focused) Modifier.border(2.dp, LightGuide.accent, RoundedCornerShape(4.dp)) else Modifier)
        .onFocusChanged { focused = it.isFocused }
        .overviewKeys(fit, step)
        .semantics {
            role = Role.Button
            contentDescription = label
            onClick(fitLabel) {
                fit()
                true
            }
            customActions = cameraMoves.map { move ->
                CustomAccessibilityAction(move.label) {
                    step(move.delta)
                    true
                }
            }
        }.focusable()
        .pointerInput(Unit) {
            awaitEachGesture {
                val start = awaitFirstDown()
                val surface = Size(size.width.toFloat(), size.height.toFloat())
                if (surface.width <= 0f || surface.height <= 0f) return@awaitEachGesture
                start.consume()
                var dragging = false
                do {
                    val pointer = awaitPointerEvent().changes.singleOrNull() ?: return@awaitEachGesture
                    if (pointer.id != start.id || pointer.isConsumed) return@awaitEachGesture
                    if ((pointer.position - start.position).getDistance() >= viewConfiguration.touchSlop) dragging = true
                    if (dragging || !pointer.pressed) {
                        navigate(
                            Offset(
                                pointer.position.x.coerceIn(0f, surface.width),
                                pointer.position.y.coerceIn(0f, surface.height)
                            ),
                            surface
                        )
                        pointer.consume()
                    }
                } while (pointer.pressed)
            }
        }
}

private data class CameraMove(val key: Key, val label: String, val delta: Offset)

private val cameraMoves = listOf(
    CameraMove(Key.DirectionLeft, "Камера влево", Offset(-1f, 0f)),
    CameraMove(Key.DirectionRight, "Камера вправо", Offset(1f, 0f)),
    CameraMove(Key.DirectionUp, "Камера вверх", Offset(0f, -1f)),
    CameraMove(Key.DirectionDown, "Камера вниз", Offset(0f, 1f)),
)

private fun Modifier.overviewKeys(fit: () -> Unit, step: (Offset) -> Unit): Modifier = onPreviewKeyEvent { event ->
    if (event.type != KeyEventType.KeyDown || event.isCtrlPressed || event.isAltPressed) return@onPreviewKeyEvent false
    when (event.key) {
        Key.Enter, Key.NumPadEnter, Key.Spacebar -> fit()
        else -> {
            val move = cameraMoves.firstOrNull { it.key == event.key } ?: return@onPreviewKeyEvent false
            step(move.delta)
        }
    }
    true
}
