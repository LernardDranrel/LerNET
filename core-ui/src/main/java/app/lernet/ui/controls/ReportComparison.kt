package app.lernet.ui.controls

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.engine.net.observation.ChangeKind
import app.lernet.engine.net.observation.EvidenceRow
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservationGuide
import app.lernet.engine.net.observation.SnapshotChange
import app.lernet.engine.net.observation.SnapshotComparison
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Nothing is compared until the history chapter is actually opened. */
class ReportComparison internal constructor(val current: NetworkSnapshot, previous: NetworkSnapshot?) {
    val result = previous?.takeUnless { it === current }?.let { SnapshotComparison(it, current) }
    val signals = result?.signals().orEmpty()
    val counts = result?.changes.orEmpty().groupingBy { it.kind.category }.eachCount()
    internal var kind by mutableStateOf<ChangeKind?>(null)
}

@Composable
fun rememberReportComparison(visible: Boolean, current: NetworkSnapshot?, previous: NetworkSnapshot?): ReportComparison? =
    if (!visible || current == null) null else remember(current, previous) { ReportComparison(current, previous) }

private val ChangeKind.category get() = if (this == ChangeKind.GROUP) ChangeKind.VALUE else this
private val ChangeKind.label get() = when (this) {
    ChangeKind.VALUE -> "Изменено"
    ChangeKind.GROUP -> "Группа записей"
    ChangeKind.APPEARED -> "Добавлено"
    ChangeKind.GONE -> "Убрано"
    ChangeKind.SOURCE -> "Доступность"
}

fun LazyListScope.reportChanges(
    comparison: ReportComparison?,
    pinned: Boolean,
    busy: Boolean,
    refresh: (() -> Unit)?,
    toggleBaseline: (() -> Unit)?,
    query: String,
    search: (String) -> Unit,
) {
    comparison ?: return
    val diff = comparison.result
    item("comparison") {
        ComparisonPlate(comparison, pinned, busy, refresh, toggleBaseline)
    }
    if (diff == null || diff.changes.isEmpty()) return
    item("comparison-search") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            InstrumentSearch(
                query,
                { search(it.take(256)) },
                "Искать в обоих снимках",
                Modifier.fillMaxWidth(),
                inputModifier = Modifier.testTag("change-search")
            )
            if (comparison.counts.size > 1) ComparisonFilters(comparison)
        }
    }
    val rows = diff.filter(query, comparison.kind)
    if (rows.isEmpty()) {
        item("changes-empty") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Среди изменений совпадений нет", style = MaterialTheme.typography.bodyMedium)
                InstrumentAuxKey({
                    comparison.kind = null
                    search("")
                }) { Text("Показать все изменения") }
            }
        }
    } else {
        itemsIndexed(rows) { index, change ->
            ChangeReading(change, diff, index)
        }
    }
}

@Composable
private fun ComparisonPlate(
    comparison: ReportComparison,
    pinned: Boolean,
    busy: Boolean,
    refresh: (() -> Unit)?,
    toggle: (() -> Unit)?,
) {
    val diff = comparison.result
    val before = diff?.previous ?: comparison.current
    val after = if (diff != null) comparison.current else null
    val stacked = LocalDensity.current.fontScale > 1.4f
    InstrumentPlate(Modifier.testTag("snapshot-pair"), fasteners = true) {
        Text("Что поменялось?", style = MaterialTheme.typography.titleMedium)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val first = if (pinned) {
                "Закреплён"
            } else if (diff == null) {
                "Первый"
            } else {
                "Было"
            }
            if (maxWidth < 244.dp || stacked && maxWidth < 410.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TimeWindow(first, before, Modifier.fillMaxWidth())
                    TimeWindow("Стало", after, Modifier.fillMaxWidth())
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TimeWindow(first, before, Modifier.weight(1f))
                    Text("→", style = MaterialTheme.typography.titleLarge, color = LightGuide.accent)
                    TimeWindow("Стало", after, Modifier.weight(1f))
                }
            }
        }
        if (diff == null) {
            Text(
                if (pinned) {
                    "Первый снимок закреплён. Когда сеть изменится, снимите её состояние ещё раз."
                } else {
                    "Нужны два снимка. После смены сети или настройки снимите состояние ещё раз."
                },
                style = MaterialTheme.typography.bodyMedium
            )
        } else {
            Coverage(diff)
            if (comparison.signals.isNotEmpty()) {
                Text("Что стоит проверить", style = MaterialTheme.typography.labelLarge, color = LightGuide.warning)
                comparison.signals.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
        if (refresh == null) return@InstrumentPlate
        ComparisonActions(pinned, busy, refresh, toggle)
    }
}

@Composable
private fun TimeWindow(label: String, snapshot: NetworkSnapshot?, modifier: Modifier) {
    val stamp = remember(snapshot?.finishedAt) {
        snapshot?.let {
            SimpleDateFormat("dd.MM.yy HH:mm:ss", Locale.ROOT).format(Date(it.finishedAt))
        }
    }
    Column(modifier.entryWell(enabled = true, readOnly = true, focused = false, error = false, fraction = null).padding(10.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = LightGuide.muted)
        Text(
            stamp?.substringAfter(' ') ?: "—", color = if (snapshot == null) LightGuide.muted else LightGuide.accent,
            style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace
        )
        Text(stamp?.substringBefore(' ') ?: "Ждём снимок", style = MaterialTheme.typography.labelSmall, color = LightGuide.ink)
    }
}

@Composable
private fun Coverage(diff: SnapshotComparison) {
    val gaps = diff.gaps
    val compared = diff.comparable.size
    val values = remember(diff) { diff.changes.count { it.kind != ChangeKind.SOURCE } }
    val sources = diff.changes.size - values
    val main = when {
        compared == 0 -> "Нет источников с двумя полными снимками"
        values == 0 -> "В сравнимых источниках изменений нет"
        else -> "Изменений · $values"
    }
    Text(main, style = MaterialTheme.typography.titleSmall)
    val ratio = "Сверены источники · $compared из ${compared + gaps.size}"
    Text(
        ratio + if (sources == 0) "" else " · изменилась доступность у $sources",
        style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
    )
    if (gaps.isNotEmpty()) {
        var open by rememberSaveable(diff.current.id, diff.previous.id) { mutableStateOf(false) }
        InstrumentAuxKey({ open = true }, Modifier.testTag("comparison-gaps")) {
            Text("Пропущенные источники · ${gaps.size}", color = LightGuide.warning)
        }
        if (open) {
            InstrumentDialog({ open = false }, title = { Text("Почему пропущены") }, text = {
                DialogList(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item { Text("Для сравнения нужны два полных чтения. Отсутствие доступа не означает, что записи удалены.") }
                    items(gaps) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(it.title, style = MaterialTheme.typography.titleSmall)
                            if (it.before == it.after) {
                                Text("В обоих снимках · ${it.before}", style = MaterialTheme.typography.bodySmall)
                            } else {
                                BeforeAfter(it.before, it.after)
                            }
                            HorizontalDivider(color = LightGuide.rim)
                        }
                    }
                }
            }, confirmButton = { InstrumentKey({ open = false }) { Text("К сравнению") } })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComparisonFilters(comparison: ReportComparison) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        InstrumentChoice(comparison.kind == null, { comparison.kind = null }, { Text("Все") })
        comparison.counts.forEach { (kind, count) ->
            InstrumentChoice(
                comparison.kind == kind, { comparison.kind = kind },
                { Text("${kind.label} · $count") }, Modifier.testTag("comparison-filter-${kind.name}")
            )
        }
    }
}

@Composable
private fun ChangeReading(change: SnapshotChange, diff: SnapshotComparison, index: Int) {
    var open by remember(change, diff) { mutableStateOf(false) }
    val fields = change.changedFields
    val original = remember(change, diff) { diff.rowsFor(change) }
    val feature = fields.map { ObservationGuide.field(it).label }.take(3).joinToString()
    val subhead = listOf(
        diff.title(change.sourceId),
        feature
    ).filter { it.isNotBlank() && it != change.title }.distinctBy { it.lowercase() }.joinToString(" · ")
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Открыть сравнение") { open = true }
                .testTag("network-change-$index").padding(vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(
                        change.kind.label, style = MaterialTheme.typography.labelSmall,
                        color = if (change.kind == ChangeKind.SOURCE) LightGuide.warning else LightGuide.accent
                    )
                    Text(change.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (subhead.isNotEmpty()) {
                        Text(
                            subhead, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted,
                            maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Text("›", style = MaterialTheme.typography.titleLarge, color = LightGuide.accent)
            }
            if (change.kind == ChangeKind.VALUE && fields.size == 1) {
                val key = fields.single()
                val a = original?.before?.singleOrNull()?.fields?.get(key)
                val b = original?.after?.singleOrNull()?.fields?.get(key)
                Text(
                    displayValue(key, a) + " → " + displayValue(key, b), style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
        }
        HorizontalDivider(color = LightGuide.rim)
    }
    if (open) {
        ChangeDialog(change, diff) { open = false }
    }
}

private fun LazyListScope.sourceRows(title: String, records: List<EvidenceRow>) {
    if (records.isEmpty()) return
    itemsIndexed(records) { index, row ->
        var expanded by remember(row) { mutableStateOf(false) }
        val suffix = if (records.size > 1) " · ${index + 1} из ${records.size}" else ""
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            InstrumentAuxKey({ expanded = !expanded }, Modifier.fillMaxWidth()) {
                Text("$title · " + (if (expanded) "Свернуть запись" else "Исходная запись") + suffix)
            }
            if (expanded) {
                SelectionContainer { Text(row.title, style = MaterialTheme.typography.titleSmall) }
                row.fields.forEach { (key, value) ->
                    val field = ObservationGuide.field(key)
                    Text(field.label, style = MaterialTheme.typography.labelLarge, color = LightGuide.accent)
                    SelectionContainer {
                        Text(if (key == field.label) value else "$key · $value", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

private fun displayValue(key: String, value: String?) = when {
    value == null -> "Нет поля"
    value.isBlank() -> "Пусто"
    else -> ObservationGuide.fieldValue(key, value)
}

@Composable
private fun BeforeAfter(before: String, after: String) {
    SelectionContainer {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("Было", style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
            Text(before, style = MaterialTheme.typography.bodyMedium)
            Text("Стало", style = MaterialTheme.typography.labelSmall, color = LightGuide.accent)
            Text(after, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComparisonActions(pinned: Boolean, busy: Boolean, refresh: () -> Unit, toggle: (() -> Unit)?) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        InstrumentKey(refresh, Modifier.testTag("comparison-refresh"), enabled = !busy) {
            Text(if (busy) "Снимаем…" else "Снять ещё")
        }
        if (toggle != null) {
            InstrumentAuxKey(toggle, Modifier.testTag("comparison-pin"), enabled = !busy) {
                Text(if (pinned) "Открепить" else "Закрепить текущий")
            }
        }
    }
    Text(
        if (pinned) {
            "Обновление сохранит первый снимок. После открепления сравним два последних."
        } else {
            "Закрепите снимок, чтобы сравнить с ним несколько подключений."
        },
        style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
    )
}

@Composable
private fun ChangeDialog(change: SnapshotChange, diff: SnapshotComparison, close: () -> Unit) {
    val fields = change.changedFields
    val original = remember(change, diff) { diff.rowsFor(change) }
    InstrumentDialog(close, title = {
        Text(change.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }, text = {
        DialogList(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(diff.title(change.sourceId), style = MaterialTheme.typography.labelLarge, color = LightGuide.accent)
                Text(
                    ObservationGuide.source(change.sourceId, diff.current.platform).meaning,
                    style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                )
            }
            if (change.kind == ChangeKind.VALUE && original != null) {
                val a = original.before.single()
                val b = original.after.single()
                if (a.title != b.title) item { BeforeAfter(a.title, b.title) }
                items(fields) { key ->
                    val field = ObservationGuide.field(key)
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(field.label, style = MaterialTheme.typography.titleSmall)
                        BeforeAfter(displayValue(key, a.fields[key]), displayValue(key, b.fields[key]))
                        Text(field.meaning, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                    }
                }
            } else if (change.kind == ChangeKind.GROUP) {
                item {
                    Text("У нескольких записей один идентификатор. Показаны обе группы без догадки, какая строка чему соответствует.")
                }
            } else if (change.kind == ChangeKind.SOURCE || original == null) {
                item { BeforeAfter(change.before, change.after) }
            }
            original?.let {
                sourceRows("Было", it.before)
                sourceRows("Стало", it.after)
            }
            item {
                Text(
                    "Снимки показывают разницу. По ним нельзя установить, кто изменил настройку и как это повлияло на связь.",
                    style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                )
            }
        }
    }, confirmButton = { InstrumentKey(close) { Text("К изменениям") } })
}
