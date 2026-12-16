package app.lernet.review

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import java.io.File
import kotlin.math.roundToInt

/**
 * Geometry of the real Compose tree at the instant a fixture is photographed.
 * Values of editable fields, text, accessibility labels and user content stay out of the report.
 * A partial row at a scroll boundary and a deliberate ellipsis are review leads, not automatic failures.
 */
internal object FrameReview {
    private fun splitsWord(text: TextLayoutResult): Boolean {
        val value = text.layoutInput.text.text
        return (1 until text.lineCount).any { row ->
            val start = text.getLineStart(row)
            start in 1 until value.length && value[start - 1].isLetter() && value[start].isLetter()
        }
    }

    fun save(name: String, owners: Collection<SemanticsOwner>) {
        val frame = File(name).name.removeSuffix(".png")
        require(frame.isNotBlank() && frame != "." && frame != "..")
        val dir = File("build/reports/geometry").apply { mkdirs() }
        dir.resolve("$frame.tsv").bufferedWriter().use { out ->
            out.appendLine("root\tid\tparent\ttag\tflags\tx\ty\tw\th\tboxW\tboxH\thitW\thitH\tlines\tletters\textraX\textraY\thidden")
            owners.forEachIndexed { index, owner ->
                val root = owner.unmergedRootSemanticsNode
                // Physical targets must be measured in window dp, including when app text is enlarged.
                val d = root.layoutInfo.density.density
                fun dp(px: Float) = (px / d).roundToInt()
                val window = Rect(0f, 0f, root.size.width.toFloat(), root.size.height.toFloat())
                fun collect(node: SemanticsNode, parent: Int, private: Boolean): Boolean {
                    if (!node.layoutInfo.isPlaced) return false
                    val c = node.config
                    val sensitive = private || SemanticsProperties.Password in c || SemanticsProperties.EditableText in c
                    val children = node.children.map { collect(it, node.id, sensitive) }.any { it }
                    val texts = c.getOrNull(SemanticsProperties.Text).orEmpty()
                    val label = c.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.isNotBlank() }
                    val named = children || label || texts.any { it.text.isNotBlank() } ||
                        !c.getOrNull(SemanticsActions.OnClick)?.label.isNullOrBlank() ||
                        !c.getOrNull(SemanticsProperties.StateDescription).isNullOrBlank()
                    val bounds = node.boundsInRoot.intersect(window)
                    if (bounds.isEmpty) return named

                    val flags = mutableListOf<String>()
                    if (SemanticsActions.OnClick in c) flags += "click"
                    if (SemanticsActions.OnLongClick in c) flags += "hold"
                    if (SemanticsActions.SetText in c) flags += "input"
                    if (SemanticsActions.RequestFocus in c) flags += "focus"
                    if (SemanticsProperties.Disabled in c) flags += "disabled"
                    if (SemanticsProperties.VerticalScrollAxisRange in c) flags += "scrollY"
                    if (SemanticsProperties.HorizontalScrollAxisRange in c) flags += "scrollX"
                    if (label) flags += "description"
                    if (named) flags += "named"
                    if (SemanticsProperties.HideFromAccessibility in c) flags += "hidden"
                    if (texts.isNotEmpty()) flags += "text"
                    val layouts = mutableListOf<TextLayoutResult>()
                    if (!sensitive && texts.isNotEmpty()) c.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                    // Desktop Skia can report width overflow when rounding a fractional glyph
                    // advance to the same whole pixel as its box. Measure actual overrun as well.
                    var extraX = 0f
                    var extraY = 0f
                    var hidden = 0
                    for (layout in layouts) {
                        if (layout.lineCount == 0) continue
                        // For intrinsic center/end alignment Skia reports the line in paragraph
                        // coordinates. Its inset belongs to the allocation, not to the ink width.
                        for (i in 0 until layout.lineCount) extraX = maxOf(
                            extraX, layout.getLineRight(i) - layout.getLineLeft(i) - layout.size.width)
                        extraY = maxOf(extraY, layout.getLineBottom(layout.lineCount - 1) - layout.size.height)
                        hidden += (layout.layoutInput.text.length - layout.getLineEnd(layout.lineCount - 1)).coerceAtLeast(0)
                    }
                    if (extraX > 1f) flags += "overflowX"
                    if (extraY > 1f || layouts.any { it.didOverflowHeight }) flags += "overflowY"
                    if (layouts.any { result -> (0 until result.lineCount).any(result::isLineEllipsized) }) flags += "ellipsis"
                    if (layouts.any(::splitsWord)) flags += "wordSplit"
                    val hit = node.touchBoundsInRoot.intersect(window)
                    val tag = c.getOrNull(SemanticsProperties.TestTag).orEmpty().take(100).replace(Regex("""[\t\r\n]"""), " ")
                    val count = if (sensitive) 0 else texts.sumOf { it.length }
                    out.appendLine(listOf(index, node.id, parent, tag, flags.joinToString(","),
                        dp(bounds.left), dp(bounds.top), dp(bounds.width), dp(bounds.height),
                        dp(node.size.width.toFloat()), dp(node.size.height.toFloat()),
                        dp(hit.width.coerceAtLeast(0f)), dp(hit.height.coerceAtLeast(0f)),
                        layouts.sumOf { it.lineCount }, count, dp(extraX), dp(extraY), hidden).joinToString("\t"))
                    return named
                }
                collect(root, -1, false)
            }
        }
    }
}
