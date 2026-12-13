package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.SessionTrail.Point
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.VpnTone
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

private fun Point.timeLabel() = SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date(timeMs))

private fun VpnStatus.historyInk() = when (tone) {
    VpnTone.GOOD -> receivingInk
    VpnTone.BAD -> LightGuide.problem
    VpnTone.WARNING -> LightGuide.warning
    VpnTone.PROGRESS -> Color(0xffa4d5ef)
    VpnTone.OFF -> LightGuide.muted
}

private fun Point.description() = when (status) {
    VpnStatus.WAITING_NETWORK -> "Устройство потеряло сеть. LerNET ждёт её возвращения. Конфиг по этому признаку не отбраковывается."
    VpnStatus.ONLINE -> if (changedExit) "Подтверждён ответ через другой выход."
        else "Получен ответ через туннель. Нулевая скорость может означать, что приложения ничего не передавали."
    VpnStatus.CHECKING -> "Ядро запущено. Дожидаемся ответа через выбранный выход."
    VpnStatus.RETRYING -> "Первая проверка осталась без ответа. Пока рано делать вывод о причине."
    VpnStatus.NO_REPLY -> "Ответ через туннель не подтверждён. Проверьте доступность исходной сети и других выходов."
    VpnStatus.ALL_SILENT, VpnStatus.NO_CONFIG -> "Рабочий выход пока не найден. В отчёте на пульте видны проверенные конфиги."
    VpnStatus.JAMMED -> "Соединение сохранено. По одной задержке нельзя определить, где возникла проблема."
    VpnStatus.RECONNECTING -> "Подключение восстанавливается. У старого и нового запуска разные счётчики."
    VpnStatus.OFF -> "Сеанс завершён. Можно вернуться к предыдущему событию."
    VpnStatus.STARTING -> "Запускается ядро. Измерений ещё нет."
    VpnStatus.STOPPING -> "Завершается работа ядра."
    VpnStatus.STOP_FAILED -> "Остановка не подтверждена. Проверьте состояние на пульте."
    VpnStatus.FAILED -> "Запуск завершился ошибкой. Подробности есть в техническом журнале."
}

@Composable
fun SessionHistoryDialog(trail: SessionTrail, exitName: (String) -> String?, openJournal: (() -> Unit)?, close: () -> Unit) {
    var frozen by remember(trail) { mutableStateOf(trail.snapshot()) }
    var minutes by remember { mutableIntStateOf(30) }
    val slice = remember(frozen, minutes) {
        val first = (frozen.lastOrNull()?.timeMs ?: 0L) - minutes * 60_000L
        frozen.dropWhile { it.timeMs < first }
    }
    var index by remember(slice) { mutableIntStateOf(slice.lastIndex) }
    var confirming by remember { mutableStateOf(false) }
    if (confirming) {
        InstrumentDialog({ confirming = false }, title = { Text("Очистить историю связи?") },
            text = { Text("Исчезнут точки графика и события на нём. Журнал запросов сохранится.") },
            dismissButton = { InstrumentAuxKey({ confirming = false }, Modifier.testTag("session_clear_cancel")) { Text("Отмена") } },
            confirmButton = { InstrumentCommand({ trail.clear(); close() }, Modifier.testTag("session_clear_yes")) { Text("Очистить") } })
        return
    }
    val selected = slice.getOrNull(index)
    val events = remember(slice) { slice.indices.filter { slice[it].changedState || slice[it].changedExit } }
    val earlier = events.lastOrNull { it < index }
    val later = events.firstOrNull { it > index }
    InstrumentDialog(close, title = { Text("История связи") }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            if (selected == null) {
                Text("Пока нет измерений. Они появятся при подключении.")
            } else {
                InstrumentTabs(listOf(1, 5, 30), minutes, { it.toString() + " мин" }, { minutes = it })
                Column(Modifier.fillMaxWidth().phosphorDisplay().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        InstrumentLamp(selected.status.historyInk())
                        Text(selected.status.text, Modifier.weight(1f).testTag("session_status"),
                            color = selected.status.historyInk(), style = MaterialTheme.typography.titleSmall)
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
                    InstrumentAuxKey({ earlier?.let { index = it } }, Modifier.weight(1f).testTag("session_previous"),
                        enabled = earlier != null) { Text("‹ Событие") }
                    InstrumentAuxKey({ later?.let { index = it } }, Modifier.weight(1f).testTag("session_next"),
                        enabled = later != null) { Text("Событие ›") }
                }
                selected.exitId?.let { id ->
                    val end = frozen.size - slice.size + index
                    val previous = if (selected.changedExit) frozen.subList(0, end).asReversed().asSequence()
                        .takeWhile { it.status != VpnStatus.OFF }
                        .firstOrNull { it.status == VpnStatus.ONLINE && it.exitId != null }?.exitId?.let(exitName) else null
                    val title = if (selected.changedExit) "Смена выхода · " + (previous?.let { it + " → " } ?: "")
                        else "Выход · "
                    Text(title + (exitName(id) ?: "Нет в библиотеке"),
                        Modifier.testTag("session_exit"), fontWeight = FontWeight.SemiBold)
                }
                Text(selected.description(), style = MaterialTheme.typography.bodyMedium)
                if (selected.status !in listOf(VpnStatus.OFF, VpnStatus.ONLINE)) {
                    val moment = frozen.size - slice.size + index
                    val duration = remember(frozen, moment) {
                        val begin = (moment downTo 0).firstOrNull { frozen[it].changedState }
                        val end = (moment + 1..frozen.lastIndex).firstOrNull { frozen[it].changedState }
                        if (begin == null || end == null) null else (frozen[end].timeMs - frozen[begin].timeMs) / 1000
                    }
                    if (duration != null && duration > 0) Text("Состояние длилось · " +
                        (if (duration < 60) "" else (duration / 60).toString() + " мин ") + (duration % 60) + " с",
                        Modifier.testTag("session_duration"), style = MaterialTheme.typography.labelLarge)
                }
                val outages = remember(slice) { slice.count { it.changedState && it.status == VpnStatus.WAITING_NETWORK } }
                val switches = remember(slice) { slice.count { it.changedExit } }
                Text("Потери сети · " + outages + "     Смены выхода · " + switches, color = LightGuide.phosphor,
                    style = MaterialTheme.typography.labelLarge)
                PrintedDivider()
                Text("Проведите по графику, чтобы выбрать момент. Высота полос показывает скорость по счётчикам ядра в логарифмическом масштабе. Прочерк означает, что измерения нет.",
                    style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                Text("Снимок на " + frozen.last().timeLabel() + ". В памяти хранится до 30 минут и до 1 800 точек. Адреса сайтов в график не попадают.",
                    style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                if (openJournal != null) InstrumentJackRow("Журнал запросов", "Посмотреть отдельные соединения", "",
                    { close(); openJournal() }, Modifier.testTag("session_journal"))
                InstrumentAuxKey({ confirming = true }, Modifier.fillMaxWidth().testTag("session_clear")) { Text("Очистить историю связи") }
            }
        }
    }, confirmButton = { InstrumentCommand(close, Modifier.testTag("session_close")) { Text("Закрыть") } },
        dismissButton = { InstrumentAuxKey({ frozen = trail.snapshot(); index = slice.lastIndex },
            Modifier.testTag("session_refresh")) { Text("Обновить") } })
}

@Composable
private fun HistoryChart(points: List<Point>, index: Int, select: (Int) -> Unit) {
    val first = points.first().timeMs
    val span = (points.last().timeMs - first).coerceAtLeast(1L)
    val peak = remember(points) { ln(1.0 + points.maxOf { maxOf(it.upBps ?: 0L, it.downBps ?: 0L) }.coerceAtLeast(1L)) }
    val limit = points.lastIndex
    val onSeek by rememberUpdatedState(select)
    val input = Modifier.testTag("session_chart").semantics {
        contentDescription = "Выбор момента сеанса"
        stateDescription = points[index].timeLabel() + " " + points[index].status.text
        progressBarRangeInfo = ProgressBarRangeInfo(index.toFloat(), 0f..limit.toFloat(), (limit - 1).coerceAtLeast(0))
        if (limit > 0) setProgress { onSeek(it.roundToInt().coerceIn(0, limit)); true }
    }.onKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
        val next = when (event.key) {
            Key.DirectionLeft -> index - 1
            Key.DirectionRight -> index + 1
            Key.MoveHome -> 0
            Key.MoveEnd -> limit
            else -> return@onKeyEvent false
        }
        onSeek(next.coerceIn(0, limit))
        true
    }.focusable().pointerInput(points) {
        awaitEachGesture {
            val down = awaitFirstDown()
            var moving = false
            while (true) {
                val event = awaitPointerEvent()
                val contact = event.changes.singleOrNull { it.id == down.id } ?: break
                if (contact.isConsumed || event.changes.size != 1) break
                val delta = contact.position - down.position
                if (!moving && delta.getDistance() > viewConfiguration.touchSlop) {
                    if (abs(delta.y) >= abs(delta.x)) break
                    moving = true
                }
                if (moving || !contact.pressed) {
                    val time = first + (span * (contact.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)).toLong()
                    // A long gap carries the last known state until the next event actually occurs.
                    val at = points.binarySearchBy(time) { it.timeMs }
                    onSeek(if (at >= 0) at else (-at - 2).coerceIn(0, limit))
                    contact.consume()
                }
                if (!contact.pressed) break
            }
        }
    }
    Canvas(input.fillMaxWidth().height(104.dp)) {
        val px = 1.dp.toPx()
        val w = size.width
        val h = size.height
        val mid = h * .48f
        val tail = h - 6 * px
        val width = (w / points.size * .72f).coerceIn(1f, 4f * px)
        fun x(point: Point) = if (limit == 0) center.x else 2f * px + (point.timeMs - first).toFloat() / span * (w - 4f * px)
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
            if (point.changedExit) drawCircle(Color.White, 2.8f * px, Offset(at, mid))
        }
        val head = x(points[index])
        drawLine(Color(0x40ffe6a8), Offset(head, 0f), Offset(head, h), 9 * px)
        drawLine(Color(0xffffe6a8), Offset(head, 0f), Offset(head, h), 1.5f * px)
    }
}
