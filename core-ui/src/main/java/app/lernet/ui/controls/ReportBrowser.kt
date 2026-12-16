package app.lernet.ui.controls

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservationFindingGuide
import app.lernet.engine.net.observation.ObservationGuide
import app.lernet.engine.net.observation.ReportEntry
import app.lernet.engine.net.observation.ReportIndex
import app.lernet.engine.net.observation.availabilityDescription
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Null means the current query is still running. Never show hits from an earlier keystroke. */
@Composable
fun rememberReportMatches(snapshot: NetworkSnapshot?, query: String): List<ReportEntry>? {
    if (snapshot == null || query.isBlank()) return emptyList()
    var prepared by remember(snapshot) { mutableStateOf<ReportIndex?>(null) }
    LaunchedEffect(snapshot) {
        prepared = withContext(Dispatchers.Default) { ReportIndex(snapshot) { ensureActive() } }
    }
    val index = prepared ?: return null
    var matches by remember(index, query) { mutableStateOf<List<ReportEntry>?>(null) }
    LaunchedEffect(index, query) {
        matches = withContext(Dispatchers.Default) { index.find(query) { ensureActive() } }
    }
    return matches
}

fun LazyListScope.reportSearch(
    snapshot: NetworkSnapshot,
    query: String,
    matches: List<ReportEntry>?,
    onSource: (String) -> Unit,
    onQuery: (String) -> Unit,
) {
    item("report-search") {
        InstrumentSearch(
            query, { onQuery(it.take(256)) }, "Поиск по всему снимку", Modifier.fillMaxWidth(),
            inputModifier = Modifier.testTag("report_search")
        )
    }
    if (query.isBlank()) return
    item("report-count") {
        Text(
            when {
                matches == null -> "Ищем в снимке…"
                matches.isEmpty() -> "Совпадений нет. Попробуйте адрес, имя сети или название программы."
                else -> "Найдено · ${matches.size}"
            },
            Modifier.testTag("report_match_count"), style = MaterialTheme.typography.labelSmall
        )
    }
    if (matches == null) return
    itemsIndexed(matches) { index, match ->
        var selected by remember(snapshot, match, query) { mutableStateOf(false) }
        Column(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { selected = true }
                .testTag("report-hit-$index").heightIn(min = 48.dp).padding(vertical = 7.dp)
        ) {
            Text(match.title, style = MaterialTheme.typography.bodyMedium)
            Text(match.section, style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
        }
        if (selected) {
            val source = match.source
            val finding = match.finding
            val row = match.row
            val dismiss = { selected = false }
            InstrumentDialog(
                dismiss, title = {
                    Text(
                        if (finding == null) match.title else "Основания из снимка", maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }, text = {
                    if (finding != null) {
                        val explained = remember(snapshot, finding) { ObservationFindingGuide.explain(snapshot, finding) }
                        EvidenceSheet(explained, snapshot.sources.associate { it.id to it.title }) {
                            dismiss()
                            onSource(it)
                        }
                    } else if (source != null) {
                        DialogList(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                Text(
                                    "${source.title} · ${DateFormat.getTimeInstance().format(Date(source.capturedAt))}",
                                    style = MaterialTheme.typography.labelMedium, color = LightGuide.accent
                                )
                                Text(source.availabilityDescription(), color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
                            }
                            if (row != null) {
                                itemsIndexed(row.fields.entries.toList()) { _, (key, value) ->
                                    val label = ObservationGuide.field(key).label
                                    HorizontalDivider(color = LightGuide.rim)
                                    Text(
                                        if (label == key) key else "$label · $key",
                                        style = MaterialTheme.typography.labelSmall, color = LightGuide.muted
                                    )
                                    SelectionContainer { Text(value) }
                                }
                            } else {
                                item {
                                    if (source.explanation.isNotBlank()) Text(source.explanation)
                                    Text("Записей в этом снимке · ${source.rows.size}")
                                }
                            }
                        }
                    }
                }, confirmButton = {
                    InstrumentAuxKey(dismiss, Modifier.testTag("report-hit-close")) { Text("К поиску") }
                },
                dismissButton = if (source == null) {
                    null
                } else {
                    (
                        {
                            InstrumentKey({
                                dismiss()
                                onSource(source.id)
                            }, Modifier.testTag("report-hit-source")) { Text("К источнику") }
                        }
                        )
                }
            )
        }
    }
}
