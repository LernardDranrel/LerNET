package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.routing.policy.PolicyTarget
import kotlinx.coroutines.delay

fun portId(target: PolicyTarget): String = when (target) {
    PolicyTarget.Direct -> "direct"
    PolicyTarget.Block -> "block"
    PolicyTarget.CurrentExit -> "current"
    is PolicyTarget.Profile -> "profile:${target.id}"
    is PolicyTarget.Folder -> "folder:${target.id}"
    is PolicyTarget.Channel -> "channel:${target.id}"
}

/** Both the jack and the whole destination row select the same policy target. A cancelled drag does nothing. */
@Composable
fun <T : Any> PatchBayDialog(
    title: String,
    choices: List<Pair<T, String>>,
    selected: T?,
    enabled: (T) -> Boolean,
    close: () -> Unit,
    connect: (T) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val visible = remember(choices, query) { choices.filter { it.second.contains(query.trim(), true) } }
    val positions = remember(choices) { choices.mapIndexed { index, choice -> choice.first to index }.toMap() }
    val chosen = remember(choices, selected) { choices.firstOrNull { it.first == selected } }
    val ports = remember { mutableStateMapOf<T, Rect>() }
    val list = rememberLazyListState()
    var reveal by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    var viewport by remember { mutableStateOf(Rect.Zero) }
    var returnPort by remember { mutableStateOf(Offset.Zero) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var cableOrigin by remember { mutableStateOf(Offset.Zero) }
    var plug by remember { mutableStateOf(Offset.Zero) }
    var drag by remember(choices, query) { mutableStateOf<Offset?>(null) }
    val accept by rememberUpdatedState(enabled)
    val select by rememberUpdatedState(connect)
    fun socketAt(point: Offset): T? {
        if (!viewport.contains(point)) return null
        return ports.entries.firstOrNull { it.value.contains(point) && accept(it.key) }?.key
    }
    LaunchedEffect(visible, selected, reveal) {
        if (visible.isNotEmpty()) {
            val position = if (query.isBlank()) visible.indexOfFirst { it.first == selected } else 0
            list.scrollToItem(position.coerceAtLeast(0))
        }
    }
    LaunchedEffect(drag != null, density) {
        val margin = with(density) { 40.dp.toPx() }
        val step = with(density) { 12.dp.toPx() }
        while (drag != null) {
            val point = drag ?: break
            if (viewport.contains(point)) {
                val edge = minOf(margin, viewport.height / 4f)
                val distance = when {
                    point.y < viewport.top + edge -> point.y - viewport.top - edge
                    point.y > viewport.bottom - edge -> point.y - viewport.bottom + edge
                    else -> 0f
                }
                if (distance != 0f && edge > 0) list.scrollBy((distance / edge).coerceIn(-1f, 1f) * step)
            }
            delay(16)
        }
    }
    val showChosen = {
        query = ""
        reveal++
        Unit
    }
    val markReturn: (Offset) -> Unit = { returnPort = it }
    InstrumentDialog(onDismissRequest = close, title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) }, text = {
        BoxWithConstraints(Modifier.fillMaxWidth().onGloballyPositioned { origin = it.positionInRoot() }) {
            val short = maxHeight < 218.dp * density.fontScale.coerceAtLeast(1f)
            val searchable = choices.size > 6
            val paired = chosen != null && searchable && short && maxWidth >= 356.dp
            val bayHeight = (choices.size.coerceIn(2, 6) * 49).dp
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (short) 4.dp else 8.dp)) {
                if (searchable) {
                    Row(
                        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (paired) {
                            SelectedPort(chosen.second, enabled(chosen.first), Modifier.weight(1f), markReturn, showChosen)
                        }
                        InstrumentSearch(
                            query, { query = it }, "Поиск выхода", Modifier.weight(1f),
                            inputModifier = Modifier.testTag("patch_query")
                        )
                    }
                }
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false).clip(InstrumentShapes.medium)
                        .background(LightGuide.well).border(1.dp, LightGuide.rim, InstrumentShapes.medium).padding(5.dp)
                ) {
                    // Reserve space for the current connection before measuring the scrollable sockets.
                    Box(Modifier.fillMaxWidth().weight(1f, fill = false).height(bayHeight)) {
                        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                            Column(
                                Modifier.width(if (short) 50.dp else 68.dp).heightIn(min = 48.dp)
                                    .testTag("patch_cable")
                                    .onGloballyPositioned { cableOrigin = it.positionInRoot() }
                                    .semantics { contentDescription = "Кабель. Перетащи к выходу или нажми на гнездо." }
                                    .pointerInput(choices, query) {
                                        detectDragGestures(
                                            onDragStart = { drag = cableOrigin + it },
                                            onDragCancel = { drag = null },
                                            onDragEnd = {
                                                val point = drag
                                                drag = null
                                                if (point != null) socketAt(point)?.let(select)
                                            },
                                        ) { event, _ ->
                                            event.consume()
                                            drag = cableOrigin + event.position
                                        }
                                    },
                                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    Modifier.size(25.dp).onGloballyPositioned { plug = it.boundsInRoot().center }
                                        .border(3.dp, LightGuide.metal, CircleShape).background(LightGuide.panel, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        Modifier.size(12.dp).border(2.dp, LightGuide.bevel, CircleShape).background(
                                            LightGuide.well,
                                            CircleShape
                                        )
                                    )
                                }
                                if (!short) {
                                    Text(
                                        "Кабель", Modifier.padding(top = 4.dp), color = LightGuide.muted,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                            DialogList(
                                Modifier.weight(1f).fillMaxHeight().padding(end = 4.dp).testTag("patch_list")
                                    .onGloballyPositioned { viewport = it.boundsInRoot() },
                                state = list
                            ) {
                                if (visible.isEmpty()) {
                                    item {
                                        Text("Ничего не найдено", Modifier.padding(8.dp), color = LightGuide.muted)
                                    }
                                }
                                items(visible, key = { positions.getValue(it.first) }) { (id, name) ->
                                    DisposableEffect(id) { onDispose { ports.remove(id) } }
                                    val allowed = enabled(id)
                                    val lit = allowed &&
                                        (id == selected || drag?.let { viewport.contains(it) && ports[id]?.contains(it) == true } == true)
                                    Row(
                                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                            .testTag("patch_port:" + positions.getValue(id))
                                            .onGloballyPositioned {
                                                val bounds = it.boundsInRoot()
                                                if (ports[id] != bounds) ports[id] = bounds
                                            }
                                            .selectable(id == selected, enabled = allowed, role = Role.RadioButton) {
                                                if (allowed) connect(id)
                                            }.padding(vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            Modifier.size(14.dp).background(LightGuide.well, CircleShape)
                                                .border(3.dp, if (lit) LightGuide.phosphor else LightGuide.bevel, CircleShape)
                                        )
                                        Text(
                                            name, Modifier.padding(start = 9.dp),
                                            color = if (allowed) LightGuide.ink else LightGuide.muted,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    HorizontalDivider(color = LightGuide.rim)
                                }
                            }
                        }
                    }
                    if (chosen != null && !paired) {
                        HorizontalDivider(color = LightGuide.rim)
                        SelectedPort(chosen.second, enabled(chosen.first), Modifier.fillMaxWidth(), markReturn, showChosen)
                    }
                }
            }
            // The chosen socket can sit above the well in landscape. Draw across the
            // whole panel and snap the lead to the same jack that will accept the drop.
            Canvas(Modifier.matchParentSize().clipToBounds()) {
                if (plug == Offset.Zero) return@Canvas
                val point = drag
                val socket = (if (point == null) selected else socketAt(point))?.let { ports[it] }
                    ?.takeIf { it.height >= 8.dp.toPx() && viewport.contains(it.center) }
                val end = socket?.let { Offset(it.left + 7.dp.toPx(), it.center.y) }
                    ?: point ?: returnPort.takeIf { chosen != null && it != Offset.Zero } ?: return@Canvas
                val a = plug - origin
                val b = end - origin
                val middle = if (socket == null && point == null) 4.dp.toPx() else (a.x + b.x) / 2
                val path = Path().apply {
                    moveTo(a.x, a.y)
                    cubicTo(middle, a.y, middle, b.y, b.x, b.y)
                }
                drawPath(path, LightGuide.well, style = Stroke(5.dp.toPx()))
                drawPath(path, LightGuide.accent, style = Stroke(2.4.dp.toPx()))
            }
        }
    }, confirmButton = { LightGuideKey("Закрыть", close, Modifier.fillMaxWidth().testTag("patch_close")) })
}

@Composable
private fun SelectedPort(name: String, allowed: Boolean, modifier: Modifier, locate: (Offset) -> Unit, show: () -> Unit) {
    Row(
        modifier.heightIn(min = 48.dp).testTag("patch_selected")
            .clickable(role = Role.Button, onClickLabel = "Показать выбранный выход", onClick = show)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            Modifier.size(12.dp).onGloballyPositioned { locate(it.boundsInRoot().center) }
                .border(2.dp, if (allowed) LightGuide.phosphor else LightGuide.warning, CircleShape)
        )
        val label = if (allowed) "Выбрано" else "Недоступно"
        Text(
            "$label · $name", color = if (allowed) LightGuide.ink else LightGuide.warning,
            style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis
        )
    }
}
