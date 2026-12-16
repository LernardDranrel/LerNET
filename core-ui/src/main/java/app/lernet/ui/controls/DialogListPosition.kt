package app.lernet.ui.controls

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import kotlin.math.roundToInt

/**
 * A long picker is measured in rows, including the visible fractions of its two edge rows.
 * Off-screen heights are unknown. Only use the estimate for the grip, never for a page step.
 */
internal class DialogListPosition private constructor(
    val rows: Int,
    val pixels: Int,
    val maximum: Int,
    val offset: Int,
    private val span: Double,
) {
    fun rowAt(value: Int): Double = when {
        value <= 0 -> 0.0
        value >= maximum -> rows.toDouble()
        else -> span * (value.toDouble() / maximum)
    }

    companion object {
        fun from(
            rows: Int,
            pixels: Int,
            first: Double,
            end: Double,
            backward: Boolean,
            forward: Boolean,
        ): DialogListPosition? {
            if (rows <= 0 || pixels <= 0 || !backward && !forward) return null
            val start = if (backward) first.coerceAtLeast(0.0) else 0.0
            val finish = if (forward) end.coerceAtMost(rows.toDouble()) else rows.toDouble()
            val visible = finish - start
            if (!visible.isFinite() || visible <= 0 || visible > rows) return null
            val span = rows - visible
            // Scrollable padding can extend a list by less than one pixel of estimated row height.
            val maximum = (pixels * span / visible).roundToInt().coerceIn(1, Int.MAX_VALUE - 1)
            val offset = when {
                !backward -> 0
                !forward -> maximum
                span <= 0 -> return null
                else -> (maximum * start / span).roundToInt().coerceIn(0, maximum)
            }
            return DialogListPosition(rows, pixels, maximum, offset, span)
        }
    }
}

internal fun LazyListState.dialogPosition(): DialogListPosition? {
    val info = layoutInfo
    if (info.reverseLayout || !canScrollForward && !canScrollBackward) return null
    val first = info.visibleItemsInfo.firstOrNull { it.index >= firstVisibleItemIndex } ?: return null
    val last = info.visibleItemsInfo.lastOrNull() ?: return null
    fun fraction(distance: Int, size: Int) =
        (distance.toDouble() / (size + info.mainAxisItemSpacing).coerceAtLeast(1)).coerceIn(0.0, 1.0)
    val start = first.index + fraction(info.viewportStartOffset - first.offset, first.size)
    val end = last.index + fraction(info.viewportEndOffset - last.offset, last.size)
    return DialogListPosition.from(
        info.totalItemsCount, info.viewportSize.height, start, end, canScrollBackward, canScrollForward,
    )
}

internal suspend fun LazyListState.moveGrip(origin: DialogListPosition, value: Int, paging: Boolean) {
    if (layoutInfo.totalItemsCount != origin.rows) return
    when {
        paging -> scrollBy(origin.pixels * if (value > origin.offset) .9f else -.9f)
        value <= 0 -> scrollToItem(0)
        value >= origin.maximum -> scrollToBottom(origin.rows)
        else -> scrollToFraction(origin, origin.rowAt(value))
    }
}

private suspend fun LazyListState.scrollToBottom(rows: Int) {
    scrollToItem(rows - 1)
    if (!canScrollForward) return
    // The very last item can be taller than the viewport.
    val last = layoutInfo.visibleItemsInfo.lastOrNull() ?: return
    scrollBy(last.size.toFloat() + layoutInfo.afterContentPadding)
}

private suspend fun LazyListState.scrollToFraction(origin: DialogListPosition, target: Double) {
    val index = target.toInt().coerceIn(0, origin.rows - 1)
    fun item() = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    val row = item() ?: run {
        scrollToItem(index)
        item() ?: return
    }
    if (layoutInfo.totalItemsCount != origin.rows) return
    val offset = ((target - index) * (row.size + layoutInfo.mainAxisItemSpacing)).roundToInt()
    scrollToItem(index, offset)
}
