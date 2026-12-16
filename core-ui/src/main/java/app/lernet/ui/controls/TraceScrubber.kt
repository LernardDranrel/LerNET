package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

@Composable
internal fun TraceScrubber(value: Float, count: Float, enabled: Boolean, change: (Float) -> Unit, modifier: Modifier = Modifier) {
    val seek by rememberUpdatedState(change)
    val range = 0f..count
    Canvas(
        modifier.height(44.dp).testTag("trace_seek").semantics {
            contentDescription = "Ход записи"
            progressBarRangeInfo = ProgressBarRangeInfo(value, range, (count.toInt() - 1).coerceAtLeast(0))
            if (enabled) {
                setProgress { requested ->
                    if (!requested.isFinite()) {
                        false
                    } else {
                        seek(requested.coerceIn(range))
                        true
                    }
                }
            } else {
                disabled()
            }
        }.onKeyEvent { event ->
            if (!enabled || event.type != KeyEventType.KeyDown) return@onKeyEvent false
            val next = when (event.key) {
                Key.DirectionLeft -> ceil(value) - 1
                Key.DirectionRight -> floor(value) + 1
                Key.MoveHome -> 0f
                Key.MoveEnd -> count
                else -> return@onKeyEvent false
            }
            seek(next.coerceIn(range))
            true
        }.focusable(enabled).pointerInput(count, enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                val margin = 9.dp.toPx()
                fun scrub(x: Float) = seek(((x - margin) / (size.width - 2 * margin).coerceAtLeast(1f)).coerceIn(0f, 1f) * count)
                var dragging = false
                while (true) {
                    val event = awaitPointerEvent()
                    val pointer = event.changes.find { it.id == down.id } ?: break
                    if (pointer.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                    val delta = pointer.position - down.position
                    if (!dragging && delta.getDistance() >= viewConfiguration.touchSlop) {
                        if (abs(delta.y) >= abs(delta.x)) break
                        dragging = true
                    }
                    if (dragging || !pointer.pressed) {
                        scrub(pointer.position.x)
                        pointer.consume()
                    }
                    if (!pointer.pressed) break
                }
            }
        }
    ) {
        val margin = 9.dp.toPx()
        val width = (size.width - 2f * margin).coerceAtLeast(0f)
        val start = Offset(margin, center.y - 5.dp.toPx())
        val height = 10.dp.toPx()
        val corner = CornerRadius(3.dp.toPx())
        drawRoundRect(Color(0xff101c1b), start, Size(width, height), corner)
        drawRoundRect(LightGuide.rim, start, Size(width, height), corner, style = Stroke(1.dp.toPx()))
        val stops = count.toInt().coerceIn(1, 24)
        for (index in 1 until stops) {
            val x = margin + width * index / stops
            drawLine(LightGuide.rim, Offset(x, center.y - 1.dp.toPx()), Offset(x, center.y + 2.dp.toPx()), 1.dp.toPx())
        }
        val x = margin + width * (value / count).coerceIn(0f, 1f)
        val capHeight = 17.dp.toPx()
        val capWidth = 14.dp.toPx()
        val top = center.y - capHeight / 2f
        val bottom = top + capHeight
        val cap = Offset(x - capWidth / 2f, top)
        drawRoundRect(
            Brush.verticalGradient(listOf(Color(0xffe6d5aa), Color(0xffac946a), Color(0xff716348)), top, bottom),
            cap, Size(capWidth, capHeight), corner
        )
        for (i in -1..1) {
            val notch = x + i * 2.7.dp.toPx()
            drawLine(Color(0x7560523b), Offset(notch, top + 3.dp.toPx()), Offset(notch, bottom - 3.dp.toPx()), 1.dp.toPx())
        }
    }
}
