package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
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
class TrafficSummary<T> internal constructor() {
    internal var frozen by mutableStateOf<List<Pair<T, TrafficEntry>>?>(null)
    internal var limited by mutableStateOf(false)
}

@Composable
fun <T> rememberTrafficSummary(select: (T) -> Unit): TrafficSummary<T> {
    val state = remember { TrafficSummary<T>() }
    state.frozen?.let { captured ->
        val snapshot = remember(captured) { TrafficGroup("", captured.map { it.second }) }
        TrafficSummaryDialog(snapshot, state.limited, { state.frozen = null }) { entry ->
            val owner = captured.firstOrNull { it.second === entry }?.first
            state.frozen = null
            if (owner != null) select(owner)
        }
    }
    return state
}

@Composable
fun <T> TrafficSummaryKey(summary: TrafficSummary<T>, rows: List<T>, describe: (T) -> TrafficEntry?,
    modifier: Modifier = Modifier, partial: Boolean = false) {
    InstrumentAuxKey({
        val captured = rows.mapNotNull { item -> describe(item)?.let { item to it } }
        summary.limited = partial || captured.size < rows.size
        summary.frozen = captured
    }, modifier.testTag("traffic_summary"), enabled = rows.isNotEmpty()) { Text("Сводка") }
}
private fun BreakdownBy.title() = when (this) {
    BreakdownBy.APPLICATION -> "Программы"
    BreakdownBy.DESTINATION -> "Адреса"
    BreakdownBy.ROUTE -> "Выходы"
}

@Composable
private fun TrafficSummaryDialog(snapshot: TrafficGroup, partial: Boolean, close: () -> Unit, select: (TrafficEntry) -> Unit) {
    var groupBy by remember { mutableStateOf(BreakdownBy.APPLICATION) }
    var selected by remember { mutableStateOf<TrafficGroup?>(null) }
    var filter by remember(groupBy) { mutableStateOf("") }
    val groups = remember(groupBy, snapshot) { snapshot.groups(groupBy) }
    val matches = remember(groups, filter) { groups.filter { it.label.contains(filter.trim(), ignoreCase = true) } }
    // A group has its own drill-down. Returning restores the exact position in the summary.
    val page = key(groupBy) { rememberLazyListState() }
    val drill = key(groupBy, selected?.label) { rememberLazyListState() }
    val current = selected
    val summary = current ?: snapshot
    InstrumentDialog({ if (current == null) close() else selected = null },
        title = { Text("Сводка трафика") }, text = {
            LazyColumn(Modifier.fillMaxWidth().testTag("traffic_summary_list"),
                state = if (current == null) page else drill, verticalArrangement = Arrangement.spacedBy(7.dp)) {
                item {
                    if (current == null) InstrumentTabs(BreakdownBy.entries, groupBy, { it.title() }, { groupBy = it },
                        tag = { "breakdown_" + it.name })
                    else Text(current.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                item {
                    Column(Modifier.fillMaxWidth().phosphorDisplay().padding(11.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("Соединений · " + summary.entries.size + "     Активных · " + summary.active,
                            Modifier.testTag("breakdown_total"), color = LightGuide.phosphor)
                        Volume(summary.upload, summary.download, summary.total)
                        if (summary.unknown > 0) Text("Состояние неизвестно · " + summary.unknown,
                            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                        if (summary.sentWithoutIncoming > 0) Text("Была отправка без входящих данных · " + summary.sentWithoutIncoming,
                            style = MaterialTheme.typography.bodySmall, color = LightGuide.warning)
                    }
                }
                item {
                    Text(if (partial) "История неполная. Учтена только сохранённая часть текущей выборки."
                        else "Снимок текущей выборки. Объём за время жизни соединений, без пересчёта в скорость.",
                        color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
                    if (summary.sentWithoutIncoming > 0) Text("Отсутствие входящих данных само по себе не доказывает сбой.",
                        color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
                }
                if (current == null) {
                    if (groups.size > 7) item {
                        InstrumentSearch(filter, { filter = it }, "Найти в сводке", Modifier.fillMaxWidth())
                    }
                    if (matches.isEmpty()) item { Text(if (groups.isEmpty()) "В выборке нет подходящих записей" else "Нет совпадений") }
                    itemsIndexed(matches) { index, group ->
                        Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Открыть соединения") {
                            selected = group
                        }.testTag("breakdown_group_" + index).padding(vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(group.label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                Text(group.entries.size.toString() + "  ›", color = LightGuide.accent)
                            }
                            Volume(group.upload, group.download, snapshot.total)
                            if (groupBy != BreakdownBy.ROUTE && group.routes.size > 1) {
                                Text("Разных выходов · " + group.routes.size, color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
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
                        val hint = listOf(time, entry.route, TrafficUnits.bytes(entry.total)).filter { it.isNotBlank() }.joinToString(" · ")
                        InstrumentJackRow(title.ifBlank { "Соединение" }, hint, "", { select(entry) },
                            Modifier.testTag("breakdown_entry_" + index))
                    }
                }
            }
        }, confirmButton = { InstrumentCommand(close, Modifier.testTag("breakdown_close")) { Text("Закрыть") } },
        dismissButton = if (current == null) null else ({
            InstrumentAuxKey({ selected = null }, Modifier.testTag("breakdown_back")) { Text("К сводке") }
        }))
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
