package app.lernet.ui.controls

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp

enum class TabOverflow { SCROLL, FIT, WRAP }

class TabLayout(
    val minKeyWidth: Dp = 54.dp,
    val minKeyHeight: Dp = 48.dp,
    val reducedMotion: Boolean? = null,
    val overflow: TabOverflow = TabOverflow.SCROLL,
)

class TabOptions<T>(
    val tag: ((T) -> String)? = null,
    val enabled: (T) -> Boolean = { true },
    val reactivateSelected: Boolean = false,
    val accessibilityTitle: ((T) -> String)? = null,
    val glyph: (T) -> KeyGlyph? = { null },
)

internal class TabMeasurements(
    val columns: Int,
    val width: Dp,
    val height: Dp,
    val scrolls: Boolean,
    val showGlyphs: Boolean,
    val styles: List<TextStyle>,
)

private fun TabLayout.columns(count: Int, maxWidth: Dp, natural: Dp, gap: Dp): Int {
    if (overflow != TabOverflow.WRAP) return count
    // Prefer a second row to squeezing or splitting a legend in a short fixed set.
    val minimum = maxOf(48.dp, natural)
    val across = ((maxWidth - 8.dp + gap) / (minimum + gap)).toInt().coerceIn(1, count)
    val rows = (count + across - 1) / across
    return (count + rows - 1) / rows
}

@Composable
internal fun TabLayout.measureTabs(
    labels: List<String>,
    maxWidth: Dp,
    gap: Dp,
    hasGlyphs: Boolean,
): TabMeasurements {
    val density = LocalDensity.current
    val measure = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
    val natural = remember(labels, style, density, measure, minKeyWidth) {
        with(density) {
            maxOf(minKeyWidth, labels.maxOf { measure.measure(it, style).size.width }.toDp() + 22.dp)
        }
    }
    val wordWidths = remember(labels, style, density, measure) {
        labels.map { label -> label.split(' ').maxOf { measure.measure(it, style).size.width } }
    }
    val columns = columns(labels.size, maxWidth, natural, gap)
    val room = ((maxWidth - 8.dp - gap * (columns - 1)) / columns).coerceAtLeast(1.dp)
    val legendWidth = 19.dp
    val showGlyphs = hasGlyphs && room >= natural + legendWidth
    val regular = if (columns < labels.size) room else minOf(natural + (if (showGlyphs) legendWidth else 0.dp), room)
    val legendSpace = if (showGlyphs) legendWidth else 0.dp
    // Compose rounds the key and each padding edge separately. Keep one extra dp of ink clearance on both sides.
    val faceWidth = with(density) {
        ((regular - legendSpace).roundToPx() - 2 * 6.dp.roundToPx() - 2 * 1.dp.roundToPx()).coerceAtLeast(1)
    }
    val legends = remember(wordWidths, faceWidth, style) {
        wordWidths.map { longestWord ->
            val scale = ((faceWidth - 2f) / longestWord.coerceAtLeast(1)).coerceIn(.80f, 1f)
            style.copy(textGeometricTransform = TextGeometricTransform(scaleX = scale))
        }
    }
    val fit = remember(labels, legends, faceWidth, measure) {
        labels.indices.all { i ->
            wordWidths[i] * .80f + 2 <= faceWidth && fitsLegend(labels[i], legends[i], measure, faceWidth)
        }
    }
    val fixed = overflow == TabOverflow.FIT || (room >= 44.dp && fit)
    val keyWidth = if (fixed) regular else natural
    val scrolls = keyWidth > room
    val styles = labels.indices.map { if (scrolls || ' ' !in labels[it]) style else legends[it] }
    val labelHeight = with(density) {
        labels.indices.maxOf { i ->
            measure.measure(
                labels[i], styles[i], softWrap = ' ' in labels[i],
                constraints = Constraints(maxWidth = (keyWidth - legendSpace - 12.dp).roundToPx().coerceAtLeast(1))
            ).size.height
        }.toDp()
    }
    val keyHeight = maxOf(minKeyHeight, labelHeight * 1.65f + 6.dp)
    return TabMeasurements(columns, keyWidth, keyHeight, scrolls, showGlyphs && !scrolls, styles)
}

private fun fitsLegend(label: String, style: TextStyle, measure: TextMeasurer, width: Int): Boolean =
    ' ' !in label || !measure.measure(label, style, maxLines = 2, constraints = Constraints(maxWidth = width)).hasVisualOverflow
