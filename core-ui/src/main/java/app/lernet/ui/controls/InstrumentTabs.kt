package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The outer rail stays put. Each label travels on the face photographed at the matching depth. */
@Composable
fun <T> InstrumentTabs(
    items: List<T>,
    selected: T,
    title: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    options: TabOptions<T> = TabOptions(),
    layout: TabLayout = TabLayout(),
) {
    if (items.isEmpty()) return
    val labels = items.map(title)
    val reduced = layout.reducedMotion ?: LocalInstrumentMotionReduced.current
    val edge = RoundedCornerShape(5.dp)
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val gap = 1.dp
        val metrics = layout.measureTabs(labels, maxWidth, gap, items.any { options.glyph(it) != null })
        val columns = metrics.columns
        val scrolls = metrics.scrolls
        val scroll = rememberScrollState()
        val focus = remember(items) { items.map { FocusRequester() } }
        val rail = Modifier.widthIn(max = maxWidth)
            .background(Brush.verticalGradient(listOf(Color(0xff425251), Color(0xff131f22), Color(0xff263436))), edge)
            .border(1.dp, LightGuide.rim, edge).padding(horizontal = 4.dp, vertical = 2.dp)
            .then(if (scrolls) Modifier.horizontalScroll(scroll) else Modifier).selectableGroup()
        val face: @Composable (Int) -> Unit = { index ->
            val item = items[index]
            key(item) {
                val reveal = remember { BringIntoViewRequester() }
                val active = item == selected
                LaunchedEffect(active, scrolls) { if (active && scrolls) reveal.bringIntoView() }
                val arrows = Modifier.focusRequester(focus[index]).onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val available = items.indices.filter { options.enabled(items[it]) }
                    val next = tabDestination(event.key, index, available, columns) ?: return@onPreviewKeyEvent false
                    focus[next].requestFocus()
                    if (items[next] != selected) onSelect(items[next])
                    true
                }
                val accessible = options.accessibilityTitle?.invoke(item) ?: labels[index]
                val legend = if (accessible == labels[index]) Modifier else Modifier.semantics { contentDescription = accessible }
                val tag = options.tag?.invoke(item) ?: labels[index]
                val glyph = options.glyph(item).takeIf { metrics.showGlyphs }
                RadioKey(
                    RadioLegend(labels[index], metrics.styles[index], metrics.height, glyph),
                    active, options.enabled(item), reduced,
                    arrows.width(metrics.width).height(metrics.height).bringIntoViewRequester(reveal).then(legend).testTag(tag),
                ) {
                    if (!active || options.reactivateSelected) onSelect(item)
                }
            }
        }
        TabRows(items.size, columns, gap, rail, face)
    }
}

@Composable
private fun TabRows(count: Int, columns: Int, gap: Dp, modifier: Modifier, face: @Composable (Int) -> Unit) {
    val indices = 0 until count
    if (columns == count) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(gap)) {
            indices.forEach { face(it) }
        }
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(gap)) {
            indices.chunked(columns).forEach { group ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) { group.forEach { face(it) } }
            }
        }
    }
}

internal fun tabDestination(key: Key, index: Int, available: List<Int>, columns: Int): Int? {
    if (available.isEmpty()) return null
    val current = available.indexOf(index)
    return when (key) {
        Key.DirectionLeft -> available[(current - 1 + available.size) % available.size]
        Key.DirectionRight -> available[(current + 1) % available.size]
        Key.DirectionUp -> (index - columns).takeIf { it in available }
        Key.DirectionDown -> (index + columns).takeIf { it in available }
        Key.MoveHome -> available.first()
        Key.MoveEnd -> available.last()
        else -> null
    }
}

/** Fixed lower rail for the primary pages in either workspace. */
@Composable
fun <T> WorkspaceSectionKeys(
    items: List<T>,
    selected: T,
    title: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    options: TabOptions<T>,
) {
    BoxWithConstraints(modifier.fillMaxWidth().instrumentRail().testTag("workspace_footer")) {
        val fullSize = !compact && maxWidth >= 740.dp
        InstrumentTabs(
            items, selected, title, onSelect,
            Modifier.padding(vertical = if (fullSize) 9.dp else 3.dp),
            options,
            TabLayout(
                minKeyHeight = if (fullSize) 54.dp else 48.dp,
                minKeyWidth = if (fullSize) 115.dp else 89.dp,
                overflow = TabOverflow.FIT,
            ),
        )
    }
}
