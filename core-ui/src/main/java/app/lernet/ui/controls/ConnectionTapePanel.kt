package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.engine.site.ConnectionTape
import app.lernet.engine.site.SiteObservation
import app.lernet.engine.site.SiteRoute
import app.lernet.engine.site.TransferMark
import app.lernet.engine.site.mark
import app.lernet.engine.text.TrafficUnits
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

/** Memory only. The caller owns the snapshot so checking a site and coming back keeps the playhead. */
@Stable
class JournalTape {
    var position by mutableStateOf<TapePosition?>(null)
        private set
    var moment by mutableStateOf<JournalMoment?>(null)
        private set
    var pendingJump by mutableStateOf(false)
        private set

    fun open(tape: ConnectionTape) {
        position = TapePosition(tape)
    }
    fun close() {
        position = null
    }
    fun focus(atMs: Long?) {
        close()
        moment = atMs?.let(::JournalMoment)
        pendingJump = atMs != null
    }
    fun jumped() {
        pendingJump = false
    }
}

@Stable
class TapePosition(private val source: ConnectionTape) {
    var tape by mutableStateOf(source)
        private set
    var index by mutableIntStateOf(source.startIndex)
        private set
    val focused get() = tape !== source
    val item get() = tape.entries[index]

    fun seek(to: Int) {
        index = to.coerceIn(tape.entries.indices)
    }

    fun toggleHost() {
        val anchor = item.id
        val next = if (focused) source else source.forHost(index)
        index = next.entries.indexOfFirst { it.id == anchor }
        tape = next
    }
}

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm:ss")
private fun SiteObservation.clock(): String = startedAtMs?.let {
    clockFormat.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()))
} ?: "—"

private fun SiteObservation.routeLabel() = when (route) {
    SiteRoute.DIRECT -> "Напрямую"
    SiteRoute.BLOCK -> "Запрет"
    SiteRoute.UNKNOWN -> "Маршрут неизвестен"
    SiteRoute.VPN -> exit?.takeUnless { it.isBlank() || it == "через VPN (proxy)" } ?: "Через VPN"
}

private fun TransferMark.title() = when (this) {
    TransferMark.RECEIVED -> "Получены данные"
    TransferMark.SILENT -> "Без ответа"
    TransferMark.OPEN -> "Соединение открыто"
    TransferMark.UNOBSERVED -> "Нет записи о завершении"
    TransferMark.BLOCKED -> "Запрет по правилу"
    TransferMark.EMPTY -> "Без передачи данных"
}

@Composable
fun TapeKey(tape: ConnectionTape, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().instrumentPlate().clickable(role = Role.Button, onClick = onOpen)
            .testTag("tape_open").heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1.35f)) {
            Text("Лента связи", color = LightGuide.ink, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
            val summary = when {
                tape.demo -> "Демо без VPN"
                tape.silent.isNotEmpty() -> "Без ответа · " + tape.silent.size
                else -> "Соединения · " + tape.entries.size
            }
            Text(
                summary, color = if (!tape.demo && tape.silent.isNotEmpty()) LightGuide.problem else LightGuide.accent,
                style = MaterialTheme.typography.bodySmall
            )
        }
        Box(Modifier.weight(1f).phosphorDisplay().padding(4.dp)) {
            TapeScope(tape, tape.startIndex, Modifier.fillMaxWidth().height(32.dp))
        }
        KeyIcon(KeyGlyph.Next, tint = LightGuide.paper)
    }
}

@Composable
fun ConnectionTapePanel(
    position: TapePosition,
    onClose: () -> Unit,
    onCheckSite: ((SiteObservation) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val tape = position.tape
    val item = position.item
    val index = position.index
    var playing by remember(tape) { mutableStateOf(false) }
    val seek: (Int) -> Unit = { i ->
        playing = false
        position.seek(i)
    }
    LaunchedEffect(tape, playing) {
        if (playing) {
            while (position.index < tape.entries.lastIndex) {
                delay(if (position.item.mark == TransferMark.SILENT) 1200 else 680)
                if (!playing || position.tape !== tape) break
                position.seek(position.index + 1)
            }
            playing = false
        }
    }
    BoxWithConstraints(modifier.fillMaxSize().instrumentDesk(), contentAlignment = Alignment.TopCenter) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val wide = maxWidth >= 740.dp * scale
        val short = maxHeight < 570.dp * scale
        val compact = maxWidth < 338.dp * scale
        val counter = (index + 1).toString() + " / " + tape.entries.size
        val gap = if (maxWidth < 380.dp) 6.dp else 10.dp
        Column(Modifier.widthIn(max = 920.dp).fillMaxHeight().padding(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
            Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Лента связи", color = LightGuide.ink, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        if (tape.demo) "ДЕМО  /  БЕЗ СЕТИ" else "СНИМОК ЖУРНАЛА", color = LightGuide.warning,
                        style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace
                    )
                }
                InstrumentAuxKey(onClose, Modifier.heightIn(min = 45.dp).testTag("tape_close")) { Text("Назад") }
            }
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(gap)
            ) {
                Column(
                    Modifier.fillMaxWidth().instrumentPlate(fasteners = true).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Column(
                        Modifier.fillMaxWidth().phosphorDisplay().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            InstrumentLamp(item.mark.tint())
                            Text(
                                item.address.host, color = LightGuide.phosphor, fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).testTag("tape_host")
                            )
                            if (!compact) {
                                Text(
                                    item.clock(), color = LightGuide.paper, style = MaterialTheme.typography.labelLarge,
                                    fontFamily = FontFamily.Monospace, maxLines = 1
                                )
                            }
                        }
                        if (compact) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Readout(item.clock(), LightGuide.paper)
                                Readout(counter, LightGuide.muted)
                            }
                        }
                        TapeScope(
                            tape, index,
                            Modifier.fillMaxWidth().height(
                                if (short) {
                                    78.dp
                                } else if (wide) {
                                    148.dp
                                } else {
                                    112.dp
                                }
                            ),
                            seek
                        )
                        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Readout("↓ " + TrafficUnits.bytes(item.download), TransferMark.RECEIVED.tint())
                            if (!compact) Readout(counter, LightGuide.muted)
                            Readout("↑ " + TrafficUnits.bytes(item.upload), LightGuide.warning)
                        }
                    }
                    TapeTransport(index, tape.entries.size, playing, {
                        if (!playing && index == tape.entries.lastIndex) position.seek(0)
                        playing = !playing
                    }, seek)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        InstrumentChoice(
                            position.focused, {
                                playing = false
                                position.toggleHost()
                            },
                            { Text(if (position.focused) "Все адреса" else "Только этот адрес") },
                            Modifier.weight(1f).heightIn(min = 44.dp).testTag("tape_focus")
                        )
                        InstrumentKey(
                            { tape.nextSilent(index)?.let(seek) },
                            Modifier.weight(1f).heightIn(min = 44.dp).testTag("tape_silent"),
                            enabled = tape.silent.any { it != index }
                        ) {
                            Text(
                                "Без ответа · " + tape.silent.size,
                                color = if (tape.silent.isEmpty()) LightGuide.muted else LightGuide.problem
                            )
                        }
                    }
                }
                TapeEvidence(tape, index, wide, seek)
                if (!tape.demo && onCheckSite != null) {
                    SiteCheckKey({
                        playing = false
                        onCheckSite(item)
                    }, Modifier.fillMaxWidth())
                }
                Text(
                    if (tape.demo &&
                        position.focused
                    ) {
                        "Теперь видны только соединения с этим адресом. Нажмите «Раньше» или «Позже», чтобы сравнить выходы."
                    } else if (tape.demo) {
                        "Проведите по шкале. Каждый столбец — одно соединение. Сверху полученные байты, снизу отправленные."
                    } else {
                        "Столбцы идут по порядку соединений. Сверху полученные байты, снизу отправленные. Высота — в логарифмической " +
                            "шкале. Снимок не обновляется во время просмотра."
                    },
                    color = LightGuide.muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = gap)
                )
            }
        }
    }
}

@Composable
private fun RowScope.Readout(value: String, ink: Color) {
    Text(value, color = ink, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
}

@Composable
private fun TapeEvidence(tape: ConnectionTape, index: Int, wide: Boolean, seek: (Int) -> Unit) {
    val item = tape.entries[index]
    val (before, after) = remember(tape, index) { tape.neighbours(index) }
    val run = remember(tape, index) { tape.silentRun(index) }
    val facts: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                item.mark.title(), color = item.mark.tint(), fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("tape_result")
            )
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val address = listOfNotNull(item.address.host, item.transport, item.port?.toString()).joinToString(" · ")
                    Text(address, color = LightGuide.ink, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        listOfNotNull(item.rule ?: "Правило неизвестно", item.routeLabel()).joinToString("  →  "),
                        color = LightGuide.paper, style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }
    val neighbours: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val context = when {
                run < 2 -> "Тот же адрес"
                item.mark == TransferMark.RECEIVED -> "Тот же адрес · до этого " + run + " подряд без ответа"
                else -> "Тот же адрес · " + run + " подряд без ответа"
            }
            Text(context, style = MaterialTheme.typography.labelLarge, color = LightGuide.muted)
            if (before == null && after == null) {
                Text(
                    if (item.startedAtMs == null) {
                        "Ядро не передало время начала."
                    } else {
                        "В снимке нет записей с другим " +
                            "временем для сравнения."
                    },
                    color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
                )
            }
            if (before != null) Neighbour("Раньше", "tape_before", tape.entries[before]) { seek(before) }
            if (after != null) Neighbour("Позже", "tape_after", tape.entries[after]) { seek(after) }
        }
    }
    if (wide) {
        Row(Modifier.fillMaxWidth().instrumentPlate().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.weight(.85f)) { facts() }
            Box(Modifier.weight(1.15f)) { neighbours() }
        }
    } else {
        Column(Modifier.fillMaxWidth().instrumentPlate().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            facts()
            PrintedDivider()
            neighbours()
        }
    }
}

@Composable
private fun Neighbour(label: String, tag: String, item: SiteObservation, go: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).background(Color(0x5c091414), InstrumentShapes.small)
            .clickable(role = Role.Button, onClick = go).testTag(tag).padding(horizontal = 7.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Column {
            Text(label, style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
            Text(item.clock(), style = MaterialTheme.typography.labelMedium, color = LightGuide.phosphor, fontFamily = FontFamily.Monospace)
        }
        Column(Modifier.weight(1f)) {
            Text(
                item.routeLabel(),
                color = LightGuide.ink,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                if (item.mark == TransferMark.RECEIVED) "↓ " + TrafficUnits.bytes(item.download) else item.mark.title(),
                color = item.mark.tint(), style = MaterialTheme.typography.bodySmall
            )
        }
        KeyIcon(KeyGlyph.Next, tint = LightGuide.muted)
    }
}
