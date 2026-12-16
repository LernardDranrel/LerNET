package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lernet.engine.site.BreakdownBy
import app.lernet.engine.site.TrafficEntry
import app.lernet.engine.site.TrafficGroup
import app.lernet.engine.text.TrafficUnits
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The selection lives above the scrolling list so evicting an anchor row cannot dismiss the snapshot. */
class TrafficSummary<T> internal constructor(internal val capture: (T) -> T) {
    internal var frozen by mutableStateOf<List<Pair<T, TrafficEntry>>?>(null)
    internal var limited by mutableStateOf(false)
}

@Composable
fun <T> rememberTrafficSummary(owner: Any? = null, capture: (T) -> T = { it }, select: (T) -> Unit): TrafficSummary<T> {
    val latest by rememberUpdatedState(capture)
    val state = remember(owner) { TrafficSummary<T> { latest(it) } }
    state.frozen?.let { captured ->
        val snapshot = remember(captured) { TrafficGroup("", captured.map { it.second }) }
        TrafficSummaryDialog(snapshot, state.limited, { state.frozen = null }) { entry ->
            val chosen = captured.firstOrNull { it.second === entry }?.first
            state.frozen = null
            if (chosen != null) select(chosen)
        }
    }
    return state
}

@Composable
fun <T> TrafficSummaryKey(
    summary: TrafficSummary<T>,
    rows: List<T>,
    describe: (T) -> TrafficEntry?,
    modifier: Modifier = Modifier,
    partial: Boolean = false
) {
    InstrumentAuxKey({
        val captured = rows.mapNotNull { item -> describe(item)?.let { summary.capture(item) to it } }
        summary.limited = partial || captured.size < rows.size
        summary.frozen = captured
    }, modifier.testTag("traffic_summary"), enabled = rows.isNotEmpty()) { Text("Сводка") }
}
internal fun BreakdownBy.title() = when (this) {
    BreakdownBy.APPLICATION -> "Программы"
    BreakdownBy.DESTINATION -> "Адреса"
    BreakdownBy.ROUTE -> "Выходы"
    BreakdownBy.REVISION -> "Версии"
}

@Composable
private fun TrafficSummaryDialog(snapshot: TrafficGroup, partial: Boolean, close: () -> Unit, select: (TrafficEntry) -> Unit) {
    var groupBy by remember { mutableStateOf(BreakdownBy.APPLICATION) }
    var comparing by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<TrafficGroup?>(null) }
    var filter by remember(groupBy) { mutableStateOf("") }
    val groups = remember(groupBy, snapshot) { snapshot.groups(groupBy) }
    val matches = remember(groups, filter) {
        val terms = filter.trim().split(Regex("\\s+"))
        if (filter.isBlank()) groups else groups.filter { group -> terms.all { group.label.contains(it, ignoreCase = true) } }
    }
    // A group has its own drill-down. Returning restores the exact position in the summary.
    val page = key(groupBy) { rememberLazyListState() }
    val drill = key(groupBy, selected?.label) { rememberLazyListState() }
    val current = selected
    val summary = current ?: snapshot
    if (comparing) {
        TrafficCompareDialog(summary, partial, groupBy, { comparing = false }, select)
        return
    }
    InstrumentDialog(
        { if (current == null) close() else selected = null },
        title = { Text("Сводка трафика") }, text = {
            DialogList(
                Modifier.fillMaxWidth().testTag("traffic_summary_list"),
                state = if (current == null) page else drill, verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                item {
                    if (current == null) {
                        InstrumentTabs(
                            snapshot.dimensions, groupBy, { it.title() }, { groupBy = it },
                            tag = { "breakdown_" + it.name }
                        )
                    } else {
                        Text(current.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
                item {
                    Column(Modifier.fillMaxWidth().phosphorDisplay().padding(11.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            "Соединений · " + summary.entries.size + "     Активных · " + summary.active,
                            Modifier.testTag("breakdown_total"), color = LightGuide.phosphor
                        )
                        if (summary.missingCounters < summary.entries.size) Volume(summary.upload, summary.download, summary.total)
                        if (summary.missingCounters > 0) {
                            Text(
                                "Без полных счётчиков · " + summary.missingCounters,
                                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                            )
                        }
                        if (summary.failures > 0 || summary.blocks > 0) {
                            Text(
                                "Ошибок · ${summary.failures}     Запретов · ${summary.blocks}",
                                style = MaterialTheme.typography.bodySmall, color = LightGuide.warning
                            )
                        }
                        if (summary.unknown > 0) {
                            Text(
                                "Состояние неизвестно · " + summary.unknown,
                                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                            )
                        }
                        if (summary.sentWithoutIncoming > 0) {
                            Text(
                                "Была отправка без входящих данных · " + summary.sentWithoutIncoming,
                                style = MaterialTheme.typography.bodySmall, color = LightGuide.warning
                            )
                        }
                    }
                }
                item {
                    Text(
                        if (partial) {
                            "В сводке только доступные записи. Часть истории может отсутствовать."
                        } else {
                            "Снимок текущей выборки. Объём за время жизни соединений, без пересчёта в скорость."
                        },
                        color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
                    )
                    if (summary.sentWithoutIncoming > 0) {
                        Text(
                            "Отсутствие входящих данных само по себе не доказывает сбой.",
                            color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                if (current == null) {
                    if (groups.size > 7) {
                        item {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                InstrumentSearch(
                                    filter, { filter = it.take(128) }, "Найти в сводке", Modifier.fillMaxWidth(),
                                    inputModifier = Modifier.testTag("flow_summary_search")
                                )
                                if (filter.isNotBlank()) {
                                    Text(
                                        "Групп · ${matches.size} из ${groups.size}. Итоги выше по всей выборке.",
                                        Modifier.testTag("flow_summary_matches"),
                                        style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                                    )
                                }
                            }
                        }
                    }
                    if (matches.isEmpty()) item { Text(if (groups.isEmpty()) "В выборке нет подходящих записей" else "Нет совпадений") }
                    itemsIndexed(matches) { index, group ->
                        Column(
                            Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Открыть соединения") {
                                selected = group
                            }.testTag("breakdown_group_" + index).padding(vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(group.label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                Text(group.entries.size.toString() + "  ›", color = LightGuide.accent)
                            }
                            if (group.missingCounters == group.entries.size) {
                                Text(
                                    "Нет счётчиков", color = LightGuide.muted,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            } else {
                                Volume(group.upload, group.download, snapshot.total)
                            }
                            if (groupBy != BreakdownBy.ROUTE && group.routes.size > 1) {
                                Text(
                                    "Разных выходов · " + group.routes.size,
                                    color = LightGuide.muted,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            PrintedDivider()
                        }
                    }
                } else {
                    itemsIndexed(current.entries.sortedByDescending { it.startedAtMs ?: 0L }) { index, entry ->
                        val time = entry.startedAtMs?.takeIf { it > 0L }?.let {
                            SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date(it))
                        } ?: "Время неизвестно"
                        val title = if (groupBy == BreakdownBy.DESTINATION) entry.application else entry.destination
                        val hint = listOfNotNull(
                            time, entry.route, if (entry.countersKnown) TrafficUnits.bytes(entry.total) else null,
                            entry.policyRevision?.let { "Версия $it" }
                        ).filter { it.isNotBlank() }.joinToString(" · ")
                        InstrumentJackRow(
                            title.ifBlank { "Соединение" }, hint, "", { select(entry) },
                            Modifier.testTag("breakdown_entry_" + index)
                        )
                    }
                }
            }
        }, confirmButton = { InstrumentCommand(close, Modifier.testTag("breakdown_close")) { Text("Закрыть") } },
        dismissButton = when {
            current != null -> (
                {
                    InstrumentAuxKey({ selected = null }, Modifier.testTag("breakdown_back")) { Text("К сводке") }
                }
                )
            summary.entries.any { (it.startedAtMs ?: 0L) in 1L..253_402_300_799_999L } -> (
                {
                    InstrumentAuxKey({ comparing = true }, Modifier.testTag("breakdown_compare")) { Text("По времени") }
                }
                )
            else -> null
        }
    )
}

@Composable
private fun Volume(upload: Long, download: Long, total: Long) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("↑ " + TrafficUnits.bytes(upload), Modifier.weight(1f), color = sendingInk, style = MaterialTheme.typography.labelLarge)
        Text("↓ " + TrafficUnits.bytes(download), Modifier.weight(1f), color = receivingInk, style = MaterialTheme.typography.labelLarge)
    }
    Canvas(Modifier.fillMaxWidth().height(9.dp)) {
        val w = size.width
        val h = size.height
        val base = total.coerceAtLeast(1L).toFloat()
        val sent = (w * (upload / base)).coerceIn(0f, w)
        val all = (sent + w * (download / base)).coerceIn(sent, w)
        drawRect(Color(0xff0c1919))
        fun strip(start: Float, end: Float, color: Color) {
            if (start >= end) return
            drawLine(color, Offset(start, h / 2), Offset(end, h / 2), h * .64f)
            drawLine(Color.White.copy(alpha = .46f), Offset(start, h * .21f), Offset(end, h * .21f))
        }
        strip(0f, sent, sendingInk)
        strip(sent, all, receivingInk)
        for (i in 1 until 40) drawLine(Color(0x65102020), Offset(w * i / 40, 0f), Offset(w * i / 40, h))
    }
}
