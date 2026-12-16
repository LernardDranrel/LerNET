package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.lernet.engine.boost.BoostExitLabels
import app.lernet.engine.boost.BoostHistory
import app.lernet.engine.boost.BoostMark
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostRange
import app.lernet.engine.boost.BoostTimeline
import app.lernet.engine.boost.BoostTrafficChart
import app.lernet.engine.boost.BoostTrafficHistory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal class ChartReading(
    val chart: BoostTrafficChart,
    val index: Int,
    val labels: BoostExitLabels,
    val network: BoostNetwork?,
    val source: String,
)

private fun Set<BoostMark>.incomplete() = any { it != BoostMark.OBSERVED }

private fun BoostTimeline.minuteLabel(selected: Int?): String? {
    val width = (stepMs / BoostTrafficHistory.PERIOD_MS).toInt()
    val possible = if (selected == null) bars.size * width else width
    val observed = selected?.let { readings[it].observedMinutes } ?: observedMinutes
    if (observed == 0 || possible == 1) return null
    return "Минут с данными · $observed из $possible"
}

private fun BoostTimeline.noteFor(selected: Int?): String? {
    val interval = selected?.let(coverage::get) ?: marks
    val counts = selected?.let(bars::get) ?: total
    return when {
        marks.isEmpty() -> null
        interval.isEmpty() -> "За этот интервал наблюдений нет."
        selected == null && interval.incomplete() -> "Двойная метка под столбцом означает неполные данные."
        BoostMark.TRUNCATED in interval -> "Самые ранние замеры не поместились в историю."
        BoostMark.INTERRUPTED in interval && BoostMark.OVERLOAD in interval ->
            "В наблюдении был перерыв. Часть замеров пропущена из-за нагрузки."
        BoostMark.INTERRUPTED in interval -> "В наблюдении был перерыв. Учтены только подтверждённые замеры."
        BoostMark.OVERLOAD in interval -> "Из-за нагрузки учтены не все соединения."
        counts.evaluated == 0L -> "Счётчик работал. Подходящих соединений не зафиксировано."
        else -> null
    }
}

@Composable
internal fun BoostTrafficKey(
    folder: String,
    network: BoostNetwork?,
    multipleNetworks: Boolean,
    history: BoostHistory,
    now: Long,
    open: (BoostRange) -> Unit,
) {
    val range = remember(history, folder, network?.id, now) { history.initialRange(folder, network?.id, now) }
    val plot = remember(history, folder, network?.id, range, now) {
        BoostTimeline.build(history.periods, folder, network?.id, range, now, history.minutes)
    }
    val source = network?.label ?: "Все сети".takeIf { multipleNetworks }
    val notice = Modifier.semantics {
        if (plot.marks.incomplete()) stateDescription = "Есть пробелы в наблюдении"
    }
    InstrumentAuxKey({ open(range) }, Modifier.fillMaxWidth().testTag("boost-traffic").then(notice)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = LocalDensity.current.fontScale
            if (maxWidth >= 82.dp + 192.dp * scale) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    TrafficCaption(plot, range, source, Modifier.weight(1f))
                    Canvas(Modifier.width(72.dp).height(36.dp)) { drawVolumes(plot) }
                }
            } else {
                Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
                    TrafficCaption(plot, range, source, Modifier.fillMaxWidth())
                    Canvas(Modifier.fillMaxWidth().height(25.dp)) { drawVolumes(plot) }
                }
            }
        }
    }
}

@Composable
private fun TrafficCaption(timeline: BoostTimeline, range: BoostRange, source: String?, modifier: Modifier) {
    val total = timeline.total
    val caption = when {
        timeline.marks.isEmpty() -> "Нет данных в этой сети"
        total.evaluated > 0L -> "${total.replied} из ${total.evaluated} с ответом"
        timeline.observedMinutes > 0 -> "Учтено 0 соединений"
        else -> "Нет полных замеров"
    }
    val label = when (range) {
        BoostRange.DAY -> "24 ч"
        BoostRange.HOUR -> "1 ч"
        BoostRange.QUARTER -> "15 мин"
    }
    Column(modifier) {
        Text("Динамика соединений", style = MaterialTheme.typography.labelLarge)
        if (source != null) Text(source, color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
        Text(
            "$label · $caption",
            color = if (total.unanswered > 0) LightGuide.warning else LightGuide.ink,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag("boost_last_period"),
        )
    }
}

@Composable
internal fun BoostTrafficDialog(
    folder: String,
    labels: BoostExitLabels,
    history: BoostHistory,
    now: Long,
    networks: List<BoostNetwork>,
    initialRange: BoostRange,
    initialNetwork: BoostNetwork? = null,
    onBack: () -> Unit,
) {
    var range by remember(folder) { mutableStateOf(initialRange) }
    var chosenNetwork by remember(folder) { mutableStateOf(initialNetwork) }
    var chooseNetwork by remember(folder) { mutableStateOf(false) }
    val liveNetwork = networks.firstOrNull { it.id == chosenNetwork?.id } ?: chosenNetwork
    var frozen by remember(folder, range, liveNetwork?.id) { mutableStateOf<ChartReading?>(null) }
    val snapshot = frozen
    var inMinutes by remember(snapshot) { mutableStateOf(false) }
    val list = rememberLazyListState()
    if (snapshot != null && inMinutes) {
        BoostMinuteReport(snapshot) { inMinutes = false }
        return
    }
    val network = snapshot?.network ?: liveNetwork
    val titles = snapshot?.labels ?: labels
    if (chooseNetwork) {
        ChoiceSheet(
            "Исходная сеть", listOf("" to "Все сети") + networks.map { it.id to it.label },
            { chooseNetwork = false }, chosen = network?.id.orEmpty()
        ) { key ->
            chosenNetwork = networks.firstOrNull { it.id == key }
            chooseNetwork = false
        }
        return
    }
    val chart = snapshot?.chart ?: remember(history, folder, network?.id, range, now) {
        BoostTrafficChart(history, folder, network?.id, range, now)
    }
    val at = chart.at
    val timeline = chart.timeline
    val source = snapshot?.source ?: network?.label ?: networks.singleOrNull()?.label ?: "Все сети"
    val selected = snapshot?.index
    val capturedAt = remember { SimpleDateFormat("dd.MM HH:mm:ss", Locale.ROOT) }
    val format = remember(range) { SimpleDateFormat(if (range == BoostRange.DAY) "dd.MM HH:mm" else "HH:mm", Locale.ROOT) }
    fun label(time: Long): String = format.format(Date(time))
    val interval = selected?.let { index ->
        val start = label(chart.startOf(index))
        val end = label(chart.endOf(index))
        if (start == end) start else "$start – $end"
    }
    val total = selected?.let(timeline.bars::get) ?: timeline.total
    val details = selected?.let(timeline.exitsByBar::get) ?: timeline.totals
    val note = timeline.noteFor(selected)
    InstrumentDialog(onDismissRequest = onBack, title = { Text("Соединения Boost") }, text = {
        DialogList(Modifier.fillMaxWidth().testTag("boost_volume_list"), list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                InstrumentTabs(BoostRange.entries, range, {
                    when (it) {
                        BoostRange.QUARTER -> "15 мин"
                        BoostRange.HOUR -> "1 час"
                        BoostRange.DAY -> "24 часа"
                    }
                }, { range = it })
            }
            if (networks.size > 1 || network != null) {
                item {
                    LightGuideKey(
                        network?.label ?: "Все сети",
                        { chooseNetwork = true },
                        Modifier.fillMaxWidth().testTag("boost-volume-network")
                    )
                }
            }
            item {
                InstrumentPlate(Modifier.fillMaxWidth(), fasteners = true) {
                    Text(
                        interval ?: source,
                        style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("boost-volume-interval")
                    )
                    Text(
                        "С ответом · ${total.replied}", color = LightGuide.accent,
                        style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("boost-volume-replied")
                    )
                    Text(
                        "Без ответа · ${total.unanswered}", color = if (total.unanswered > 0) LightGuide.warning else LightGuide.muted,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (timeline.marks.isEmpty()) {
                        Text(
                            if (network != null && networks.none { it.id == network.id }) {
                                "За сутки в этой сети нет наблюдений. Можно выбрать другую сеть."
                            } else {
                                "В этом интервале нет наблюдений."
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        // A local function reference can compare equal after the live window advances.
                        // Capture this reading so a second inspection starts from the new window.
                        VolumeBars(timeline, selected, interval) { index ->
                            frozen = ChartReading(chart, index, titles, network, source)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label(timeline.startMs), style = MaterialTheme.typography.labelSmall)
                            Text(label(at), style = MaterialTheme.typography.labelSmall)
                        }
                        timeline.minuteLabel(selected)?.let { measured ->
                            Text(
                                measured,
                                style = MaterialTheme.typography.bodySmall,
                                color = LightGuide.muted,
                                modifier = Modifier.testTag("boost-volume-minutes"),
                            )
                        }
                        if (note != null) {
                            val incomplete = (selected?.let(timeline.coverage::get) ?: timeline.marks).incomplete()
                            Text(
                                note, style = MaterialTheme.typography.bodySmall,
                                color = if (incomplete) LightGuide.warning else LightGuide.muted,
                                modifier = Modifier.testTag("boost-volume-note")
                            )
                        }
                        if (selected != null) {
                            Text(
                                "Снимок на " + capturedAt.format(Date(at)),
                                color = LightGuide.muted,
                                style = MaterialTheme.typography.bodySmall
                            )
                            val keys = buildList {
                                if (timeline.stepMs > BoostTrafficHistory.PERIOD_MS && timeline.coverage[selected].isNotEmpty()) {
                                    add(InstrumentAction("По минутам", { inMinutes = true }, tag = "boost_minute_open"))
                                }
                                add(InstrumentAction("Весь период", { frozen = null }, tag = "boost_volume_live"))
                            }
                            InstrumentActions(keys)
                        } else {
                            Text(
                                "Выберите столбец, чтобы увидеть данные за этот интервал.",
                                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                            )
                        }
                    }
                }
            }
            items(
                details.entries.sortedByDescending { it.value.evaluated },
                key = { "profile-${titles.position(it.key)}" },
            ) { (exit, count) ->
                Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                    Text(titles.title(exit), style = MaterialTheme.typography.titleSmall)
                    Text(
                        "С ответом · ${count.replied}   Без ответа · ${count.unanswered}",
                        style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                    )
                }
            }
            item {
                if (titles.hasRevisions) {
                    Text(
                        "Версии одной кассеты показаны отдельно.",
                        style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                    )
                }
                Text(
                    "Метка внизу — есть данные, двойная — были пропуски. " +
                        "В памяти до суток, без адресов и доменов. Проверки HTTPS считаются отдельно.",
                    style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                )
            }
        }
    }, confirmButton = { LightGuideKey("Назад", onBack, Modifier.fillMaxWidth().testTag("boost_volume_back")) })
}

@Composable
private fun VolumeBars(timeline: BoostTimeline, selected: Int?, interval: String?, select: (Int) -> Unit) {
    val bars = timeline.bars
    val position = selected ?: bars.lastIndex
    val value = if (selected == null) timeline.total else bars[selected]
    val state = listOfNotNull(
        interval ?: "Весь период",
        "С ответом ${value.replied}, без ответа ${value.unanswered}",
        timeline.minuteLabel(selected),
        timeline.noteFor(selected),
    ).joinToString(". ")
    val input = Modifier.fillMaxWidth().height(80.dp).seekChart(
        bars.size, position, bars.lastIndex,
        ChartReadout("boost-volume-bars", "Соединения по времени", state),
        change = select,
    )
    Canvas(input) { drawVolumes(timeline, selected) }
}

private fun DrawScope.drawVolumes(timeline: BoostTimeline, selected: Int? = null) {
    val bars = timeline.bars
    val peak = bars.maxOf { it.evaluated }.coerceAtLeast(1L)
    drawRect(LightGuide.well)
    val pitch = size.width / bars.size
    val width = pitch * .68f
    val floor = size.height - 9.dp.toPx()
    val scale = (floor - 4.dp.toPx()) / peak
    bars.forEachIndexed { i, counts ->
        val x = pitch * i + (pitch - width) / 2f
        if (selected == i) drawRect(LightGuide.paper.copy(alpha = .30f), Offset(i * pitch, 0f), Size(pitch, size.height))
        val marks = timeline.coverage[i]
        if (marks.isNotEmpty()) {
            val partial = marks.incomplete()
            val stripe = Size(width, 1.5.dp.toPx())
            drawRect(if (partial) LightGuide.warning else LightGuide.muted, Offset(x, floor + 3.dp.toPx()), stripe)
            if (partial) drawRect(LightGuide.warning, Offset(x, floor + 6.dp.toPx()), stripe)
        }
        val answered = if (counts.replied == 0L) 0f else (scale * counts.replied).coerceAtLeast(1f)
        val missed = if (counts.unanswered == 0L) 0f else (scale * counts.unanswered).coerceAtLeast(1f)
        if (answered > 0) drawRect(LightGuide.accent, Offset(x, floor - answered), Size(width, answered))
        if (missed > 0) drawRect(LightGuide.warning, Offset(x, floor - answered - missed), Size(width, missed))
    }
}
