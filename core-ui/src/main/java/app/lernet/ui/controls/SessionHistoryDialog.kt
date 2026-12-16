package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.SessionTrail.Point
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.VpnTone
import app.lernet.engine.text.TrafficUnits
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ln

private const val HISTORY_CHART_GUIDE =
    "Проведите по графику, чтобы выбрать момент. " +
        "Высота полос показывает скорость по счётчикам ядра в логарифмическом масштабе. Прочерк означает, что измерения нет."

private fun Point.timeLabel() = SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date(timeMs))

private fun durationLabel(ms: Long): String {
    val seconds = ms / 1_000
    val tenths = ms / 100 % 10
    val minutes = seconds / 60
    return (if (minutes > 0) "$minutes мин " else "") + seconds % 60 +
        (if (tenths > 0) ",$tenths" else "") + " с"
}

private fun VpnStatus.historyInk() = when (tone) {
    VpnTone.GOOD -> receivingInk
    VpnTone.BAD -> LightGuide.problem
    VpnTone.WARNING -> LightGuide.warning
    VpnTone.PROGRESS -> Color(0xffa4d5ef)
    VpnTone.OFF -> LightGuide.muted
}

private fun Point.description() = when (status) {
    VpnStatus.WAITING_NETWORK -> "Устройство потеряло сеть. LerNET ждёт её возвращения. Конфиг по этому признаку не отбраковывается."
    VpnStatus.ONLINE -> if (changedExit) {
        "Подтверждён ответ через другой выход."
    } else {
        "Получен ответ через туннель. Нулевая скорость может означать, что приложения ничего не передавали."
    }
    VpnStatus.CHECKING -> "Ядро запущено. Дожидаемся ответа через выбранный выход."
    VpnStatus.RETRYING -> "Первая проверка осталась без ответа. Пока рано делать вывод о причине."
    VpnStatus.NO_REPLY -> "Ответ через туннель не подтверждён. Проверьте доступность исходной сети и других выходов."
    VpnStatus.ALL_SILENT, VpnStatus.NO_CONFIG -> "Рабочий выход пока не найден. В отчёте на пульте видны проверенные конфиги."
    VpnStatus.JAMMED -> "Соединение сохранено. По одной задержке нельзя определить, где возникла проблема."
    VpnStatus.RESERVE_WAIT ->
        "Запасной выход ответил. Чтобы не превысить лимит подключений к нему, LerNET ждёт перед запуском. " +
            "Если основной выход ответит, кассета останется на месте."
    VpnStatus.RECONNECTING -> "Подключение восстанавливается. У старого и нового запуска разные счётчики."
    VpnStatus.OFF -> "Сеанс завершён. Можно вернуться к предыдущему событию."
    VpnStatus.STARTING -> "Запускается ядро. Измерений ещё нет."
    VpnStatus.STOPPING -> "Завершается работа ядра."
    VpnStatus.STOP_FAILED -> "Остановка не подтверждена. Проверьте состояние на пульте."
    VpnStatus.FAILED -> "Запуск завершился ошибкой. Подробности есть в техническом журнале."
}

@Composable
fun SessionHistoryDialog(
    trail: SessionTrail,
    openJournal: (() -> Unit)?,
    openNear: ((Long) -> Unit)? = null,
    close: () -> Unit
) {
    var frozen by remember(trail) { mutableStateOf(trail.snapshot()) }
    var minutes by remember { mutableIntStateOf(30) }
    val slice = remember(frozen, minutes) {
        val first = (frozen.lastOrNull()?.timeMs ?: 0L) - minutes * 60_000L
        frozen.dropWhile { it.timeMs < first }
    }
    var index by remember(slice) { mutableIntStateOf(slice.lastIndex) }
    var confirming by remember { mutableStateOf(false) }
    if (confirming) {
        val decision = rememberDialogDecision(trail)
        val cancel = decision.once { confirming = false }
        key(decision) {
            InstrumentDialog(
                cancel, title = { Text("Очистить историю связи?") },
                scroll = rememberScrollState(), text = { Text("Исчезнут точки графика и события на нём. Журнал запросов сохранится.") },
                dismissButton = { InstrumentAuxKey(cancel, Modifier.testTag("session_clear_cancel")) { Text("Отмена") } },
                confirmButton = {
                    InstrumentCommand(
                        decision.once {
                            trail.clear()
                            close()
                        },
                        Modifier.testTag("session_clear_yes")
                    ) { Text("Очистить") }
                }
            )
        }
        return
    }
    val selected = slice.getOrNull(index)
    val events = remember(slice) {
        slice.indices.filter { slice[it].changedState || slice[it].changedExit || slice[it].interruption != null }
    }
    val measured = remember(slice) { SessionTrail.measured(slice) }
    val earlier = events.lastOrNull { it < index }
    val later = events.firstOrNull { it > index }
    InstrumentDialog(
        close, title = { Text("История связи") }, scroll = rememberScrollState(), text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                if (selected == null) {
                    Text("Пока нет измерений. Они появятся при подключении.")
                } else {
                    InstrumentTabs(listOf(1, 5, 30), minutes, { it.toString() + " мин" }, { minutes = it })
                    Column(Modifier.fillMaxWidth().phosphorDisplay().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            InstrumentLamp(selected.status.historyInk())
                            Text(
                                selected.status.text, Modifier.weight(1f).testTag("session_status"),
                                color = selected.status.historyInk(), style = MaterialTheme.typography.titleSmall
                            )
                            Text(selected.timeLabel(), color = LightGuide.phosphor, style = MaterialTheme.typography.labelLarge)
                        }
                        HistoryChart(slice, index) { index = it }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(slice.first().timeLabel(), style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
                            Text(slice.last().timeLabel(), style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("↑ " + speed(selected.upBps), Modifier.weight(1f), color = sendingInk)
                            Text("↓ " + speed(selected.downBps), Modifier.weight(1f), color = receivingInk)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        InstrumentAuxKey(
                            { earlier?.let { index = it } }, Modifier.weight(1f).testTag("session_previous"),
                            enabled = earlier != null
                        ) { Text("‹ Событие") }
                        InstrumentAuxKey(
                            { later?.let { index = it } }, Modifier.weight(1f).testTag("session_next"),
                            enabled = later != null
                        ) { Text("Событие ›") }
                    }
                    if (selected.exitId != null) {
                        val end = frozen.size - slice.size + index
                        val previous = if (selected.changedExit) {
                            frozen.subList(0, end).asReversed().asSequence()
                                .takeWhile { it.status != VpnStatus.OFF }
                                .firstOrNull { it.status == VpnStatus.ONLINE && it.exitId != null }?.exitName?.text
                        } else {
                            null
                        }
                        val title = if (selected.changedExit) {
                            "Смена выхода · " + (previous?.let { it + " → " } ?: "")
                        } else {
                            "Выход · "
                        }
                        Text(
                            title + (selected.exitName?.text ?: "Название не записано"),
                            Modifier.testTag("session_exit"), fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        when (selected.interruption) {
                            SessionTrail.Break.NEW_COUNTERS -> "Ядро запустилось заново. Для скорости нужны два показания нового запуска."
                            SessionTrail.Break.RESET -> "Счётчик уменьшился. Скорость появится со следующей парой измерений."
                            SessionTrail.Break.PAUSE ->
                                "Между показаниями прошло больше шести секунд. Скорость в этом промежутке неизвестна."
                            SessionTrail.Break.UNAVAILABLE -> "Нет показаний ядра. Следующий замер начнётся с новой пары счётчиков."
                            SessionTrail.Break.NETWORK -> "Исходная сеть изменилась. Показания разных сетей считаются отдельно."
                            null -> selected.description()
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (selected.status !in listOf(VpnStatus.OFF, VpnStatus.ONLINE)) {
                        val moment = frozen.size - slice.size + index
                        val duration = remember(frozen, moment) {
                            val begin = (moment downTo 0).firstOrNull { frozen[it].changedState }
                            val end = (moment + 1..frozen.lastIndex).firstOrNull { frozen[it].changedState }
                            if (begin == null || end == null) null else (frozen[end].timeMs - frozen[begin].timeMs) / 1000
                        }
                        if (duration != null && duration > 0) {
                            Text(
                                "Состояние длилось · " +
                                    (if (duration < 60) "" else (duration / 60).toString() + " мин ") + (duration % 60) + " с",
                                Modifier.testTag("session_duration"), style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                    val outages = remember(slice) { slice.count { it.changedState && it.status == VpnStatus.WAITING_NETWORK } }
                    val switches = remember(slice) { slice.count { it.changedExit } }
                    Text(
                        "Потери сети · " + outages + "     Смены выхода · " + switches, color = LightGuide.phosphor,
                        style = MaterialTheme.typography.labelLarge
                    )
                    if (measured != null) {
                        val span = slice.last().timeMs - slice.first().timeMs
                        Text(
                            "По счётчикам за " + durationLabel(measured.durationMs) +
                                (if (span > measured.durationMs) " из " + durationLabel(span) else "") +
                                "\n↑ " + TrafficUnits.bytes(measured.uploaded) + "   ↓ " + TrafficUnits.bytes(measured.downloaded),
                            Modifier.testTag("session_totals"), style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    PrintedDivider()
                    Text(
                        HISTORY_CHART_GUIDE,
                        style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                    )
                    Text(
                        "Снимок на " + frozen.last().timeLabel() +
                            ". В памяти хранится до 30 минут и до 1 800 точек. Адреса сайтов в график не попадают.",
                        style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                    )
                    if (openNear != null) {
                        InstrumentJackRow(
                            "Журнал запросов", "Начало в пределах 30 с от " + selected.timeLabel(), "",
                            {
                                close()
                                openNear(selected.timeMs)
                            }, Modifier.testTag("session_journal")
                        )
                    } else if (openJournal != null) {
                        InstrumentJackRow(
                            "Журнал запросов", "Посмотреть отдельные соединения", "",
                            {
                                close()
                                openJournal()
                            }, Modifier.testTag("session_journal")
                        )
                    }
                    InstrumentAuxKey({
                        confirming = true
                    }, Modifier.fillMaxWidth().testTag("session_clear")) { Text("Очистить историю связи") }
                }
            }
        }, confirmButton = { InstrumentCommand(close, Modifier.testTag("session_close")) { Text("Закрыть") } },
        dismissButton = {
            InstrumentAuxKey(
                {
                    frozen = trail.snapshot()
                    index = slice.lastIndex
                },
                Modifier.testTag("session_refresh")
            ) { Text("Обновить") }
        }
    )
}

/** The same projection draws the marker and resolves the pointer. No interpolation across an outage. */
private class HistoryAxis(private val points: List<Point>, private val edge: Float) {
    private val first = points.first().timeMs
    private val span = points.last().timeMs - first

    fun x(point: Point, width: Float): Float {
        if (span == 0L || width <= 2 * edge) return width / 2
        return edge + (point.timeMs - first).toFloat() / span * (width - 2 * edge)
    }

    /** At coincident events choose the last one drawn. Arrow keys still visit every event in order. */
    fun item(at: Float, width: Float): Int {
        var low = 0
        var high = points.size
        while (low < high) {
            val mid = (low + high) / 2
            if (x(points[mid], width) <= at + .5f) low = mid + 1 else high = mid
        }
        return (low - 1).coerceAtLeast(0)
    }
}

@Composable
private fun HistoryChart(points: List<Point>, index: Int, select: (Int) -> Unit) {
    val inset = with(LocalDensity.current) { 2.dp.toPx() }
    val axis = remember(points, inset) { HistoryAxis(points, inset) }
    val peak = remember(points) { ln(1.0 + points.maxOf { maxOf(it.upBps ?: 0L, it.downBps ?: 0L) }.coerceAtLeast(1L)) }
    val readout = ChartReadout(
        "session_chart", "Выбор момента сеанса", points[index].timeLabel() + " " + points[index].status.text,
    )
    val input = Modifier.seekChart(axis, index, points.lastIndex, readout, axis::item, select)
    Canvas(input.fillMaxWidth().height(104.dp)) {
        val px = 1.dp.toPx()
        val w = size.width
        val h = size.height
        val mid = h * .48f
        val tail = h - 6 * px
        val width = (w / points.size * .72f).coerceIn(1f, 4f * px)
        fun x(point: Point) = axis.x(point, w)
        for (i in 0..10) drawLine(Color(0x39468074), Offset(w * i / 10f, 0f), Offset(w * i / 10f, tail))
        for (i in 0..4) drawLine(Color(0x39468074), Offset(0f, tail * i / 4f), Offset(w, tail * i / 4f))
        drawLine(Color(0xff6a9084), Offset(0f, mid), Offset(w, mid), px)
        points.forEachIndexed { i, point ->
            val at = x(point)
            fun plot(bps: Long?, direction: Int, ink: Color) {
                if (bps == null) return
                val height = if (bps == 0L) px else (ln(1.0 + bps) / peak).toFloat() * (mid - 4 * px)
                drawLine(ink, Offset(at, mid), Offset(at, mid + direction * height), width)
            }
            plot(point.upBps, -1, sendingInk)
            plot(point.downBps, 1, receivingInk)
            val until = points.getOrNull(i + 1)?.let { x(it) } ?: w
            drawLine(point.status.historyInk(), Offset(at, h - 2 * px), Offset(until, h - 2 * px), 3 * px)
            if (point.interruption != null) {
                drawLine(LightGuide.warning, Offset(at, tail - 6 * px), Offset(at, tail), 2 * px)
            }
            if (point.changedExit) drawCircle(Color.White, 2.8f * px, Offset(at, mid))
        }
        val head = x(points[index])
        drawLine(Color(0x40ffe6a8), Offset(head, 0f), Offset(head, h), 9 * px)
        drawLine(Color(0xffffe6a8), Offset(head, 0f), Offset(head, h), 1.5f * px)
    }
}
