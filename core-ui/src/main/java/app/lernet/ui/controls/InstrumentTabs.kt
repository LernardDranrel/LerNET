package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp

/** Equal-size keys stay anchored while the document above them scrolls. Narrow panels can pan the bank. */
@Composable
fun <T> InstrumentTabs(
    items: List<T>, selected: T, title: (T) -> String, onSelect: (T) -> Unit,
    modifier: Modifier = Modifier, tag: (T) -> String = { title(it) }, enabled: (T) -> Boolean = { true },
) {
    if (items.isEmpty()) return
    val shape = RoundedCornerShape(4.dp)
    BoxWithConstraints(modifier.fillMaxWidth().background(LightGuide.surface).padding(4.dp)) {
        val gap = 3.dp
        val available = (maxWidth - gap * (items.size - 1)) / items.size
        val labels = items.map(title)
        val density = LocalDensity.current
        val measure = rememberTextMeasurer()
        val regular = MaterialTheme.typography.labelMedium
        val compact = MaterialTheme.typography.labelSmall
        val widths = remember(labels, regular, compact, density, measure) {
            fun required(style: TextStyle) = with(density) {
                labels.maxOf { measure.measure(it, style = style, maxLines = 1).size.width }.toDp() + 8.dp
            }
            required(regular) to required(compact)
        }
        val useCompact = widths.first > available && widths.second <= available
        val style = if (useCompact) compact else regular
        val width = maxOf(66.dp, available, if (useCompact) widths.second else widths.first)
        Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(gap)) {
            items.forEachIndexed { index, item ->
                val active = item == selected
                val face = if (active) LightGuide.selection else LightGuide.panel
                Box(Modifier.width(width).heightIn(min = 45.dp).clip(shape)
                    .background(Brush.verticalGradient(listOf(if (active) LightGuide.bevel else LightGuide.rim, face, face)))
                    .border(1.dp, if (active) LightGuide.bevel else LightGuide.rim, shape)
                    .selectable(active, enabled = enabled(item), role = Role.Tab) { onSelect(item) }.testTag(tag(item))
                    .padding(horizontal = 3.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                    if (active) Spacer(Modifier.align(Alignment.TopCenter).width(17.dp).height(2.dp)
                        .background(LightGuide.accent, shape))
                    Text(labels[index], Modifier.padding(top = 3.dp), style = style,
                        color = if (active) LightGuide.ink else LightGuide.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

enum class RoutePresentation(val title: String, val tag: String) {
    LIST("Список", "branch-list-open"),
    MAP("Схема", "branch-map-open"),
    CANVAS("Расположение", "branch-canvas-open"),
}

@Composable
fun RouteViewSelector(view: RoutePresentation, select: (RoutePresentation) -> Unit, graphAvailable: Boolean = true) {
    InstrumentTabs(RoutePresentation.entries, view, { it.title }, select,
        tag = { it.tag }, enabled = { it == RoutePresentation.LIST || graphAvailable })
}
