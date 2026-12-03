package app.lernet.ui.controls

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ReportEntry
import app.lernet.engine.net.observation.ReportIndex
import java.text.DateFormat
import java.util.Date

private val TabShape = GenericShape { size, _ ->
    val shoulder = minOf(size.width * .12f, size.height * .28f)
    moveTo(0f, size.height)
    lineTo(shoulder * .45f, shoulder)
    quadraticTo(shoulder * .55f, 0f, shoulder * 1.5f, 0f)
    lineTo(size.width - shoulder, 0f)
    lineTo(size.width, size.height)
    close()
}

@Composable
fun <T> ReportTabs(items: List<T>, selected: T, title: (T) -> String, onSelect: (T) -> Unit, tag: (T) -> String = title) {
    ReportIndexStrip(items, selected, title, onSelect, tag, sections = false)
}

@Composable
fun <T> ReportSections(items: List<T>, selected: T, title: (T) -> String, onSelect: (T) -> Unit, tag: (T) -> String = title) {
    ReportIndexStrip(items, selected, title, onSelect, tag, sections = true)
}

@Composable
private fun <T> ReportIndexStrip(items: List<T>, selected: T, title: (T) -> String, onSelect: (T) -> Unit,
    tag: (T) -> String, sections: Boolean) {
    if (items.isEmpty()) return
    val type = if (sections) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val labels = items.map(title)
    val minimum = remember(labels, type, density) { with(density) {
        labels.map { label ->
            val text = measurer.measure(AnnotatedString(label), style = type.copy(fontWeight = FontWeight.SemiBold), softWrap = false)
            (text.size.width.toDp() + 16.dp).coerceAtLeast(48.dp)
        }
    } }
    val gap = if (sections) 2.dp else 3.dp
    BoxWithConstraints(Modifier.fillMaxWidth().background(LightGuide.surface)) {
        val available = (maxWidth - gap * (items.size - 1)).coerceAtLeast(0.dp)
        val equal = available / items.size
        val required = minimum.fold(0.dp) { total, width -> total + width }
        if (sections && required > available) {
            var choose by rememberSaveable { mutableStateOf(false) }
            val label = selected?.let(title).orEmpty()
            InstrumentJackRow(label, "", "Раздел", { choose = true }, Modifier.testTag("report-section-picker"))
            if (choose) InstrumentDialog({ choose = false }, title = { Text("Раздел отчёта") }, text = {
                var query by rememberSaveable { mutableStateOf("") }
                Column {
                    if (items.size > 8) InstrumentSearch(query, { query = it }, "Найти раздел", Modifier.fillMaxWidth())
                    LazyColumn(Modifier.weight(1f, fill = false)) {
                        items(items.filter { title(it).contains(query, ignoreCase = true) }) { option ->
                            InstrumentJackRow(title(option), "", if (option == selected) "Выбран" else "",
                                { choose = false; onSelect(option) }, Modifier.testTag(tag(option)))
                        }
                    }
                }
            }, confirmButton = { InstrumentAuxKey({ choose = false }) { Text("Закрыть") } })
            return@BoxWithConstraints
        }
        // Keep full tab captions visible. An oversized top index folds into pairs at large text sizes.
        val columns = if (required <= available) items.size else minOf(2, items.size)
        val foldedWidth = (maxWidth - gap * (columns - 1)) / columns
        val sameWidth = minimum.all { it <= equal }
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            items.indices.chunked(columns).forEach { group ->
                Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(gap)) {
                    for (index in group) {
                        val item = items[index]
                        val width = when {
                            columns < items.size -> foldedWidth
                            sameWidth -> equal
                            else -> minimum[index] + (available - required) / items.size
                        }
                        ReportTabFace(labels[index], item == selected, tag(item), sections, type, width) { onSelect(item) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportTabFace(label: String, chosen: Boolean, tag: String, sections: Boolean,
                          type: androidx.compose.ui.text.TextStyle, width: androidx.compose.ui.unit.Dp, select: () -> Unit) {
    val depth by animateFloatAsState(if (chosen) 1f else 0f, tween(if (LocalInstrumentMotionReduced.current) 0 else 120),
        label = "index depth")
    val top = if (sections) LightGuide.panel else if (chosen) LightGuide.paper else LightGuide.elevated
    val lower = if (sections) LightGuide.surface else if (chosen) LightGuide.paperShade else LightGuide.panel
    val face = if (sections) Modifier else Modifier.padding(top = 3.dp * (1f - depth)).clip(TabShape)
    Box(Modifier.width(width).heightIn(min = if (sections) 42.dp else 47.dp)
        .selectable(chosen, role = Role.Tab, onClick = select).testTag(tag)
        .then(face).background(Brush.verticalGradient(listOf(top, lower))).drawBehind {
            if (sections) {
                drawLine(LightGuide.rim, Offset(0f, size.height - 1.dp.toPx()), Offset(size.width, size.height - 1.dp.toPx()), 1.dp.toPx())
                if (chosen) drawLine(LightGuide.accent, Offset(8.dp.toPx(), size.height - 2.dp.toPx()),
                    Offset(size.width - 8.dp.toPx(), size.height - 2.dp.toPx()), 2.dp.toPx())
            } else {
                drawLine(if (chosen) Color(0xfffcf2d6) else LightGuide.bevel, Offset(11.dp.toPx(), 1.dp.toPx()),
                    Offset(size.width - 9.dp.toPx(), 1.dp.toPx()), 1.dp.toPx())
                drawLine(if (chosen) Color(0xffad9d7c) else LightGuide.well, Offset(2.dp.toPx(), size.height - 3.dp.toPx()),
                    Offset(size.width - 2.dp.toPx(), size.height - 3.dp.toPx()), 2.dp.toPx())
            }
        }.padding(horizontal = 7.dp, vertical = 7.dp), contentAlignment = Alignment.Center) {
        Text(label, color = if (!sections && chosen) LightGuide.paperInk else if (chosen) LightGuide.phosphor else LightGuide.ink,
            style = type, fontWeight = if (chosen) FontWeight.SemiBold else null, textAlign = TextAlign.Center)
    }
}

@Composable
fun rememberReportMatches(snapshot: NetworkSnapshot?, query: String): List<ReportEntry> {
    if (snapshot == null || query.isBlank()) return emptyList()
    val index = remember(snapshot) { ReportIndex(snapshot) }
    return remember(index, query) { index.find(query) }
}

fun androidx.compose.foundation.lazy.LazyListScope.reportSearch(snapshot: NetworkSnapshot, query: String, matches: List<ReportEntry>, onQuery: (String) -> Unit) {
    item("report-search") { InstrumentSearch(query, onQuery, "Поиск по всему снимку", Modifier.fillMaxWidth().testTag("report_search")) }
    if (query.isBlank()) return
    item("report-count") { Text("Найдено: ${matches.size}", style = MaterialTheme.typography.labelSmall) }
    items(matches) { match ->
        var selected by remember(snapshot, match) { mutableStateOf<ReportEntry?>(null) }
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { selected = match }.padding(vertical = 7.dp)) {
            Text(match.title, style = MaterialTheme.typography.bodyMedium)
            Text(match.section, style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
        }
        selected?.let { entry ->
            InstrumentDialog(onDismissRequest = { selected = null }, title = { Text(entry.title) }, text = {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    entry.finding?.let { finding ->
                        Text(finding.explanation)
                        finding.evidence.forEach { Text(it, color = LightGuide.phosphor) }
                        snapshot.sources.filter { it.id in finding.sourceIds }.forEach { source ->
                            LightGuideKey(source.title, { selected = ReportEntry(source.title, "Источники", source, null) })
                        }
                    }
                    entry.source?.let { source ->
                        Text("${source.title} · ${DateFormat.getTimeInstance().format(Date(source.capturedAt))}",
                            style = MaterialTheme.typography.labelMedium, color = LightGuide.accent)
                        if (source.detail.isNotBlank()) Text(source.detail)
                        if (!source.complete) Text("Доступна часть данных", color = LightGuide.warning)
                        val row = entry.row
                        if (row != null) row.fields.forEach { (key, value) ->
                            HorizontalDivider(color = LightGuide.rim)
                            Text(key, style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
                            androidx.compose.foundation.text.selection.SelectionContainer { Text(value) }
                        } else {
                            Text(source.explanation)
                            Text("Записей в этом снимке: ${source.rows.size}")
                        }
                    }
                }
            }, confirmButton = { LightGuideKey("Закрыть", { selected = null }) })
        }
    }
}
