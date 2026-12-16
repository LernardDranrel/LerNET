package app.lernet.ui.controls

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Uses the existing edge of the metal plate. No change in text width when the rail appears. */
@Composable
internal fun Modifier.dialogBody(scroll: ScrollState?, edge: Dp, list: DialogListAnchor? = null): Modifier {
    if (scroll == null && list == null) return padding(end = edge)
    val rail = remember(scroll, list) { DialogRail(scroll, list) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val track = if (list == null) this else onGloballyPositioned { list.body = it.positionInRoot().y }
    return track.scrollHandle(rail, edge, rtl)
        .drawWithCache {
            val unit = 1.dp.toPx()
            val offset = edge.toPx() / 2
            val x = if (rtl) offset else size.width - offset
            val metal = Brush.horizontalGradient(
                listOf(Color(0xff9c8761), Color(0xffefdbb2), Color(0xffc7ab7b)), x - 3 * unit, x + 3 * unit,
            )
            onDrawWithContent {
                drawContent()
                rail.snapshot(size.height, unit)?.let { sample ->
                    translate(top = sample.top) { drawRail(sample.grip, x, metal) }
                }
            }
        }
        .then(if (scroll == null) Modifier else Modifier.verticalScroll(scroll))
        .padding(end = edge)
}

internal class DialogGrip private constructor(
    private val maximum: Int,
    private val start: Int,
    private val height: Float,
    val inset: Float,
    val length: Float,
) {
    private val travel = height - 2 * inset - length
    val top = inset + travel * (start.toFloat() / maximum)
    val bottom = top + length

    fun draggedBy(distance: Float) = (start + maximum.toDouble() * distance / travel)
        .coerceIn(0.0, maximum.toDouble()).roundToInt()

    /** Keep a line of context when paging. A press on the grip itself starts a relative drag. */
    fun page(y: Float): Int? {
        val step = (height * .9f).roundToInt().coerceAtLeast(1)
        return when {
            y < top -> (start - step).coerceAtLeast(0)
            y > bottom -> start + minOf(step, maximum - start)
            else -> null
        }
    }

    companion object {
        fun fit(maximum: Int, position: Int, height: Float, unit: Float): DialogGrip? {
            if (maximum !in 1 until Int.MAX_VALUE || height < 12 * unit) return null
            val inset = 2 * unit
            val rail = height - 2 * inset
            val lower = minOf(30 * unit, rail * .6f)
            val upper = rail - minOf(8 * unit, rail * .3f)
            val length = (rail * height / (height + maximum)).coerceIn(lower, upper)
            return DialogGrip(maximum, position.coerceIn(0, maximum), height, inset, length)
        }
    }
}

private class RailSample(val grip: DialogGrip, val top: Float = 0f, val list: DialogListPosition? = null)

private class DialogRail(private val scroll: ScrollState?, private val list: DialogListAnchor?) {
    fun snapshot(height: Float, unit: Float): RailSample? {
        if (scroll != null) {
            val grip = DialogGrip.fit(scroll.maxValue, scroll.value, height, unit) ?: return null
            return RailSample(grip)
        }
        // Fixed controls above a picker, such as a search field, keep their own margin.
        val range = list?.state?.dialogPosition() ?: return null
        val window = minOf(height, range.pixels.toFloat())
        val grip = DialogGrip.fit(range.maximum, range.offset, window, unit) ?: return null
        return RailSample(grip, (list.top - list.body).coerceIn(0f, height - window), range)
    }

    suspend fun move(sample: RailSample, value: Int, paging: Boolean) {
        if (sample.list != null) {
            list?.state?.moveGrip(sample.list, value, paging)
        } else {
            scroll?.scrollTo(value)
        }
    }
}

private fun DrawScope.drawRail(grip: DialogGrip, x: Float, metal: Brush) {
    val unit = 1.dp.toPx()
    val track = Size(5f * unit, size.height - 2 * grip.inset)
    val origin = Offset(x - track.width / 2, grip.inset)
    val radius = CornerRadius(3f * unit)
    drawRoundRect(LightGuide.outlineMuted, origin + Offset(0f, unit), track, radius)
    drawRoundRect(LightGuide.well, origin, track, radius)
    val width = 6f * unit
    val left = x - width / 2
    drawRoundRect(metal, Offset(left, grip.top), Size(width, grip.length), radius)
    if (grip.length >= 18f * unit) {
        val middle = (grip.top + grip.bottom) / 2
        for (i in -1..1) {
            val y = middle + 3f * i * unit
            drawLine(LightGuide.well.copy(alpha = .68f), Offset(x - 2 * unit, y), Offset(x + 2 * unit, y), unit)
        }
    }
}

/** Touch and wheel stay with the native scroller. Only a primary mouse press in the margin owns a grip. */
private fun Modifier.scrollHandle(rail: DialogRail, edge: Dp, rtl: Boolean): Modifier =
    pointerInput(rail, edge, rtl) {
        coroutineScope {
            fun move(sample: RailSample, value: Int, paging: Boolean = false) =
                launch(start = CoroutineStart.UNDISPATCHED) { rail.move(sample, value, paging) }
            awaitEachGesture {
                val down = awaitFirstDown(pass = PointerEventPass.Initial)
                val fromEdge = if (rtl) down.position.x else size.width - down.position.x
                if (down.type != PointerType.Mouse || !currentEvent.buttons.isPrimaryPressed ||
                    fromEdge !in 0f..edge.toPx()
                ) {
                    return@awaitEachGesture
                }
                val sample = rail.snapshot(size.height.toFloat(), 1.dp.toPx()) ?: return@awaitEachGesture
                val end = sample.top + (sample.list?.pixels ?: size.height)
                if (down.position.y !in sample.top..end) return@awaitEachGesture
                val grip = sample.grip
                down.consume()
                val page = grip.page(down.position.y - sample.top)
                if (page != null) {
                    move(sample, page, paging = true)
                    return@awaitEachGesture
                }
                var previous = grip.draggedBy(0f)
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val point = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                    if (point.isConsumed) return@awaitEachGesture
                    point.consume()
                    val next = grip.draggedBy(point.position.y - down.position.y)
                    if (next != previous) move(sample, next)
                    previous = next
                } while (point.pressed)
            }
        }
    }
