package app.lernet.ui.controls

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
    quadraticBezierTo(shoulder * .55f, 0f, shoulder * 1.5f, 0f)
    lineTo(size.width - shoulder, 0f)
    lineTo(size.width, size.height)
    close()
}

@Composable
fun <T> ReportTabs(items: List<T>, selected: T, title: (T) -> String, onSelect: (T) -> Unit, tag: (T) -> String = title) {
    Row(Modifier.fillMaxWidth().background(LightGuide.well).horizontalScroll(rememberScrollState()).selectableGroup(),
        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        items.forEach { item ->
            val chosen = item == selected
            Box(Modifier.heightIn(min = if (chosen) 45.dp else 40.dp).clip(TabShape)
                .background(if (chosen) LightGuide.paper else LightGuide.elevated)
                .border(1.dp, if (chosen) LightGuide.paperShade else LightGuide.rim, TabShape)
                .selectable(chosen, role = Role.Tab) { onSelect(item) }.testTag(tag(item))
                .padding(start = 16.dp, end = 16.dp, top = 7.dp, bottom = 5.dp), contentAlignment = Alignment.Center) {
                Text(title(item), color = if (chosen) LightGuide.paperInk else LightGuide.muted,
                    style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}

@Composable
fun ReportSearch(snapshot: NetworkSnapshot) {
    var query by rememberSaveable { mutableStateOf("") }
    val index = remember(snapshot) { ReportIndex(snapshot) }
    val matches = remember(index, query) { index.find(query) }
    var selected by remember(snapshot) { mutableStateOf<ReportEntry?>(null) }
    Column {
        InstrumentField(query, { query = it }, Modifier.fillMaxWidth().testTag("report_search"), singleLine = true,
            label = { Text("Поиск по всему снимку") }, trailingIcon = if (query.isBlank()) null else {
                { InstrumentAuxKey({ query = "" }) { Text("Сбросить") } }
            })
        if (query.isNotBlank()) {
            Text("Найдено: ${matches.size}", style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(vertical = 4.dp))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 185.dp)) {
                items(matches) { entry ->
                    Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { selected = entry }.padding(7.dp)) {
                        Text(entry.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(entry.section, style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
                    }
                }
            }
        }
    }
    selected?.let { entry ->
        InstrumentDialog(onDismissRequest = { selected = null }, title = { Text(entry.title) }, text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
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
