package app.lernet.ui.controls

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

internal data class Detent(val from: Float, val to: Int)

/** Drag is only a preview. The editor receives a clamped, rounded octet on release. */
internal class DrumMotion {
    var drag by mutableStateOf<Float?>(null)
    var turn by mutableStateOf<Detent?>(null)
}

internal class DrumPosition(
    val number: Int,
    val position: Float,
    val moving: Boolean,
    val land: (Float, Int) -> Unit,
    val step: (Int) -> Unit,
)

@Composable
internal fun DrumMotion.reading(part: String, enabled: Boolean, onChange: (String) -> Unit): DrumPosition {
    val number = (part.toIntOrNull() ?: 0).coerceIn(0, 255)
    val reduced = LocalInstrumentMotionReduced.current
    val landing = enabled && !reduced && turn?.to?.toString() == part
    val position = drumPosition(turn, part, landing, number)
    val moving = drag != null || (landing && abs(position - number) > .001f)
    fun land(from: Float, target: Int) {
        val stop = target.coerceIn(0, 255)
        turn = if (!reduced && abs(from - stop) in .001f..2f) Detent(from, stop) else null
        if (stop.toString() != part) onChange(stop.toString())
    }
    return DrumPosition(number, position, moving, ::land) { delta ->
        land(position, (turn?.to ?: number) + delta)
    }
}

@Composable
private fun DrumMotion.drumPosition(detent: Detent?, part: String, landing: Boolean, number: Int): Float {
    val reel = remember(detent) { Animatable(detent?.from ?: number.toFloat()) }
    LaunchedEffect(detent, part, landing) {
        if (detent == null) return@LaunchedEffect
        if (landing) reel.animateTo(detent.to.toFloat(), tween(145))
        if (turn == detent) turn = null
    }
    return drag ?: if (landing) reel.value else number.toFloat()
}

@Composable
internal fun Modifier.drumGestures(
    enabled: Boolean,
    part: String,
    detentPx: Float,
    motion: DrumMotion,
    position: DrumPosition,
): Modifier {
    val current by rememberUpdatedState(position)
    return this
        .pointerInput(enabled, part, detentPx) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                val slop = if (down.type == PointerType.Mouse) 2.dp.toPx() else viewConfiguration.touchSlop
                val roll = OctetRoll(down.position, slop, detentPx)
                try {
                    var tracking = true
                    while (tracking) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pointer = event.changes.singleOrNull { it.id == down.id }
                        tracking = pointer != null && !pointer.isConsumed && event.changes.count { it.pressed } <= 1 &&
                            roll.track(pointer, motion, current)
                    }
                } finally {
                    motion.drag = null
                }
            }
        }
        .drumWheel(enabled) { current.step(it) }
}

private fun Modifier.drumWheel(enabled: Boolean, step: (Int) -> Unit): Modifier =
    pointerInput(enabled) {
        if (!enabled) return@pointerInput
        var remainder = 0f
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val pointer = event.changes.first()
                if (event.type == PointerEventType.Exit) remainder = 0f
                if (event.type != PointerEventType.Scroll || pointer.isConsumed || pointer.scrollDelta.y == 0f) continue
                remainder -= pointer.scrollDelta.y
                val count = remainder.toInt()
                if (count != 0) {
                    remainder -= count
                    step(count)
                }
                pointer.consume()
            }
        }
    }

private class OctetRoll(private val down: Offset, private val slop: Float, private val detentPx: Float) {
    private var previousY = down.y

    /** Stop on horizontal intent so the surrounding rack can scroll. */
    fun track(pointer: PointerInputChange, motion: DrumMotion, current: DrumPosition): Boolean {
        if (!pointer.pressed) {
            motion.drag?.let {
                pointer.consume()
                current.land(it, it.roundToInt())
            }
            return false
        }
        if (motion.drag == null) {
            val distance = pointer.position - down
            if (abs(distance.x) > slop && abs(distance.x) >= abs(distance.y)) return false
            if (abs(distance.y) <= slop) return true
            motion.drag = current.position
            motion.turn = null
            previousY = down.y + slop * sign(distance.y)
        }
        val value = requireNotNull(motion.drag) + (pointer.position.y - previousY) / detentPx
        motion.drag = value.coerceIn(0f, 255f)
        previousY = pointer.position.y
        pointer.consume()
        return true
    }
}
