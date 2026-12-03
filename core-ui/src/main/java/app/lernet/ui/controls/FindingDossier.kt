package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.lernet.engine.net.observation.FindingKind
import app.lernet.engine.net.observation.NetworkFinding
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservationFindingGuide

/** Each finding belongs to the report's scroll surface. Opening its evidence preserves that position. */
fun androidx.compose.foundation.lazy.LazyListScope.findingDossier(snapshot: NetworkSnapshot, findings: List<NetworkFinding>, onSource: (String) -> Unit) {
    items(findings, key = { "finding:" + it.code }) { finding ->
        var open by rememberSaveable(snapshot.id) { mutableStateOf(false) }
        val label = when (finding.kind) {
            FindingKind.FACT -> "Факт"
            FindingKind.POTENTIAL_CONFLICT -> "Возможный конфликт"
            FindingKind.INSUFFICIENT_DATA -> "Не хватает данных"
        }
        val tint = when (finding.kind) {
            FindingKind.FACT -> androidx.compose.ui.graphics.Color(0xff315748)
            FindingKind.POTENTIAL_CONFLICT -> androidx.compose.ui.graphics.Color(0xff73431b)
            FindingKind.INSUFFICIENT_DATA -> androidx.compose.ui.graphics.Color(0xff50564c)
        }
        FindingLine(finding, label, tint, open, Modifier.fillMaxWidth().clip(InstrumentShapes.small).background(LightGuide.paper)
            .clickable(role = Role.Button) { open = true }.testTag("network-finding-${finding.code}")
            .heightIn(min = 48.dp).padding(horizontal = 12.dp))
        if (open) InstrumentDialog(onDismissRequest = { open = false }, title = { Text("Основания из снимка") }, text = {
            val explained = remember(snapshot, finding) { ObservationFindingGuide.explain(snapshot, finding) }
            EvidenceSheet(explained, snapshot.sources.associate { it.id to it.title }) { open = false; onSource(it) }
        }, confirmButton = { InstrumentAuxKey({ open = false }, modifier = Modifier.testTag("report_finding_close")) { Text("К выводам") } })
    }
}

@Composable
private fun EvidenceSheet(finding: NetworkFinding, sources: Map<String, String>, onSource: (String) -> Unit) {
    var count by rememberSaveable { mutableIntStateOf(4) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(finding.title, style = MaterialTheme.typography.titleMedium, color = LightGuide.ink)
        PrintedDivider()
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (finding.explanation.isNotBlank()) Text(finding.explanation, style = MaterialTheme.typography.bodyMedium)
                EvidenceParagraph("Как мы это определили", finding.reason)
                EvidenceParagraph("На что это может повлиять", finding.impact)
                EvidenceParagraph("Что проверить дальше", finding.nextSteps.mapIndexed { i, step -> "${i + 1}. $step" }.joinToString("\n\n"))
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
            InstrumentAuxKey({ count += 8 }) { Text("Ещё ${minOf(8, total - count)}") }
        }
        if (finding.sourceIds.isNotEmpty()) {
            GroupLegend("Источники")
            for (id in finding.sourceIds) {
                InstrumentAuxKey({ onSource(id) }, modifier = Modifier.testTag("report-source-$id")) { Text(sources[id] ?: id) }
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
