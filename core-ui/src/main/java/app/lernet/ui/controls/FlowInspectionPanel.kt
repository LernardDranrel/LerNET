package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.FlowInspection
import app.lernet.engine.text.TrafficUnits
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun RecordedRouteNote(revision: Long, historical: Boolean, modified: Boolean) {
    Column(
        Modifier.fillMaxWidth().phosphorDisplay().padding(11.dp).testTag("recorded_route_proof"),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            "Схема соединения · версия $revision", color = LightGuide.phosphor,
            style = MaterialTheme.typography.titleSmall
        )
        if (historical) {
            Text(
                "Здесь правила на момент подключения. Названия конфигов взяты из текущей библиотеки.",
                color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
            )
        }
        if (modified) {
            Text(
                "На схеме показан исходный путь. Изменённые параметры используются только в расчёте.",
                color = LightGuide.warning, style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
fun FlowDetailTabs(content: Boolean, select: (Boolean) -> Unit) {
    InstrumentTabs(
        listOf(false, true),
        content,
        { if (it) "Данные и передачи" else "Сведения" },
        select,
        options = TabOptions(tag = { if (it) "flow_data" else "flow_facts" }),
        layout = TabLayout(overflow = TabOverflow.FIT),
    )
}

@Composable
fun FlowDetailsLimit() {
    Text(
        "У этой записи сокращены подробности. Ядро сохранило счётчики и время, чтобы передать большой журнал.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary
    )
}

/** Sample the clock on a new report too, so a report newer than the last UI tick is never stale for a frame. */
@Composable
fun rememberFlowClock(active: Boolean, sample: Any?): Long {
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(active) {
        while (active) {
            delay(1_000L)
            tick++
        }
    }
    return remember(sample, tick) { System.currentTimeMillis() }
}

/** Live by default. Freeze only the open inspection, never the connection or the engine poll. */
@Composable
fun FlowInspectionPanel(
    inspection: FlowInspection?,
    network: String?,
    protocol: String?,
    active: Boolean?,
    fresh: Boolean,
    limited: Boolean = false
) {
    var frozen by remember { mutableStateOf<FlowInspection?>(null) }
    var selected by remember { mutableStateOf<Long?>(null) }
    val slice = frozen ?: inspection
    if (slice == null) {
        NoTransfers(limited, active)
        return
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        val transfers = slice.transfers
        if (active == true || frozen != null) {
            SampleHeader(inspection, slice, frozen != null, active, fresh) {
                frozen = if (frozen == null) slice else null
                selected = null
            }
        }
        Text(
            "Последние передачи · ${transfers.size} из ${slice.transferCount}",
            style = MaterialTheme.typography.titleSmall
        )
        if (transfers.isNotEmpty()) {
            TransferTimeline(slice, selected) { sequence ->
                if (sequence != null && active == true && frozen == null) frozen = slice
                selected = sequence
            }
            TransferScope(slice, network)
        } else if (!slice.payloadAvailable) {
            Text("Ядро передало только счётчики. Содержимое этого потока недоступно.")
        }
        if (slice.payloadAvailable) PrefixPanel(slice, protocol)
    }
}

@Composable
private fun PrefixPanel(view: FlowInspection, protocol: String?) {
    var revealed by remember { mutableStateOf(false) }
    var send by remember { mutableStateOf(view.uploadPrefix.isNotEmpty() || view.downloadPrefix.isEmpty()) }
    var hex by remember { mutableStateOf(false) }
    val encoded = if (send) view.uploadPrefix else view.downloadPrefix
    val encrypted = remember(protocol, view.uploadPrefix, view.downloadPrefix) { view.encrypted(protocol) }
    val length = remember(encoded) { view.bytes(send).size }
    Text("Начало потока", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    Text(
        "Можно увидеть до ${FlowInspection.PREFIX_LIMIT} байт в каждую сторону. В них могут быть личные данные. " +
            "Фрагменты остаются в памяти и не попадают в обычный журнал.",
        color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
    )
    InstrumentAuxKey({ revealed = !revealed }, Modifier.fillMaxWidth().testTag("flow_prefix_toggle")) {
        Text(if (revealed) "Скрыть фрагмент" else "Показать фрагмент")
    }
    if (!revealed) return
    InstrumentTabs(
        listOf(true, false),
        send,
        { if (it) "↑ От программы" else "↓ К программе" },
        { send = it },
        options = TabOptions(tag = { if (it) "flow_prefix_up" else "flow_prefix_down" }),
        layout = TabLayout(overflow = TabOverflow.FIT),
    )
    if (encrypted) {
        Text(
            "Есть признаки TLS или QUIC. Показаны исходные байты в HEX без расшифровки.",
            style = MaterialTheme.typography.bodySmall, color = LightGuide.warning
        )
    } else if (length > 0) {
        InstrumentTabs(
            listOf(false, true),
            hex,
            { if (it) "HEX" else "Текст" },
            { hex = it },
            options = TabOptions(tag = { if (it) "flow_prefix_hex" else "flow_prefix_text" }),
        )
    }
    Text(
        if (length == 0) "Нет фрагмента в этом направлении" else "Показано $length Б",
        style = MaterialTheme.typography.labelLarge
    )
    if (length == 0) return
    val content = remember(encoded, encrypted, hex) { if (encrypted || hex) view.hex(send) else view.text(send) }
    SelectionContainer {
        Text(
            content, Modifier.fillMaxWidth().phosphorDisplay().padding(12.dp).testTag("flow_prefix_value"),
            fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = LightGuide.phosphor
        )
    }
}

@Composable
private fun SampleHeader(
    inspection: FlowInspection?,
    slice: FlowInspection,
    pinned: Boolean,
    active: Boolean?,
    fresh: Boolean,
    toggle: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        val newer = ((inspection?.transferCount ?: 0L) - slice.transferCount).coerceAtLeast(0)
        Text(
            when {
                !pinned -> if (fresh) "Сейчас" else "Последний снимок"
                newer > 0L -> "Снимок · ещё $newer"
                else -> "Снимок"
            },
            Modifier.weight(1f).testTag("flow_sample"), color = LightGuide.accent,
            style = MaterialTheme.typography.titleSmall
        )
        InstrumentAuxKey(toggle, Modifier.testTag("flow_freeze")) {
            Text(
                when {
                    !pinned -> "Зафиксировать"
                    active == false -> "К итогам"
                    active == true && fresh -> "К текущим"
                    else -> "К последнему снимку"
                }
            )
        }
    }
}

@Composable
private fun TransferTimeline(slice: FlowInspection, selected: Long?, select: (Long?) -> Unit) {
    val transfers = slice.transfers
    val peak = remember(transfers) { transfers.maxOf { it.bytes }.coerceAtLeast(1L) }
    val clock = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT) }
    Column(Modifier.fillMaxWidth().phosphorDisplay().padding(horizontal = 10.dp, vertical = 4.dp)) {
        transfers.forEach { transfer ->
            val ink = if (transfer.upload) LightGuide.warning else LightGuide.accent
            val open = transfer.sequence == selected
            val label = if (transfer.upload) "От программы" else "К программе"
            val time = remember(transfer.atMs, clock) { clock.format(Date(transfer.atMs)) }
            Column(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .testTag("flow_transfer_${transfer.sequence}")
                    .semantics { stateDescription = if (open) "Подробно" else "Кратко" }
                    .clickable(role = Role.Button, onClickLabel = if (open) "Свернуть" else "Показать интервал") {
                        select(if (open) null else transfer.sequence)
                    }.padding(vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)
            ) {
                Text(
                    "$time   ${if (transfer.upload) "↑" else "↓"}  ${TrafficUnits.bytes(transfer.bytes)}",
                    color = ink, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall
                )
                Box(Modifier.fillMaxWidth().height(3.dp).background(LightGuide.background)) {
                    Box(
                        Modifier.fillMaxWidth((transfer.bytes.toFloat() / peak).coerceIn(.008f, 1f))
                            .fillMaxHeight().background(ink)
                    )
                }
                if (open) {
                    Text(
                        "№${transfer.sequence} · $label · ${transfer.bytes} Б", color = LightGuide.ink,
                        style = MaterialTheme.typography.bodySmall
                    )
                    val delta = slice.intervalBefore(transfer)
                    Text(
                        if (delta == null) {
                            "Нет соседнего замера для интервала"
                        } else {
                            "После предыдущей передачи прошло $delta мс"
                        },
                        color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

@Composable
private fun NoTransfers(limited: Boolean, active: Boolean?) {
    Text(
        when {
            limited -> "Фрагменты и интервалы не переданы в этом снимке."
            active != true -> "В журнале нет данных о передачах для этого соединения."
            else -> "Пока нет данных о передачах. Ядро ещё не сообщило о них для этого соединения."
        },
        style = MaterialTheme.typography.bodyMedium
    )
}

@Composable
private fun TransferScope(slice: FlowInspection, network: String?) {
    Text(
        when {
            !slice.payloadAvailable -> "Ядро передало только счётчики. Границы пакетов неизвестны."
            network.equals("udp", true) -> "Каждая строка соответствует одной наблюдаемой датаграмме UDP."
            network.equals("tcp", true) -> "Строка показывает чтение или запись TCP. Границы пакетов и сообщений неизвестны."
            else -> "Ядро не указало транспорт. Границы пакетов неизвестны."
        },
        color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
    )
}
