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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lernet.engine.site.BreakdownBy
import app.lernet.engine.site.TrafficEntry
import app.lernet.engine.site.TrafficGroup
import app.lernet.engine.site.TrafficWindows
import app.lernet.engine.site.TrafficWindows.Window
import app.lernet.engine.text.TrafficUnits
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TRAFFIC_WINDOW_GUIDE =
    "Считаем от последней записи в выборке. Данные могут охватывать только часть времени. " +
        "Выбери строку для разбора. Отправка без ответа сама по себе не доказывает ошибку."
private const val COMPARE_CHART_GUIDE =
    "Слева от стрелки показан прошлый отрезок, справа выбранный. " +
        "Высота полосы показывает, сколько соединений началось. Прочерк означает, что записей нет."

@Composable
internal fun TrafficCompareDialog(
    snapshot: TrafficGroup,
    partial: Boolean,
    initial: BreakdownBy,
    back: () -> Unit,
    select: (TrafficEntry) -> Unit,
) {
    var minutes by remember { mutableIntStateOf(5) }
    var cursor by remember { mutableStateOf<Long?>(null) }
    var dimension by remember { mutableStateOf(initial) }
    var detail by remember { mutableStateOf<TrafficWindows.Change?>(null) }
    val series = remember(snapshot, minutes) { TrafficWindows(snapshot.entries, minutes) }
    val step = cursor?.let(series::offset) ?: 0L
    val current = series.at(step)
    val earlier = series.at(step + 1)
    val changes = remember(series, step, dimension) { series.compare(step, dimension) }
    val page = key(dimension) { rememberLazyListState() }
    val selected = detail
    val drill = key(selected?.label) { rememberLazyListState() }
    val move: (Long) -> Unit = { offset -> cursor = series.at(offset).untilMs }
    val leave: () -> Unit = { if (detail == null) back() else detail = null }
    InstrumentDialog(leave, title = { Text("Начало соединений") }, text = {
        DialogList(
            Modifier.fillMaxWidth().testTag("period_list"),
            state = if (selected == null) page else drill, verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (selected == null) {
                item {
                    InstrumentTabs(
                        TrafficWindows.DURATIONS, minutes, { "$it мин" }, { minutes = it },
                        tag = { "period_minutes_$it" }
                    )
                }
                item {
                    Column(
                        Modifier.fillMaxWidth().phosphorDisplay().padding(11.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            current.clockRange(), Modifier.testTag("period_range"), style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold, color = LightGuide.phosphor
                        )
                        PeriodChart(series, step, move)
                        PeriodCounts(earlier.group, current.group, Modifier.testTag("period_stats"))
                    }
                }
                item {
                    val older = series.older(step)
                    val newer = series.newer(step)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        InstrumentAuxKey(
                            { older?.let(move) }, Modifier.weight(1f).testTag("period_older"),
                            enabled = older != null
                        ) { Text("‹ Раньше") }
                        InstrumentAuxKey(
                            { newer?.let(move) }, Modifier.weight(1f).testTag("period_newer"),
                            enabled = newer != null
                        ) { Text("Позже ›") }
                    }
                }
                item {
                    Text(
                        COMPARE_CHART_GUIDE,
                        style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                    )
                    if (series.undated > 0) {
                        Text(
                            "Без времени начала · ${series.undated}. Эти записи остались в сводке.",
                            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                        )
                    }
                    if (partial) {
                        Text(
                            "Показаны доступные записи. Часть истории может отсутствовать.",
                            style = MaterialTheme.typography.bodySmall, color = LightGuide.warning
                        )
                    }
                }
                item {
                    InstrumentTabs(
                        snapshot.dimensions, dimension, { it.title() }, { dimension = it },
                        tag = { "period_" + it.name }
                    )
                }
                if (changes.isEmpty()) {
                    item {
                        Text("В обоих отрезках нет записей. Выбери другую полосу или перейди к ближайшим соединениям.")
                    }
                }
                itemsIndexed(changes) { index, change ->
                    Column(
                        Modifier.fillMaxWidth().testTag("period_group_$index")
                            .clickable(role = Role.Button, onClickLabel = "Открыть соединения") { detail = change }
                            .padding(vertical = 5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(change.label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            Text("›", color = LightGuide.accent)
                        }
                        PeriodCounts(change.earlier, change.later)
                        PrintedDivider()
                    }
                }
                item {
                    Text(
                        TRAFFIC_WINDOW_GUIDE,
                        style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                    )
                }
            } else {
                item { Text(selected.label, Modifier.testTag("period_title"), style = MaterialTheme.typography.titleMedium) }
                for ((side, pair) in listOf(current to selected.later, earlier to selected.earlier).withIndex()) {
                    val (span, group) = pair
                    item {
                        Text(
                            (if (side == 0) "Выбрано" else "Перед этим") + " · " + span.clockRange(),
                            color = if (side == 0) LightGuide.phosphor else LightGuide.accent,
                            style = MaterialTheme.typography.labelLarge
                        )
                        if (group.entries.isEmpty()) {
                            Text(
                                "Нет записей", color = LightGuide.muted,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    itemsIndexed(group.entries.sortedByDescending { it.startedAtMs }) { index, row ->
                        val title = if (dimension == BreakdownBy.DESTINATION) row.application else row.destination
                        val hint = listOfNotNull(
                            row.startedAtMs?.let { time(it) }, row.route.takeIf(String::isNotBlank),
                            row.policyRevision?.let { "Версия $it" },
                            when {
                                row.blocked -> "Запрет"
                                row.failed -> "Ошибка"
                                row.silent -> "Без ответа"
                                row.active == true -> "Активно"
                                row.active == null -> "Итог неизвестен"
                                else -> null
                            },
                            if (row.countersKnown) TrafficUnits.bytes(row.total) else null
                        ).joinToString(" · ")
                        InstrumentJackRow(
                            title.ifBlank { "Соединение" }, hint, "", { select(row) },
                            Modifier.testTag("period_entry_${side}_$index")
                        )
                    }
                }
                item {
                    Text(
                        "Байты относятся ко всей записи соединения.", style = MaterialTheme.typography.bodySmall,
                        color = LightGuide.muted
                    )
                }
            }
        }
    }, confirmButton = {
        InstrumentCommand(leave, Modifier.testTag("period_back")) { Text(if (selected == null) "К сводке" else "К сравнению") }
    })
}

private fun time(ms: Long, date: Boolean = false) =
    SimpleDateFormat(if (date) "dd.MM HH:mm:ss" else "HH:mm:ss", Locale.ROOT).format(Date(ms))

private fun Window.clockRange(): String = time(afterMs, true) + " – " +
    time(untilMs, time(untilMs, true).take(5) != time(afterMs, true).take(5))

@Composable
private fun PeriodCounts(before: TrafficGroup, after: TrafficGroup, modifier: Modifier = Modifier) {
    fun TrafficGroup.count(value: Int) = if (entries.isEmpty()) "—" else value.toString()

    @Composable fun line(title: String, previous: Int, next: Int, tone: Color, row: Modifier = Modifier) {
        Row(row.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = tone)
            Text(
                before.count(previous) + " → " + after.count(next), style = MaterialTheme.typography.labelLarge,
                color = tone, fontWeight = FontWeight.SemiBold
            )
        }
    }
    line("Соединений", before.entries.size, after.entries.size, LightGuide.phosphor, modifier)
    if (before.failures + after.failures > 0) line("Ошибок", before.failures, after.failures, LightGuide.problem)
    if (before.silent + after.silent > 0) line("Без ответа", before.silent, after.silent, LightGuide.warning)
    if (before.blocks + after.blocks > 0) line("Запретов", before.blocks, after.blocks, LightGuide.muted)
}

@Composable
private fun PeriodChart(series: TrafficWindows, step: Long, choose: (Long) -> Unit) {
    val page = remember(series, step / TrafficWindows.PAGE_SIZE) { series.page(step) }
    val index = page.indexOfFirst { it.step == step }
    val peak = page.maxOf { it.group.entries.size }.coerceAtLeast(1)
    val focus = Color(0xffffd699)
    val readout = ChartReadout("period_chart", "Выбор отрезка по времени начала", page[index].clockRange())
    val input = Modifier.fillMaxWidth().height(64.dp).seekChart(page, index, page.lastIndex, readout) {
        choose(page[it].step)
    }
    Canvas(input) {
        val pitch = size.width / page.size
        val h = size.height
        val px = 1.dp.toPx()
        val baseline = h - 5 * px
        val cell = pitch * .6f
        for (i in 0..3) {
            val y = baseline * i / 3
            drawLine(Color(0x41468074), Offset(0f, y), Offset(size.width, y), px)
        }
        page.forEachIndexed { column, frame ->
            val count = frame.group.entries.size
            val x = pitch * (column + .5f)
            if (column == index) drawRect(focus.copy(alpha = .14f), Offset(x - pitch * .46f, 0f), Size(pitch * .92f, h))
            if (count > 0) {
                val height = ((baseline - 3 * px) * count / peak).coerceAtLeast(2 * px)
                val color = when (column) {
                    index -> focus
                    index - 1 -> receivingInk
                    else -> receivingInk.copy(alpha = .55f)
                }
                drawRect(color, Offset(x - cell / 2, baseline - height), Size(cell, height))
            } else {
                drawLine(LightGuide.muted, Offset(x - cell / 4, baseline), Offset(x + cell / 4, baseline), px)
            }
            if (column == index) drawLine(focus, Offset(x - cell / 2, h - px), Offset(x + cell / 2, h - px), 2 * px)
        }
    }
}
