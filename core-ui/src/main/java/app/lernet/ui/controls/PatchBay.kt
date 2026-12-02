package app.lernet.ui.controls

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.routing.policy.PolicyTarget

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
fun <T: Any> PatchBayDialog(title: String, choices: List<Pair<T, String>>, selected: T?,
    enabled: (T) -> Boolean, close: () -> Unit, connect: (T) -> Unit) {
    var query by remember { mutableStateOf("") }
    val visible = remember(choices, query) { choices.filter { it.second.contains(query, true) } }
    val positions = remember(choices) { choices.mapIndexed { index, choice -> choice.first to index }.toMap() }
    val ports = remember { mutableStateMapOf<T, Rect>() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var plug by remember { mutableStateOf(Offset.Zero) }
    var drag by remember { mutableStateOf<Offset?>(null) }
    val accept by rememberUpdatedState(enabled)
    val select by rememberUpdatedState(connect)
    ExpertFormDialog(onDismissRequest = close, title = { Text(title) }, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (choices.size > 6) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                singleLine = true, label = { Text("Поиск выхода") })
            val bayHeight = (choices.size.coerceIn(2, 6) * 46).dp
            Box(Modifier.fillMaxWidth().height(bayHeight).background(LightGuide.well, RoundedCornerShape(8.dp))
                .onGloballyPositioned { origin = it.positionInRoot() }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.width(64.dp).heightIn(min = 60.dp)
                        .semantics { contentDescription = "Кабель. Перетащите к выходу или нажмите на нужное гнездо." }
                        .pointerInput(Unit) {
                            detectDragGestures(onDragStart = { drag = plug }, onDragCancel = { drag = null },
                                onDragEnd = {
                                    val pointer = drag
                                    drag = null
                                    if (pointer != null) ports.entries.firstOrNull { it.value.contains(pointer) && accept(it.key) }
                                        ?.let { select(it.key) }
                                }) { event, delta -> event.consume(); drag = (drag ?: plug) + delta }
                        }, verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(25.dp).onGloballyPositioned { plug = it.boundsInRoot().center }
                            .border(3.dp, LightGuide.metal, CircleShape).background(LightGuide.panel, CircleShape),
                            contentAlignment = Alignment.Center) {
                            Box(Modifier.size(12.dp).border(2.dp, LightGuide.bevel, CircleShape).background(LightGuide.well, CircleShape))
                        }
                        Text("Кабель", Modifier.padding(top = 4.dp), color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
                    }
                    LazyColumn(Modifier.weight(1f).fillMaxHeight().padding(end = 4.dp)) {
                        if (visible.isEmpty()) item { Text("Ничего не найдено", Modifier.padding(8.dp), color = LightGuide.muted) }
                        items(visible, key = { positions.getValue(it.first) }) { (id, name) ->
                            DisposableEffect(id) { onDispose { ports.remove(id) } }
                            val allowed = enabled(id)
                            val lit = id == selected || (allowed && drag?.let { ports[id]?.contains(it) } == true)
                            Row(Modifier.fillMaxWidth().heightIn(min = 45.dp).onGloballyPositioned {
                                val bounds = it.boundsInRoot()
                                if (ports[id] != bounds) ports[id] = bounds
                            }
                                .selectable(id == selected, enabled = allowed, role = Role.RadioButton) { connect(id) }.padding(vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(14.dp).background(LightGuide.well, CircleShape)
                                    .border(3.dp, if (lit) LightGuide.phosphor else LightGuide.bevel, CircleShape))
                                Text(name, Modifier.padding(start = 9.dp), color = if (allowed) LightGuide.ink else LightGuide.muted,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            HorizontalDivider(color = LightGuide.rim)
                        }
                    }
                }
                Canvas(Modifier.matchParentSize()) {
                    val a = plug - origin
                    val end = drag ?: selected?.let { ports[it] }?.let { Offset(it.left + 7.dp.toPx(), it.center.y) }
                        ?: return@Canvas
                    val b = end - origin
                    val middle = (a.x + b.x) / 2
                    val path = Path().apply { moveTo(a.x, a.y); cubicTo(middle, a.y, middle, b.y, b.x, b.y) }
                    drawPath(path, LightGuide.well, style = Stroke(5.dp.toPx()))
                    drawPath(path, LightGuide.accent, style = Stroke(2.4.dp.toPx()))
                }
            }
        }
    }, confirmButton = { LightGuideKey("Закрыть", close, Modifier.fillMaxWidth()) })
}
