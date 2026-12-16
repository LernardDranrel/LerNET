package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lernet.engine.net.observation.FindingKind
import app.lernet.engine.net.observation.NetworkFinding
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservationFindingGuide

/** Keep the same keys when a filter hides a preceding row, even for imported reports with repeated codes. */
fun LazyListScope.findingDossier(
    snapshot: NetworkSnapshot,
    selected: FindingKind?,
    onSelect: (FindingKind?) -> Unit,
    onSource: (String) -> Unit,
) {
    val findings = snapshot.findings
    if (findings.isEmpty()) return
    val counts = findings.groupingBy { it.kind }.eachCount()
    if (counts.size > 1 || selected != null) {
        item("finding-filters") {
            FindingFilters(findings.size, counts, selected, onSelect)
        }
    }
    val shown = findings.indices.filter { selected == null || findings[it].kind == selected }
    if (shown.isEmpty()) {
        item("finding-reset") {
            InstrumentAuxKey({ onSelect(null) }, Modifier.testTag("report-finding-reset")) {
                Text("В этой группе нет наблюдений · Показать все")
            }
        }
        return
    }
    val repeated = findings.groupingBy { it.code }.eachCount().filterValues { it > 1 }.keys
    items(shown.size, key = { slot ->
        val index = shown[slot]
        val code = findings[index].code
        if (code in repeated) "repeated-finding:$index" else "finding:$code"
    }) { slot ->
        val index = shown[slot]
        val finding = findings[index]
        var open by rememberSaveable(snapshot.id, finding) { mutableStateOf(false) }
        val label = when (finding.kind) {
            FindingKind.FACT -> "Факт"
            FindingKind.POTENTIAL_CONFLICT -> "Возможный конфликт"
            FindingKind.INSUFFICIENT_DATA -> "Не хватает данных"
        }
        val tint = when (finding.kind) {
            FindingKind.FACT -> Color(0xff315748)
            FindingKind.POTENTIAL_CONFLICT -> Color(0xff73431b)
            FindingKind.INSUFFICIENT_DATA -> Color(0xff50564c)
        }
        FindingLine(
            finding, label, tint, open,
            Modifier.fillMaxWidth().clip(InstrumentShapes.small).background(LightGuide.paper)
                .clickable(role = Role.Button) { open = true }.testTag("network-finding-${finding.code}")
                .heightIn(min = 48.dp).padding(horizontal = 12.dp)
        )
        if (open) {
            InstrumentDialog(onDismissRequest = { open = false }, title = { Text("Основания из снимка") }, text = {
                val explained = remember(snapshot, finding) { ObservationFindingGuide.explain(snapshot, finding) }
                EvidenceSheet(explained, snapshot.sources.associate { it.id to it.title }) {
                    open = false
                    onSource(it)
                }
            }, confirmButton = {
                InstrumentAuxKey(
                    { open = false },
                    modifier = Modifier.testTag("report_finding_close")
                ) { Text("К выводам") }
            })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FindingFilters(
    total: Int,
    counts: Map<FindingKind, Int>,
    selected: FindingKind?,
    onSelect: (FindingKind?) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        InstrumentChoice(
            selected == null, { onSelect(null) }, { Text("Все · $total") },
            modifier = Modifier.testTag("report-finding-ALL")
        )
        for ((kind, label) in findingKinds) {
            val count = counts[kind] ?: 0
            InstrumentChoice(
                selected == kind, { onSelect(if (selected == kind) null else kind) },
                { Text("$label · $count") }, modifier = Modifier.testTag("report-finding-${kind.name}"),
                enabled = count > 0 || selected == kind
            )
        }
    }
}

private val findingKinds = listOf(
    FindingKind.POTENTIAL_CONFLICT to "Проверить",
    FindingKind.FACT to "Факты",
    FindingKind.INSUFFICIENT_DATA to "Пробелы данных",
)

@Composable
internal fun EvidenceSheet(finding: NetworkFinding, sources: Map<String, String>, onSource: (String) -> Unit) {
    var count by rememberSaveable(finding) { mutableIntStateOf(4) }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(finding.title, style = MaterialTheme.typography.titleMedium, color = LightGuide.ink)
        PrintedDivider()
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (finding.explanation.isNotBlank()) Text(finding.explanation, style = MaterialTheme.typography.bodyMedium)
                EvidenceParagraph("Как мы это определили", finding.reason)
                EvidenceParagraph("На что это может повлиять", finding.impact)
                EvidenceParagraph(
                    "Что проверить дальше",
                    finding.nextSteps.mapIndexed { i, step -> "${i + 1}. $step" }.joinToString("\n\n")
                )
                for (item in finding.relatedItems.take(count)) {
                    GroupLegend(item.title)
                    item.fields.forEach { (name, value) -> EvidenceParagraph(name, value) }
                }
                if (finding.relatedItems.isEmpty()) {
                    finding.evidence.take(count).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        val total = finding.relatedItems.size.takeIf { it > 0 } ?: finding.evidence.size
        if (count < total) {
            InstrumentAuxKey({ count += 8 }, Modifier.testTag("report-finding-more")) {
                Text("Ещё ${minOf(8, total - count)}")
            }
        }
        if (finding.sourceIds.isNotEmpty()) {
            GroupLegend("Источники")
            for (id in finding.sourceIds) {
                val title = sources[id]
                if (title == null) {
                    Text(
                        "$id · источник отсутствует в снимке", color = LightGuide.muted,
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    InstrumentAuxKey({ onSource(id) }, modifier = Modifier.testTag("report-source-$id")) { Text(title) }
                }
            }
        }
    }
}

@Composable
private fun EvidenceParagraph(title: String, value: String) {
    if (value.isBlank()) return
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = LightGuide.accent)
        Text(value, style = MaterialTheme.typography.bodySmall, color = LightGuide.ink)
    }
}
