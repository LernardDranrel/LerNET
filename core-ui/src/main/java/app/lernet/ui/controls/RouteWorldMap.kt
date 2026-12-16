package app.lernet.ui.controls

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.lernet.engine.net.HopNetworkDetails
import app.lernet.ui.routes.RouteMapHop
import kotlin.math.abs
import kotlin.math.roundToInt

private val chartSea = Color(0xff102421)
private val chartGlow = Color(0xffB2E5C9)
private val chartBrass = Color(0xffE9C990)

/** Interactive playback of measured observations. Collection and replay have separate controls. */
@Composable
fun RouteWorldMap(
    hops: List<RouteMapHop>,
    modifier: Modifier = Modifier,
    target: String = "",
    probing: Boolean = false,
    origin: String = "От устройства · ICMP",
    details: Map<Int, HopNetworkDetails> = emptyMap(),
) {
    val reduced = LocalInstrumentMotionReduced.current
    val mapped = remember(hops) { hops.filter { it.position != null } }
    val legs = remember(hops) { mappedLegs(hops) }
    val maximum = mapped.lastIndex.coerceAtLeast(0).toFloat()
    var position by rememberSaveable(target) { mutableFloatStateOf(Float.POSITIVE_INFINITY) }
    var playing by remember(target) { mutableStateOf(false) }
    var userChoice by rememberSaveable(target) { mutableStateOf<Int?>(null) }
    var showObservations by rememberSaveable(target) { mutableStateOf(false) }
    val cursor = position.coerceIn(0f, maximum)
    val reached = mapped.getOrNull(cursor.toInt())
    val active = userChoice?.let { number -> hops.find { it.number == number } }
        ?: if (position.isFinite()) reached else mapped.firstOrNull() ?: hops.firstOrNull()
    // The full path stays visible while inspecting a hop. Its end is not the playback position.
    val playhead = if (position.isFinite()) {
        cursor
    } else {
        val number = active?.number ?: 0
        mapped.indexOfLast { it.number <= number }.coerceAtLeast(0).toFloat()
    }
    val listed = if (showObservations || mapped.isEmpty()) hops else mapped
    val track = rememberLazyListState()
    LaunchedEffect(probing) {
        if (probing) {
            playing = false
            position = Float.POSITIVE_INFINITY
            userChoice = null
        }
    }
    LaunchedEffect(playing, mapped, probing, reduced) {
        if (!playing) return@LaunchedEffect
        if (probing || reduced || mapped.size < 2) {
            playing = false
            position = Float.POSITIVE_INFINITY
            return@LaunchedEffect
        }
        val start = position.coerceIn(0f, maximum)
        val duration = ((maximum - start) * 680f).roundToInt().coerceAtLeast(1)
        animate(start, maximum, animationSpec = tween(duration, easing = LinearEasing)) { current, _ -> position = current }
        playing = false
    }
    LaunchedEffect(active?.number, listed) {
        val index = listed.indexOf(active)
        val layout = track.layoutInfo
        val visible = layout.visibleItemsInfo.any {
            it.index == index && it.offset >= layout.viewportStartOffset && it.offset + it.size <= layout.viewportEndOffset
        }
        if (index >= 0 && !visible) track.scrollToItem(index)
    }
    val choose: (RouteMapHop) -> Unit = { hop ->
        playing = false
        position = Float.POSITIVE_INFINITY
        userChoice = hop.number
    }
    Column(
        modifier.fillMaxWidth().testTag("route_world").instrumentPlate(fasteners = true).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val selected = mapped.indexOf(active).takeIf { it >= 0 }?.plus(1)
        TraceDisplay(target, origin, probing, mapped.size, selected)
        key(target, probing) {
            TraceChart(mapped, legs, cursor, position.isFinite() && cursor < maximum, reached?.number, active, target, choose)
        }
        if (mapped.size > 1) {
            val transport: () -> Unit = {
                if (reduced) {
                    position = maximum
                    userChoice = mapped.last().number
                } else if (playing) {
                    playing = false
                } else {
                    position = if (playhead >= maximum) 0f else playhead
                    userChoice = null
                    playing = true
                }
            }
            TraceTransport(playhead, maximum, probing, playing, reduced, transport, onReset = {
                playing = false
                position = 0f
                userChoice = null
            }, onSeek = {
                playing = false
                position = it
                userChoice = null
            })
        }
        if (mapped.isNotEmpty() && mapped.size < hops.size) {
            InstrumentDisclosure(showObservations, "Все переходы измерения") {
                showObservations = !showObservations
                if (!showObservations && mapped.none { it.number == userChoice }) userChoice = null
            }
        }
        if (listed.isNotEmpty()) {
            LazyRow(
                Modifier.fillMaxWidth().selectableGroup().testTag("trace_hops"), state = track,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(listed, key = { it.number }) { hop -> TraceKey(hop, active == hop) { choose(hop) } }
            }
        }
        TraceDetails(active, mapped.isNotEmpty(), hops.isNotEmpty(), mapped.zipWithNext().any { (a, b) -> b.number != a.number + 1 })
        TraceReferenceReading(active?.number?.let { details[it] })
        if (active != null) TraceSamplesKey(active) { playing = false }
    }
}

@Composable
private fun TraceDisplay(target: String, origin: String, probing: Boolean, count: Int, selected: Int?) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).phosphorDisplay().padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(Modifier.weight(1f)) {
            TraceTarget(target.ifBlank { "Путь до VPN-сервера" }, MaterialTheme.typography.titleSmall, chartGlow)
            Text(
                if (probing) "Измеряем · ICMP" else origin,
                style = MaterialTheme.typography.labelSmall, color = LightGuide.muted, fontFamily = FontFamily.Monospace
            )
        }
        Column {
            Text("НА КАРТЕ", style = MaterialTheme.typography.labelSmall, color = LightGuide.muted, fontFamily = FontFamily.Monospace)
            val step = selected?.toString()?.padStart(2, '0') ?: "—"
            val total = count.toString().padStart(2, '0')
            Text(
                if (count > 0) "$step / $total" else "—", Modifier.testTag("trace_step"), style = MaterialTheme.typography.labelLarge,
                color = chartGlow, fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
private fun TraceChart(
    hops: List<RouteMapHop>,
    legs: List<TraceLeg>,
    cursor: Float,
    inTransit: Boolean,
    reached: Int?,
    active: RouteMapHop?,
    target: String,
    choose: (RouteMapHop) -> Unit,
) {
    val base = instrumentPlate("route-world")
    val fitted = remember(hops) { RouteMapCamera.fit(hops) }
    var adjusted by remember(target) { mutableStateOf<RouteMapCamera?>(null) }
    var chartSize by remember { mutableStateOf(Size.Zero) }
    val camera = adjusted ?: fitted
    val latestCamera by rememberUpdatedState(camera)
    val markers = remember(hops, reached) {
        hops.takeWhile { reached != null && it.number <= reached }.groupBy { requireNotNull(it.position) }
    }
    val latestMarkers by rememberUpdatedState(markers)
    val latestActive by rememberUpdatedState(active)
    val chooseHop by rememberUpdatedState(choose)
    val drag = rememberTransformableState { zoom, pan, _ ->
        if (chartSize.width > 0f && chartSize.height > 0f) {
            val state = latestCamera.zoomBy(zoom)
            adjusted = state.pan(pan, state.project(chartSize).world)
        }
    }
    val meter = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = LightGuide.paperInk)
    val label = active?.takeIf { it.position != null }?.let { meter.measure(it.description(), labelStyle) }
    BoxWithConstraints(
        Modifier.fillMaxWidth().clip(InstrumentShapes.medium)
            .background(chartSea).border(1.dp, LightGuide.rim, InstrumentShapes.medium)
    ) {
        val height = (maxWidth * .66f).coerceIn(156.dp, 385.dp)
        val narrow = maxWidth < 480.dp
        Canvas(
            Modifier.fillMaxWidth().height(height).testTag("route_world_glass")
                .onSizeChanged { chartSize = Size(it.width.toFloat(), it.height.toFloat()) }
                .semantics { contentDescription = "Карта маршрута. Стран с известным положением: ${markers.size}" }
                .transformable(drag, canPan = { pan ->
                    latestCamera.zoom > 1f && (!narrow || abs(pan.x) >= abs(pan.y))
                }, lockRotationOnZoomPan = true)
                .pointerInput(target) {
                    detectTapGestures { point ->
                        val projection = latestCamera.project(Size(size.width.toFloat(), size.height.toFloat()))
                        val nearest = latestMarkers.keys.minByOrNull { (point - projection.pixel(it)).getDistance() }
                            ?: return@detectTapGestures
                        if ((point - projection.pixel(nearest)).getDistance() <= 22.dp.toPx()) {
                            val coincident = latestMarkers.getValue(nearest)
                            chooseHop(coincident[(coincident.indexOf(latestActive) + 1) % coincident.size])
                        }
                    }
                }
        ) {
            val projection = camera.project(size)
            if (projection.world.width <= 0f || projection.world.height <= 0f) return@Canvas
            clipRect {
                drawImage(
                    base, dstOffset = IntOffset(projection.origin.x.roundToInt(), projection.origin.y.roundToInt()),
                    dstSize = IntSize(projection.world.width.roundToInt(), projection.world.height.roundToInt())
                )
                drawRect(Color(0x26143C2B))
                var movingPoint: Offset? = null
                legs.forEach { leg ->
                    val progress = (cursor - leg.step).coerceIn(0f, 1f)
                    val current = inTransit && leg.step == cursor.toInt()
                    if (progress > 0f || current) {
                        val point = drawLeg(leg, projection, progress)
                        if (current) movingPoint = point
                    }
                }
                for (location in markers.keys) {
                    val lit = location == active?.position
                    val point = projection.pixel(location)
                    drawCircle(chartSea, 5.dp.toPx(), point)
                    drawCircle(if (lit) chartBrass else chartGlow, 3.dp.toPx(), point)
                    if (lit) drawCircle(chartBrass, 7.dp.toPx(), point, style = Stroke(1.3.dp.toPx()))
                }
                movingPoint?.let { point ->
                    drawCircle(chartGlow.copy(alpha = .26f), 8.dp.toPx(), point)
                    drawCircle(chartGlow, 3.2.dp.toPx(), point)
                }
                val location = active?.position
                if (location != null && label != null) {
                    val point = projection.pixel(location)
                    val pad = 4.dp.toPx()
                    val end = IntSize(size.width.roundToInt(), size.height.roundToInt())
                    if (point.x in 0f..size.width && point.y in 0f..size.height) {
                        val width = label.size.width + 2 * pad
                        val height = label.size.height + pad
                        val anchor = Offset(
                            (point.x + 8.dp.toPx()).coerceIn(1f, (end.width - width - 1f).coerceAtLeast(1f)),
                            (point.y - height - 4.dp.toPx()).coerceIn(1f, (end.height - height - 1f).coerceAtLeast(1f)),
                        )
                        drawRoundRect(chartBrass, anchor, Size(width, height), CornerRadius(pad))
                        drawText(label, topLeft = anchor + Offset(pad, pad / 2f))
                    }
                }
                drawRect(Brush.radialGradient(listOf(Color.Transparent, Color(0x55203023)), center, size.maxDimension * .68f))
            }
        }
        Text(
            "Natural Earth", color = chartGlow, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
        )
        Row(
            Modifier.align(Alignment.BottomEnd).padding(5.dp).instrumentPlate().padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            TraceChartKey("−", "Отдалить карту", "trace_zoom_out", camera.zoom > 1f) { adjusted = camera.zoomBy(1f / 1.4f) }
            TraceChartKey("+", "Приблизить карту", "trace_zoom_in", camera.zoom < RouteMapCamera.MAX_ZOOM) {
                adjusted = camera.zoomBy(1.4f)
            }
            val world = adjusted?.zoom == 1f
            TraceChartKey(if (world) "Путь" else "Мир", if (world) "Показать весь путь" else "Показать весь мир", "trace_world_fit") {
                adjusted = if (world) null else RouteMapCamera()
            }
        }
    }
}

@Composable
private fun TraceChartKey(legend: String, name: String, tag: String, enabled: Boolean = true, action: () -> Unit) {
    InstrumentAuxKey(
        action,
        Modifier.heightIn(min = 42.dp).widthIn(min = 42.dp).testTag(tag)
            .semantics { contentDescription = name },
        enabled = enabled
    ) { Text(legend) }
}

private fun DrawScope.drawLeg(leg: TraceLeg, projection: RouteMapProjection, progress: Float): Offset {
    val pixels = leg.segments.map { (a, b) -> projection.pixel(a) to projection.pixel(b) }
    val length = pixels.sumOf { (a, b) -> (b - a).getDistance().toDouble() }.toFloat()
    val dashes = if (leg.hasGap) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())) else null
    var distance = length * progress
    for ((a, b) in pixels) {
        val delta = b - a
        val width = delta.getDistance()
        if (width <= 0f) continue
        val flown = distance.coerceAtMost(width)
        val nose = a + delta * (flown / width)
        if (flown > 0f) {
            drawLine(chartGlow.copy(alpha = .17f), a, nose, 5.dp.toPx(), StrokeCap.Round, pathEffect = dashes)
            drawLine(chartBrass, a, nose, 1.5.dp.toPx(), StrokeCap.Round, pathEffect = dashes)
        }
        if (distance <= width) return nose
        distance -= flown
    }
    return pixels.last().second
}

@Composable
private fun TraceTransport(
    cursor: Float,
    maximum: Float,
    probing: Boolean,
    playing: Boolean,
    reduced: Boolean,
    toggle: () -> Unit,
    onReset: () -> Unit,
    onSeek: (Float) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val meter = rememberTextMeasurer()
        val style = MaterialTheme.typography.labelMedium
        val play = "Воспроизвести"
        val command = with(density) { meter.measure(play, style, softWrap = false).size.width.toDp() + 30.dp }
        val stacked = maxWidth < command + 178.dp
        val labelWidth = with(density) { (maxWidth - 47.dp - 28.dp).roundToPx().coerceAtLeast(1) }
        val lines = if (stacked) meter.measure(play, style, constraints = Constraints(maxWidth = labelWidth)).lineCount else 1
        val keys: @Composable RowScope.() -> Unit = {
            val area = if (stacked) Modifier.weight(1f) else Modifier.widthIn(min = command)
            InstrumentCommand(
                toggle, area.heightIn(min = 44.dp).testTag("trace_play"),
                enabled = !probing
            ) {
                val label = when {
                    reduced -> "Весь путь"
                    playing -> "Пауза"
                    else -> play
                }
                Text(label, minLines = lines)
            }
            TraceChartKey("⏮", "К началу записи", "trace_reset", !probing, onReset)
        }
        if (stacked) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp), content = keys
                )
                TraceScrubber(cursor, maximum, !probing, onSeek, Modifier.fillMaxWidth())
            }
        } else {
            Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                keys()
                TraceScrubber(cursor, maximum, !probing, onSeek, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TraceKey(hop: RouteMapHop, selected: Boolean, onSelect: () -> Unit) {
    Box(
        Modifier.sizeIn(minWidth = 45.dp, minHeight = 44.dp).clip(InstrumentShapes.small)
            .background(if (selected) LightGuide.selection else LightGuide.glass).border(1.dp, LightGuide.rim, InstrumentShapes.small)
            .selectable(selected, role = Role.Tab, onClick = onSelect)
            .semantics { contentDescription = "Узел ${hop.number}. ${hop.description()}" }
            .testTag("route_hop_${hop.number}").padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            if (hop.tcpOnly) "TCP" else hop.number.toString().padStart(2, '0'),
            color = if (selected) chartBrass else LightGuide.muted,
            style = MaterialTheme.typography.labelLarge, fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun TraceDetails(hop: RouteMapHop?, mapped: Boolean, hasObservations: Boolean, hasGaps: Boolean) {
    val note = when {
        !hasObservations -> "После проверки здесь появятся переходы."
        !mapped -> "Для этих узлов нет отметок страны. Выберите переход, чтобы увидеть полученные данные."
        hasGaps -> "Метки показывают страну по IP. Пунктир отмечает пропуск между метками."
        else -> "Метки показывают страну по IP."
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (hop != null) {
            Text("Узел ${hop.number} · ${hop.description()}", color = LightGuide.ink, style = MaterialTheme.typography.labelLarge)
            val measured = hop.measurements.firstOrNull()?.firstTime?.replace('.', ',') ?: hop.millis?.toString()
            val address = hop.ip
            val detail = listOfNotNull(address, measured?.let { "$it мс" }).joinToString(" · ")
            if (address != null && ':' in address && address.length > 12) {
                TraceTarget(address, MaterialTheme.typography.bodySmall, LightGuide.phosphor)
                measured?.let { Text("$it мс", color = LightGuide.phosphor, style = MaterialTheme.typography.bodySmall) }
            } else {
                Text(
                    detail.ifBlank { "Адрес узла неизвестен" }, color = LightGuide.phosphor,
                    style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace
                )
            }
        }
        Text(note, color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
    }
}
