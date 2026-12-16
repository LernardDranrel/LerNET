package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.lernet.engine.boost.BoostMark
import app.lernet.engine.boost.BoostMinuteRow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The selected column owns this page. Nothing here follows the live minute, network or exit roster. */
@Composable
internal fun BoostMinuteReport(reading: ChartReading, back: () -> Unit) {
    val range = remember(reading) { MinuteLabels(reading) }
    val lines = remember(reading) { reading.chart.minutesIn(reading.index).asReversed() }
    val alerts = remember(lines) { lines.filter(BoostMinuteRow::attention) }
    var issuesOnly by remember(reading) { mutableStateOf(false) }
    var opened by remember(reading, issuesOnly) { mutableStateOf<Long?>(null) }
    val visible = if (issuesOnly) alerts else lines
    InstrumentDialog(
        onDismissRequest = back,
        title = { Text("По минутам") },
        text = {
            DialogList(Modifier.fillMaxWidth().testTag("boost_minutes_list"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    MinuteHeading(
                        range, reading, alerts.isNotEmpty() && alerts.size < lines.size,
                        issuesOnly, visible.any { it.bar.exits.isNotEmpty() }
                    ) { issuesOnly = it }
                }
                visible.forEach { line ->
                    val expanded = opened == line.first
                    item(key = line.first) {
                        MinuteSummary(range.time(line), line, expanded) {
                            opened = if (expanded) null else line.first
                        }
                    }
                    if (expanded) {
                        items(
                            line.bar.exits.entries.sortedByDescending { it.value.evaluated },
                            key = { "exit-${line.first}-${reading.labels.position(it.key)}" }
                        ) { (exit, count) ->
                            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                                Text(reading.labels.title(exit), style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "С ответом · ${count.replied}   Без ответа · ${count.unanswered}",
                                    color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { LightGuideKey("К графику", back, Modifier.fillMaxWidth().testTag("boost_minutes_back")) }
    )
}

@Composable
private fun MinuteHeading(
    range: MinuteLabels,
    reading: ChartReading,
    canFilter: Boolean,
    issuesOnly: Boolean,
    hasExits: Boolean,
    filter: (Boolean) -> Unit
) {
    val total = reading.chart.timeline.bars[reading.index]
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(range.period, style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("boost_minutes_period"))
        Text(reading.source, color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
        Text(
            "За интервал с ответом · ${total.replied}   Без ответа · ${total.unanswered}",
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("boost_minutes_summary")
        )
        if (hasExits) {
            Text(
                "Нажмите на минуту с трафиком, чтобы увидеть выходы.",
                color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
            )
        }
        if (canFilter) {
            InstrumentCheckLine(
                "Без ответа или с пропусками", issuesOnly,
                modifier = Modifier.testTag("boost_minutes_issues"), change = filter
            )
        }
    }
}

@Composable
private fun MinuteSummary(time: String, line: BoostMinuteRow, expanded: Boolean, toggle: () -> Unit) {
    val tag = Modifier.fillMaxWidth().testTag("boost_minute_${line.first}")
    if (line.bar.exits.isEmpty()) {
        Column(tag.semantics(mergeDescendants = true) {}) {
            Text(time, style = MaterialTheme.typography.labelLarge)
            MinuteNote(line)
        }
    } else {
        InstrumentAuxKey(toggle, tag.semantics { stateDescription = if (expanded) "Выходы показаны" else "Показать выходы" }) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val counts = line.bar.counts
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(time, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Text(if (expanded) "▴" else "▾")
                }
                Text(
                    "С ответом · ${counts.replied}   Без ответа · ${counts.unanswered}",
                    color = if (counts.unanswered > 0) LightGuide.warning else LightGuide.accent,
                    style = MaterialTheme.typography.bodySmall,
                )
                MinuteNote(line)
            }
        }
    }
}

@Composable
private fun MinuteNote(line: BoostMinuteRow) {
    val marks = line.bar.marks
    val note = when {
        marks.isEmpty() -> "Нет наблюдений"
        BoostMark.TRUNCATED in marks -> "Часть замеров не поместилась в историю"
        BoostMark.INTERRUPTED in marks && BoostMark.OVERLOAD in marks -> "Перерыв и пропуски из-за нагрузки"
        BoostMark.INTERRUPTED in marks -> "Перерыв в наблюдении"
        BoostMark.OVERLOAD in marks -> "Часть замеров пропущена из-за нагрузки"
        line.bar.counts.evaluated == 0L -> "Наблюдение шло, подходящих соединений не было"
        else -> return
    }
    Text(note, color = if (line.attention) LightGuide.warning else LightGuide.muted, style = MaterialTheme.typography.bodySmall)
}

private class MinuteLabels(reading: ChartReading) {
    private val start = reading.chart.startOf(reading.index)
    private val end = reading.chart.endOf(reading.index)
    private val date = SimpleDateFormat("dd.MM HH:mm", Locale.ROOT)
    private val clock = SimpleDateFormat("HH:mm", Locale.ROOT)
    private val long = date.format(Date(start)).take(5) != date.format(Date(end)).take(5)
    private fun stamp(ms: Long): String = (if (long) date else clock).format(Date(ms))
    val period = date.format(Date(start)) + " – " + stamp(end)
    fun time(row: BoostMinuteRow): String =
        if (row.first == row.last) stamp(row.first) else stamp(row.first) + " – " + stamp(row.last)
}
