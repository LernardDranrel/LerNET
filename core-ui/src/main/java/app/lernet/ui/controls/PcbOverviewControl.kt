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
    val left = Offset(-1f, 0f)
    val right = Offset(1f, 0f)
    val up = Offset(0f, -1f)
    val down = Offset(0f, 1f)
    return this.testTag("branch-map-overview")
        .then(if (focused) Modifier.border(2.dp, LightGuide.accent, RoundedCornerShape(4.dp)) else Modifier)
        .onFocusChanged { focused = it.isFocused }
        .onPreviewKeyEvent {
            if (it.type != KeyEventType.KeyDown || it.isCtrlPressed || it.isAltPressed) {
                false
            } else {
                when (it.key) {
                    Key.Enter, Key.NumPadEnter, Key.Spacebar -> fit()
                    Key.DirectionLeft -> step(left)
                    Key.DirectionRight -> step(right)
                    Key.DirectionUp -> step(up)
                    Key.DirectionDown -> step(down)
                    else -> return@onPreviewKeyEvent false
                }
                true
            }
        }
        .semantics {
            role = Role.Button
            contentDescription = label
            onClick(fitLabel) {
                fit()
                true
            }
            customActions = listOf(
                CustomAccessibilityAction("Камера влево") {
                    step(left)
                    true
                },
                CustomAccessibilityAction("Камера вправо") {
                    step(right)
                    true
                },
                CustomAccessibilityAction("Камера вверх") {
                    step(up)
                    true
                },
                CustomAccessibilityAction("Камера вниз") {
                    step(down)
                    true
                },
            )
        }.focusable()
        .pointerInput(Unit) {
            awaitEachGesture {
                val start = awaitFirstDown()
                val surface = Size(size.width.toFloat(), size.height.toFloat())
                if (surface.width <= 0f || surface.height <= 0f) return@awaitEachGesture
                start.consume()
                var dragging = false
                do {
                    val event = awaitPointerEvent()
                    if (event.changes.size != 1) break
                    val pointer = event.changes.single()
                    if (pointer.id != start.id || pointer.isConsumed) break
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
