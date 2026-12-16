package app.lernet.ui.controls

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lernet.engine.net.observation.EvidenceRow
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservationGuide
import app.lernet.engine.net.observation.ObservationSource

/** Source entries live in the report itself. A record opens its own sheet with one list of fields. */
fun LazyListScope.reportSource(
    source: ObservationSource,
    snapshot: NetworkSnapshot?,
    query: String,
    platform: String,
    steps: List<String> = emptyList(),
    icon: @Composable (EvidenceRow) -> Unit = {}
) {
    val titleMatches = source.title.contains(query, true) || source.id.contains(query, true)
    val rows = if (titleMatches) {
        source.rows
    } else {
        source.rows.filter { row ->
            row.title.contains(query, true) || row.fields.any { (key, value) -> key.contains(query, true) || value.contains(query, true) }
        }
    }
    item("guide:" + source.id) {
        SourceGuide(source, platform, steps)
    }
    if (rows.isEmpty()) item { Text(if (query.isBlank()) "Доступных записей нет." else "Совпадений нет.") }
    itemsIndexed(rows, key = { index, row -> "record:${source.id}:$index:${row.id}" }) { _, row ->
        ReportRecord(source, snapshot, row, icon)
    }
}

@Composable
private fun ReportParagraph(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = LightGuide.accent)
        SelectionContainer { Text(body, style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
private fun SourceGuide(source: ObservationSource, platform: String, steps: List<String>) {
    val guide = ObservationGuide.source(source.id, platform)
    var open by rememberSaveable(source.id) { mutableStateOf(false) }
    InstrumentJackRow(
        "Как читать эти данные", ObservationGuide.availability(source), "", { open = true },
        Modifier.testTag("network-guide-${source.id}")
    )
    if (open) {
        InstrumentDialog({ open = false }, title = { Text(source.title) }, text = {
            DialogList(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { ReportParagraph("Что показывает источник", guide.meaning) }
                if (steps.isNotEmpty()) {
                    item {
                        ReportParagraph("С чего начать", steps.mapIndexed { i, step -> "${i + 1}. $step" }.joinToString("\n\n"))
                    }
                }
                if (source.detail.isNotBlank()) item { ReportParagraph("Результат чтения", source.detail) }
                item { ReportParagraph("На что смотрим", guide.inspect) }
                item { ReportParagraph("Когда стоит проверить", guide.attention) }
                item { ReportParagraph("Чего данные не доказывают", guide.limits) }
            }
        }, confirmButton = { InstrumentAuxKey({ open = false }) { Text("К записям") } })
    }
}

@Composable
private fun ReportRecord(
    source: ObservationSource,
    snapshot: NetworkSnapshot?,
    row: EvidenceRow,
    icon: @Composable (EvidenceRow) -> Unit,
) {
    val reading = remember(snapshot, source.id, row) { ObservationGuide.row(source.id, row, snapshot) }
    var open by rememberSaveable(snapshot?.id, source.id, row.id) { mutableStateOf(false) }
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { open = true }
                .testTag("network-row-${row.id}").heightIn(min = 52.dp).padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            icon(row)
            Column(Modifier.weight(1f)) {
                Text(row.title, style = MaterialTheme.typography.titleSmall)
                if (reading.summary != row.title) {
                    Text(
                        reading.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = LightGuide.muted
                    )
                }
            }
            Text("›", color = LightGuide.accent)
        }
        HorizontalDivider(color = LightGuide.rim)
    }
    if (open) {
        InstrumentDialog({ open = false }, title = { Text(row.title) }, text = {
            DialogList(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { ReportParagraph("Что означает эта запись", reading.interpretation) }
                items(row.fields.toList(), key = { it.first }) { (key, raw) ->
                    val field = ObservationGuide.field(key)
                    val value = ObservationGuide.fieldValue(key, raw)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        HorizontalDivider(color = LightGuide.rim)
                        Text(field.label, style = MaterialTheme.typography.labelLarge, color = LightGuide.accent)
                        SelectionContainer { Text(value) }
                        Text(field.meaning, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                        if (key != field.label || raw != value) {
                            SelectionContainer {
                                Text(
                                    if (raw == value) "Поле ОС · $key" else "Поле ОС · $key · $raw",
                                    style = MaterialTheme.typography.labelSmall, color = LightGuide.muted
                                )
                            }
                        }
                    }
                }
            }
        }, confirmButton = { InstrumentAuxKey({ open = false }) { Text("К записям") } })
    }
}
