package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

data class ReportPage(val id: String, val title: String, val section: String)

/** A report chapter gives direct access to its sheets through one tab. */
@Composable
fun ReportPageIndex(
    pages: List<ReportPage>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    reservedChapters: List<String> = emptyList(),
) {
    val page = pages.firstOrNull { it.id == selectedId } ?: pages.firstOrNull() ?: return
    val groups = remember(pages, reservedChapters) {
        buildMap<String, List<ReportPage>> {
            reservedChapters.forEach { put(it, emptyList()) }
            putAll(pages.groupBy(ReportPage::section))
        }
    }
    var open by remember(pages) { mutableStateOf<String?>(null) }
    val label = MaterialTheme.typography.labelMedium
    val measure = rememberTextMeasurer(cacheSize = 4)
    val density = LocalDensity.current
    val gap = 4.dp
    val widths = remember(groups, measure, density, label) {
        with(density) {
            groups.keys.associateWith { chapter ->
                maxOf(44.dp.roundToPx(), measure.measure(chapter, label).size.width + 2 * gap.roundToPx() + 1)
            }
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth().testTag("report-index")) {
        val width = constraints.maxWidth
        val spacing = with(density) { gap.roundToPx() }
        val count = groups.size
        // Distribute spare width before asking the user to give up a second row.
        val columns = if (widths.values.sum() + (count - 1) * spacing <= width) count else (count + 1) / 2
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            for (row in groups.entries.chunked(columns)) {
                val room = width - (row.size - 1) * spacing
                val equal = row.maxOf { widths.getValue(it.key) } * row.size <= room
                val extra = (room - row.sumOf { widths.getValue(it.key) }).coerceAtLeast(0) / row.size
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    for (entry in row) {
                        val weight = if (equal) 1f else (widths.getValue(entry.key) + extra).toFloat()
                        ReportChapter(entry, page, onSelect, open, { open = it }, Modifier.weight(weight))
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportChapter(
    group: Map.Entry<String, List<ReportPage>>,
    page: ReportPage,
    onSelect: (String) -> Unit,
    open: String?,
    menu: (String?) -> Unit,
    modifier: Modifier,
) {
    val (chapter, leaves) = group
    val current = page.section == chapter
    val focus = LocalFocusManager.current
    val ime = LocalSoftwareKeyboardController.current
    val shape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomStart = 3.dp, bottomEnd = 3.dp)
    Box(modifier) {
        Box(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(shape)
                .then(if (current) Modifier.paperStock() else Modifier.background(LightGuide.panel))
                .border(1.dp, if (current) LightGuide.paperShade else LightGuide.rim, shape)
                .selectable(current, enabled = leaves.isNotEmpty(), role = Role.Tab) {
                    focus.clearFocus()
                    ime?.hide()
                    if (leaves.size == 1) onSelect(leaves.single().id) else menu(chapter)
                }.testTag("report-chapter-" + chapter).padding(horizontal = 4.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                chapter, style = MaterialTheme.typography.labelMedium,
                color = when {
                    current -> LightGuide.paperInk
                    leaves.isEmpty() -> LightGuide.muted
                    else -> LightGuide.ink
                },
                textAlign = TextAlign.Center,
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
        }
        InstrumentMenu(open == chapter, { menu(null) }) {
            leaves.forEach { leaf ->
                InstrumentMenuItem(
                    text = { Text(leaf.title) },
                    onClick = {
                        menu(null)
                        if (leaf.id != page.id) onSelect(leaf.id)
                    },
                    modifier = Modifier.semantics { selected = leaf.id == page.id }.testTag("report-page-" + leaf.id),
                )
            }
        }
    }
}
