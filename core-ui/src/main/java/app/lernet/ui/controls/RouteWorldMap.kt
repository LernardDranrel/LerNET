package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.lernet.ui.routes.MapPosition
import app.lernet.ui.routes.RouteMapHop
import app.lernet.ui.routes.mapSegments
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun RouteWorldMap(hops: List<RouteMapHop>, modifier: Modifier = Modifier) {
    if (hops.isEmpty()) return
    val base = instrumentPlate("route-world")
    val groups = remember(hops) { hops.filter { it.position != null }.groupBy { requireNotNull(it.position) } }
    val lines = remember(hops) {
        hops.zipWithNext().filter { (a, b) -> b.number == a.number + 1 }.flatMap { (a, b) ->
            val start = a.position
            val end = b.position
            if (start == null || end == null || start == end) emptyList() else mapSegments(start, end)
        }
    }
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    val active = hops.firstOrNull { it.number == selected } ?: hops.firstOrNull { it.position != null } ?: hops.first()
    val meter = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = LightGuide.paperInk)
    val label = meter.measure("№ ${active.number}", labelStyle)
    val track = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val latestActive by rememberUpdatedState(active)
    Column(modifier.fillMaxWidth().testTag("route_world").clip(RoundedCornerShape(8.dp))
        .background(LightGuide.well).border(1.dp, LightGuide.rim, RoundedCornerShape(8.dp))) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(2f).testTag("route_world_glass")
            .semantics { contentDescription = "Карта маршрута. Стран с известным положением: ${groups.size}" }
            .pointerInput(groups, hops) {
                detectTapGestures { point ->
                    fun distance(pos: MapPosition) = (point - Offset(pos.x * size.width, pos.y * size.height)).getDistance()
                    val nearest = groups.keys.minByOrNull(::distance) ?: return@detectTapGestures
                    if (distance(nearest) > 22.dp.toPx()) return@detectTapGestures
                    val members = groups.getValue(nearest)
                    val chosen = members[(members.indexOf(latestActive) + 1) % members.size]
                    selected = chosen.number
                    scope.launch { track.scrollToItem(hops.indexOf(chosen)) }
                }
            }) {
            drawImage(base, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
            fun MapPosition.pixel() = Offset(x * size.width, y * size.height)
            for ((a, b) in lines) {
                val start = a.pixel()
                val delta = b.pixel() - start
                drawLine(LightGuide.accent, start, b.pixel(), 1.6.dp.toPx(), StrokeCap.Round)
                if (delta.getDistance() > 19.dp.toPx()) {
                    val nose = start + delta * .56f
                    val direction = delta / delta.getDistance()
                    val tail = nose - direction * 5.dp.toPx()
                    val wing = Offset(-direction.y, direction.x) * 2.8.dp.toPx()
                    drawLine(LightGuide.phosphor, nose, tail + wing, 1.5.dp.toPx(), StrokeCap.Round)
                    drawLine(LightGuide.phosphor, nose, tail - wing, 1.5.dp.toPx(), StrokeCap.Round)
                }
            }
            for (p in groups.keys) {
                val lit = p == active.position
                drawCircle(LightGuide.well, 4.5.dp.toPx(), p.pixel())
                drawCircle(if (lit) LightGuide.paper else LightGuide.phosphor, 2.8.dp.toPx(), p.pixel())
                if (lit) drawCircle(LightGuide.paper, 6.5.dp.toPx(), p.pixel(), style = Stroke(1.3.dp.toPx()))
            }
            active.position?.let { position ->
                val pad = 3.dp.toPx()
                val plaque = Size(label.size.width + 2 * pad, label.size.height + pad)
                val dot = position.pixel()
                val x = (dot.x + 8.dp.toPx()).coerceIn(0f,(size.width - plaque.width).coerceAtLeast(0f))
                val y = (dot.y - plaque.height - 3.dp.toPx()).coerceIn(0f,(size.height - plaque.height).coerceAtLeast(0f))
                drawRoundRect(LightGuide.paper, Offset(x,y), plaque, CornerRadius(pad))
                drawText(label, topLeft = Offset(x + pad,y + pad/2))
            }
        }
        LazyRow(Modifier.fillMaxWidth(), state = track, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            items(hops, key = { it.number }) { hop ->
                val chosen = hop.number == active.number
                Box(Modifier.sizeIn(minWidth = 44.dp, minHeight = 42.dp).clip(RoundedCornerShape(4.dp))
                    .background(if (chosen) LightGuide.selection else LightGuide.glass)
                    .selectable(chosen, role = Role.Tab) { selected = hop.number }
                    .semantics { contentDescription = "Узел ${hop.number}. ${hop.description()}" }
                    .testTag("route_hop_${hop.number}").padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                    Text(if (hop.tcpOnly) "TCP" else hop.number.toString(), color = if (chosen) LightGuide.paper else LightGuide.muted,
                        style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(start = 11.dp, end = 11.dp, top = 2.dp, bottom = 9.dp)) {
            Text("Узел ${active.number} · ${active.description()}", color = LightGuide.ink, style = MaterialTheme.typography.labelLarge)
            val detail = listOfNotNull(active.ip, active.millis?.let { "$it мс" }).joinToString(" · ")
            Text(detail.ifBlank { "Адрес узла неизвестен" }, color = LightGuide.phosphor, style = MaterialTheme.typography.bodySmall)
            Text(if (groups.isEmpty()) "Для этих узлов страна не определена." else "Метки показывают страну по IP. Пропуски в маршруте разрывают линию.",
                color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
        }
    }
}
