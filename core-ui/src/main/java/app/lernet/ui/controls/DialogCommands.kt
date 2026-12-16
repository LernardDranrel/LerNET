package app.lernet.ui.controls

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/** The smallest width that keeps words intact, and the width of the entire caption. */
internal data class CapWidth(val word: Int, val caption: Int)

/** Keep equal keys until a caption needs some of its neighbour's spare space. */
internal fun commandBoundary(space: Int, first: CapWidth, last: CapWidth): Int? {
    val middle = space / 2
    return when {
        first.caption <= space - last.caption -> middle.coerceIn(first.caption, space - last.caption)
        first.word <= space - last.word -> middle.coerceIn(first.word, space - last.word)
        else -> null
    }
}

private fun Measurable.capWidth(floor: Int, margin: Int): CapWidth {
    // Intrinsic measurements of the padded key include its bezel and the label's chosen type size.
    fun width(value: Int) = value.coerceAtMost(Constraints.Infinity - margin).plus(margin).coerceAtLeast(floor)
    val word = width(minIntrinsicWidth(Constraints.Infinity))
    return CapWidth(word, width(maxIntrinsicWidth(Constraints.Infinity)).coerceAtLeast(word))
}

@Composable
internal fun DialogCommands(modifier: Modifier, dismiss: (@Composable () -> Unit)?, confirm: @Composable () -> Unit) {
    if (dismiss == null) {
        Box(modifier, propagateMinConstraints = true) { confirm() }
        return
    }
    Layout(modifier = modifier, content = {
        Box(propagateMinConstraints = true) { dismiss() }
        Box(propagateMinConstraints = true) { confirm() }
    }) { (first, last), bounds ->
        val width = bounds.maxWidth
        val gap = 5.dp.roundToPx().coerceAtMost(width)
        val room = width - gap
        val floor = 48.dp.roundToPx()
        val split = commandBoundary(room, first.capWidth(floor, 1), last.capWidth(floor, 1))
        val rowHeight = if (split != null) 0 else maxOf(first.minIntrinsicHeight(width), last.minIntrinsicHeight(width))
        // In shallow landscape windows reserve a scrollable strip of the body even at 150% text.
        if (split == null && rowHeight * 2 + gap + 64.dp.roundToPx() <= bounds.maxHeight) {
            val a = first.measure(Constraints.fixed(width, rowHeight))
            val b = last.measure(Constraints.fixed(width, rowHeight))
            layout(width, rowHeight * 2 + gap) {
                a.placeRelative(0, 0)
                b.placeRelative(0, rowHeight + gap)
            }
        } else {
            val left = split ?: room / 2
            val right = room - left
            val height = maxOf(first.minIntrinsicHeight(left), last.minIntrinsicHeight(right))
                .coerceIn(bounds.minHeight, bounds.maxHeight)
            val a = first.measure(Constraints.fixed(left, height))
            val b = last.measure(Constraints.fixed(right, height))
            layout(width, height) {
                a.placeRelative(0, 0)
                b.placeRelative(left + gap, 0)
            }
        }
    }
}
