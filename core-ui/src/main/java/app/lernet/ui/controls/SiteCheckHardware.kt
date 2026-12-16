package app.lernet.ui.controls

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.engine.site.SiteCheckPhase
import app.lernet.engine.site.SiteCheckState
import app.lernet.engine.site.SiteExit
import app.lernet.engine.site.SiteMeasurement
import app.lernet.engine.site.SiteProbeIssue
import app.lernet.engine.site.SiteProbeOutcome
import app.lernet.engine.site.SiteProbeStage
import app.lernet.engine.site.SiteReading
import app.lernet.engine.site.SiteTimings
import kotlin.math.abs

@Composable
internal fun SiteSocketPicture(modifier: Modifier, occupied: Boolean = false) {
    val plate = instrumentPlate(if (occupied) "site-plug" else "site-socket")
    Image(plate, contentDescription = null, modifier = modifier)
}

@Composable
private fun SiteMountedPlug(exitId: String?) {
    val reduced = LocalInstrumentMotionReduced.current
    val travel = remember { Animatable(1f) }
    var previous by remember { mutableStateOf(exitId) }
    LaunchedEffect(exitId, reduced) {
        val replaced = exitId != null && exitId != previous
        previous = exitId
        travel.snapTo(if (replaced && !reduced) 0f else 1f)
        if (travel.value < 1f) travel.animateTo(1f, tween(175))
    }
    Box(Modifier.size(21.dp)) {
        SiteSocketPicture(Modifier.matchParentSize())
        if (exitId != null) {
            SiteSocketPicture(
                Modifier.matchParentSize().graphicsLayer {
                    val distance = 1f - travel.value
                    translationX = -4.dp.toPx() * distance
                    rotationZ = -10f * distance
                    alpha = 1f - .32f * distance
                },
                occupied = true
            )
        }
    }
}

@Composable
internal fun SiteCheckHardware(state: SiteCheckState, onPickReserve: () -> Unit, reserveDrop: SiteReserveDrop?) {
    if (reserveDrop != null) {
        DisposableEffect(reserveDrop) {
            onDispose { reserveDrop.bounds = null }
        }
    }
    val session = state.session
    val run = state.measured
    val running = run?.phase == SiteCheckPhase.RUNNING
    val primary = run?.exits?.firstOrNull() ?: session?.primary
    val reserve = if (run != null) run.exits.getOrNull(1) else state.reserve
    var readReserve by remember(reserve?.id) { mutableStateOf(false) }
    val canChoose = !state.pastMeasurement && !running && session?.reserves?.isNotEmpty() == true
    Column(Modifier.fillMaxWidth().instrumentGlass().padding(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            if (state.pastMeasurement) "Выходы прошлого замера" else "Выходы замера",
            Modifier.padding(start = 4.dp, top = 2.dp),
            color = LightGuide.muted, style = MaterialTheme.typography.labelSmall,
        )
        val a = SiteSocketState(
            "A · основной", "site_socket_a", primary, run?.readings?.get(primary?.id),
            busy = running && run.readings.isEmpty()
        )
        val b = SiteSocketState(
            "B · резерв", "site_socket_b", reserve, run?.readings?.get(reserve?.id),
            busy = running && run.readings.isNotEmpty()
        )
        SiteSockets(a, b, readReserve, { readReserve = it }, reserveDrop, onPickReserve.takeIf { canChoose })
        SocketDetails(if (readReserve) b.reading else a.reading, run, readReserve)
    }
}

private data class SiteSocketState(
    val label: String,
    val tag: String,
    val exit: SiteExit?,
    val reading: SiteReading?,
    val busy: Boolean,
)

@Composable
private fun SiteSockets(
    primary: SiteSocketState,
    reserve: SiteSocketState,
    readReserve: Boolean,
    choose: (Boolean) -> Unit,
    reserveDrop: SiteReserveDrop?,
    onEject: (() -> Unit)?,
) {
    val selectable = reserve.exit != null
    if (!selectable && onEject == null) {
        SiteSocket(primary, selected = true, onRead = null, modifier = Modifier.fillMaxWidth())
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < 346.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val a: @Composable (Modifier) -> Unit = { modifier ->
            SiteSocket(primary, !readReserve, { choose(false) }.takeIf { selectable }, modifier)
        }
        val b: @Composable (Modifier) -> Unit = { modifier ->
            val placement = if (reserveDrop != null) {
                Modifier.onGloballyPositioned { reserveDrop.bounds = it.boundsInWindow() }
            } else {
                Modifier
            }
            SiteSocket(
                reserve, readReserve, { choose(true) }.takeIf { selectable },
                modifier.then(placement), highlighted = reserveDrop?.highlighted == true, onEject = onEject,
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (stacked) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    a(Modifier.fillMaxWidth())
                    b(Modifier.fillMaxWidth())
                }
                SiteDial(readReserve, selectable, choose)
            } else {
                a(Modifier.weight(1f))
                SiteDial(readReserve, selectable, choose)
                b(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun SocketDetails(read: SiteReading?, run: SiteMeasurement?, readReserve: Boolean) {
    val running = run?.phase == SiteCheckPhase.RUNNING
    val label = when {
        read != null -> siteSocketReadout(read)
        run == null -> "HEAD · HTTPS · порт 443 · без перехода по ссылкам"
        !running -> "Нет завершённого замера"
        else -> if (readReserve && run.readings.isEmpty()) "Резерв будет проверен следом" else "Ждём ответ от выхода"
    }
    Text(
        label,
        color = if (read?.outcome == SiteProbeOutcome.ERROR || read?.outcome == SiteProbeOutcome.TIMEOUT) {
            LightGuide.warning
        } else {
            LightGuide.muted
        },
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(start = 4.dp).testTag("site_socket_readout")
    )
    read?.timings?.let { SiteTimingStrip(it) }
}

/** All numbers in this row are phase durations. Missing measurements are not zeroes. */
@Composable
private fun SiteTimingStrip(times: SiteTimings) {
    BoxWithConstraints(Modifier.fillMaxWidth().phosphorDisplay().testTag("site_timing_strip").padding(8.dp)) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val tight = maxWidth < 220.dp * scale
        val rows = listOf("CONNECT" to times.connectMs, "TLS" to times.tlsMs, "HTTP" to times.httpMs)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            rows.chunked(if (tight) 1 else 3).forEach { group ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    group.forEach { (name, value) ->
                        val time = when (value) {
                            null -> "—"
                            0L -> "< 1 мс"
                            else -> "$value мс"
                        }
                        val shade = if (value == null) LightGuide.muted else LightGuide.phosphor
                        if (tight) {
                            Text(name, Modifier.weight(1f), color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
                            Text(time, color = shade, style = MaterialTheme.typography.labelMedium)
                        } else {
                            Column(Modifier.weight(1f)) {
                                Text(name, color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
                                Text(time, color = shade, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun siteSocketReadout(reading: SiteReading): String {
    val waiting = when (reading.reached) {
        SiteProbeStage.TLS -> "HTTP"
        SiteProbeStage.CONNECT -> "TLS"
        else -> "CONNECT"
    }
    val detail = when (reading.outcome) {
        SiteProbeOutcome.REPLY -> reading.statusCode?.let { "HTTP $it" } ?: "Получен ответ"
        SiteProbeOutcome.TIMEOUT -> "Таймаут на этапе $waiting"
        SiteProbeOutcome.ERROR -> reading.issue.failureLabel(waiting)
        SiteProbeOutcome.DEFERRED -> "Лимит запросов · повторите позже"
        SiteProbeOutcome.UNAVAILABLE -> "Выход недоступен"
    }
    return reading.elapsedMs?.let { "$detail · $it мс" } ?: detail
}

private fun SiteProbeIssue?.failureLabel(waiting: String) = when (this) {
    SiteProbeIssue.CERTIFICATE -> "Не прошла проверка сертификата TLS"
    SiteProbeIssue.LOCAL_CONNECT -> "Локальный прокси недоступен"
    SiteProbeIssue.TLS -> "Не удалось установить TLS"
    SiteProbeIssue.NO_HTTP -> "TLS установлен, ответа HTTP нет"
    SiteProbeIssue.NO_TUNNEL -> "Нет подтверждения CONNECT от прокси"
    null -> "Сбой на этапе $waiting"
}

@Composable
internal fun SiteMeasureKey(state: SiteCheckState, onMeasure: () -> Unit, useCurrent: () -> Unit) {
    val running = state.measured?.phase == SiteCheckPhase.RUNNING
    if (!running && state.pastMeasurement) {
        if (state.session != null) {
            InstrumentAuxKey(
                useCurrent,
                Modifier.fillMaxWidth().heightIn(min = 49.dp).testTag("site_use_current")
            ) { Text("К текущим выходам") }
        }
        return
    }
    val enabled = running || state.restriction == null
    InstrumentCommand(onMeasure, Modifier.fillMaxWidth().heightIn(min = 49.dp).testTag("site_measure"), enabled) {
        Text(
            when {
                running -> "Остановить"
                state.reserve != null -> "Проверить A и B"
                else -> "Проверить сайт"
            },
            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun SiteSocket(
    socket: SiteSocketState,
    selected: Boolean,
    onRead: (() -> Unit)?,
    modifier: Modifier,
    highlighted: Boolean = false,
    onEject: (() -> Unit)? = null
) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val action = if (onRead != null) Modifier.selectable(selected, role = Role.RadioButton, onClick = onRead) else Modifier
    val shape = InstrumentShapes.small
    Row(
        modifier.heightIn(min = 66.dp * scale).clip(shape)
            .background(Brush.verticalGradient(listOf(if (selected) LightGuide.selection else LightGuide.surface, LightGuide.well)), shape)
            .border(
                1.dp,
                when {
                    highlighted -> LightGuide.accent
                    selected -> LightGuide.paperShade
                    else -> LightGuide.rim
                },
                shape
            ).padding(5.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = 49.dp).then(action).testTag(socket.tag), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SiteMountedPlug(socket.exit?.id)
            SocketLabel(socket, Modifier.weight(1f))
        }
        if (onEject != null) {
            InstrumentIconKey(onEject, Modifier.size(44.dp).testTag("site_pick_reserve")) {
                KeyIcon(KeyGlyph.Eject, Modifier.size(18.dp), description = "Выбрать резерв для замера")
            }
        }
    }
}

@Composable
private fun SiteDial(readReserve: Boolean, enabled: Boolean, onSelect: (Boolean) -> Unit) {
    val choose by rememberUpdatedState(onSelect)
    val plate = instrumentPlate("site-selector")
    var pointerTurn by remember { mutableFloatStateOf(0f) }
    var turning by remember { mutableStateOf(false) }
    val reduced = LocalInstrumentMotionReduced.current
    val detent = if (readReserve) 30f else -30f
    val angle by animateFloatAsState(
        (detent + pointerTurn).coerceIn(-41f, 41f),
        tween(if (turning || reduced) 0 else 175), label = "site dial detent"
    )
    val action = if (enabled) {
        Modifier.dialKeys(choose).pointerInput(reduced) {
            var drag = 0f
            detectHorizontalDragGestures(
                onDragStart = {
                    drag = 0f
                    turning = true
                    pointerTurn = 0f
                },
                onDragEnd = {
                    if (abs(drag) > 8.dp.toPx()) choose(drag > 0)
                    pointerTurn = 0f
                    turning = false
                },
                onDragCancel = {
                    pointerTurn = 0f
                    turning = false
                },
                onHorizontalDrag = { change, amount ->
                    change.consume()
                    drag += amount
                    if (!reduced) pointerTurn = (drag / 1.dp.toPx()).coerceIn(-28f, 28f)
                },
            )
        }.clickable(role = Role.Button) { choose(!readReserve) }
    } else {
        Modifier
    }
    Column(
        Modifier.clip(InstrumentShapes.small).then(action).testTag("site_dial").semantics(mergeDescendants = true) {
            contentDescription = "Показания выходов"
            stateDescription = "Выбран выход ${if (readReserve) "B" else "A"}"
        },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.size(45.dp), contentAlignment = Alignment.Center) {
            Image(plate, null, Modifier.size(39.dp).graphicsLayer { rotationZ = angle })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("A", color = if (!readReserve) LightGuide.paper else LightGuide.muted, style = MaterialTheme.typography.labelSmall)
            Text("B", color = if (readReserve) LightGuide.paper else LightGuide.muted, style = MaterialTheme.typography.labelSmall)
        }
    }
}

private fun Modifier.dialKeys(choose: (Boolean) -> Unit) = onKeyEvent { key ->
    if (key.type != KeyEventType.KeyDown) return@onKeyEvent false
    when (key.key) {
        Key.DirectionLeft -> choose(false)
        Key.DirectionRight -> choose(true)
        else -> return@onKeyEvent false
    }
    true
}

@Composable
internal fun SiteReservePicker(
    exits: List<SiteExit>,
    current: SiteExit?,
    changed: Boolean,
    onDismiss: () -> Unit,
    onChoose: (SiteExit?) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val visible = remember(exits, query) {
        val terms = query.trim().split(Regex("\\s+"))
        exits.filter { exit -> terms.all { term -> exit.name.contains(term, true) || exit.country?.contains(term, true) == true } }
    }
    InstrumentDialog(onDismissRequest = onDismiss, title = { Text("Резерв для замера") }, text = {
        if (changed) {
            Text(
                "Подключение изменилось. Откройте список заново, чтобы выбрать резерв в текущей сети.",
                Modifier.verticalScroll(rememberScrollState()).testTag("site_reserve_changed"), color = LightGuide.warning
            )
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (exits.size > 6) {
                    InstrumentSearch(
                        query, { query = it.take(128) }, "Найти кассету", Modifier.fillMaxWidth(),
                        inputModifier = Modifier.testTag("site_reserve_search")
                    )
                }
                DialogList(Modifier.fillMaxWidth().heightIn(max = 280.dp).weight(1f, fill = false)) {
                    item { InstrumentJackRow("Только основной выход", "Один контрольный запрос", "", { onChoose(null) }) }
                    items(visible, key = SiteExit::id) { exit ->
                        InstrumentJackRow(
                            exit.name, exit.country.orEmpty(), if (exit.id == current?.id) "Выбран" else "",
                            { onChoose(exit) }, Modifier.testTag("site_reserve_${exit.id}")
                        )
                    }
                    if (visible.isEmpty()) item { Text("Подходящих кассет нет", color = LightGuide.muted) }
                }
            }
        }
    }, confirmButton = { InstrumentCommand(onDismiss) { Text("Закрыть") } })
}

@Composable
private fun SocketLabel(socket: SiteSocketState, modifier: Modifier) {
    val reading = socket.reading
    val tint = when (reading?.outcome) {
        SiteProbeOutcome.REPLY -> if ((reading.statusCode ?: 0) >= 400) LightGuide.warning else LightGuide.success
        SiteProbeOutcome.TIMEOUT, SiteProbeOutcome.ERROR, SiteProbeOutcome.DEFERRED -> LightGuide.warning
        else -> LightGuide.muted
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(
            socket.label,
            color = LightGuide.muted,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            socket.exit?.name ?: "Пусто",
            color = LightGuide.ink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        Text(
            when (reading?.outcome) {
                SiteProbeOutcome.REPLY -> reading.statusCode?.let { "HTTP $it" } ?: "Ответ"
                SiteProbeOutcome.TIMEOUT -> "Таймаут"
                SiteProbeOutcome.ERROR -> "Ошибка"
                SiteProbeOutcome.DEFERRED -> "Лимит"
                else -> if (socket.busy) "Замер…" else "—"
            },
            color = tint, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}
