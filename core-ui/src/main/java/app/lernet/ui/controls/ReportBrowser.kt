package app.lernet.ui.controls

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ReportEntry
import app.lernet.engine.net.observation.ReportIndex
import java.text.DateFormat
import java.util.Date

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
