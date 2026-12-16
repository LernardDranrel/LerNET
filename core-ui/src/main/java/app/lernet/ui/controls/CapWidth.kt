package app.lernet.ui.controls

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
