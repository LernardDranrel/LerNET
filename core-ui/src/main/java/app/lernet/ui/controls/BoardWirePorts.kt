package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

/** Never let the hit slop of the first input cover another input's actual face. */
fun wireDropTarget(cards: Map<String, Rect>, point: Offset, padding: Float): String? {
    fun distance(box: Rect): Float {
        val dx = maxOf(0f, box.left - point.x, point.x - box.right)
        val dy = maxOf(0f, box.top - point.y, point.y - box.bottom)
        return dx * dx + dy * dy
    }
    var key: String? = null
    var best = Float.POSITIVE_INFINITY
    for ((id, box) in cards) {
        val d = distance(box)
        if (d > padding * padding) continue
        if (d < best) {
            key = id
            best = d
        } else if (d == best) {
            key = null
        }
    }
    return key
}

private fun Rect.input(density: Float) = Offset(left + minOf(4f * density, width / 4f), center.y)
private fun Rect.output(density: Float) = Offset(right - minOf(4f * density, width / 4f), center.y)

/** At most one obstacle search per highlighted card. The unlatched tip follows each pointer event. */
internal fun contactTrack(from: Rect, to: Rect, cards: Collection<Rect>, density: Float): List<Offset> {
    val a = from.output(density)
    val b = to.input(density)
    val lead = 12f * density
    val q = Offset(from.right + lead, a.y)
    val r = Offset(to.left - lead, b.y)
    return pcbTrack(PcbLead(from, a, q), PcbLead(to, b, r), lead, cards.map { it.inflate(3f * density) })
}

private fun freeLead(source: Rect, from: Offset, to: Offset, density: Float): List<Offset> {
    val lead = 10f * density
    val x = maxOf(source.right + lead, (from.x + to.x) / 2f)
    val shoulder = Offset(x, from.y)
    if (to.x >= source.left || to.y !in source.top..source.bottom) {
        return listOf(from, shoulder, Offset(x, to.y), to)
    }
    val y = if (to.y < source.center.y) source.top - lead else source.bottom + lead
    return listOf(from, shoulder, Offset(x, y), Offset(to.x, y), to)
}

/** The press, drag preview and release use the very same projected ports on Android and desktop. */
@Composable
fun BoardWirePorts(
    cards: Map<String, Rect>,
    source: String,
    outputLabel: String,
    inputs: Map<String, String>,
    viewport: IntSize,
    onJoin: (String) -> Unit,
) {
    val sourceCard = cards[source] ?: return
    val density = LocalDensity.current.density
    val screen = Rect(0f, 0f, viewport.width.toFloat(), viewport.height.toFloat())
    val from = sourceCard.output(density)
    val targets = remember(cards, inputs, screen) {
        cards.filter { (key, card) ->
            key in inputs && card.overlaps(screen)
        }
    }
    val latestTargets by rememberUpdatedState(targets)
    val commit by rememberUpdatedState(onJoin)
    val pad by rememberUpdatedState(from)
    var armed by remember(source, inputs, viewport) { mutableStateOf(false) }
    var tip by remember(source, inputs, viewport) { mutableStateOf<Offset?>(null) }
    fun hit(p: Offset): String? =
        if (screen.contains(p)) wireDropTarget(latestTargets, p, 9f * density) else null
    fun connect(to: String) {
        armed = false
        tip = null
        commit(to)
    }
    tip?.let { pointer ->
        val target = hit(pointer)
        WirePreview(sourceCard, pointer, target, cards, targets, inputs)
    }
    if (screen.contains(from)) {
        WirePad(
            from, armed, outputLabel, "pcb-wire-source",
            Modifier.pointerInput(source, inputs, viewport, density) {
                detectDragGestures(
                    onDragStart = {
                        armed = true
                        tip = pad
                    },
                    onDragCancel = {
                        tip = null
                        armed = false
                    },
                    onDragEnd = {
                        val target = tip?.let(::hit)
                        tip = null
                        if (target != null) connect(target) else armed = false
                    },
                ) { change, _ ->
                    change.consume()
                    // Recover the original press offset too, including touch slop.
                    val r = 24.dp.toPx()
                    tip = pad - Offset(r, r) + change.position
                }
            }
        ) { armed = !armed }
    }
    if (armed && tip == null) {
        targets.forEach { (key, card) ->
            val at = card.input(density)
            if (screen.contains(at)) WirePad(at, false, inputs.getValue(key), "pcb-wire-target:$key") { connect(key) }
        }
    }
}

private fun DrawScope.drawPort(point: Offset, lit: Boolean, radius: Float) {
    val copper = if (lit) Color(0xFFFFD392) else Color(0xFFC79663)
    if (lit) drawCircle(copper.copy(alpha = .26f), radius + 3.dp.toPx(), point)
    drawCircle(Color(0xFF142C24), radius, point)
    drawCircle(copper, radius, point, style = Stroke(2.dp.toPx()))
    drawCircle(copper, 2.7.dp.toPx(), point)
}

@Composable
private fun WirePad(
    point: Offset,
    lit: Boolean,
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        Modifier.offset {
            val r = 24.dp.toPx()
            IntOffset((point.x - r).roundToInt(), (point.y - r).roundToInt())
        }.size(48.dp).zIndex(3f).then(modifier).clickable(role = Role.Button, onClick = onClick)
            .testTag(tag).semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(20.dp)) { drawPort(center, lit, 8.dp.toPx()) }
    }
}

@Composable
private fun WirePreview(
    sourceCard: Rect,
    pointer: Offset,
    target: String?,
    cards: Map<String, Rect>,
    targets: Map<String, Rect>,
    inputs: Map<String, String>,
) {
    val density = LocalDensity.current.density
    val from = sourceCard.output(density)
    val card = targets[target]
    val path = remember(sourceCard, card, cards, density) {
        card?.let { contactTrack(sourceCard, it, cards.values, density) }
    }
    val cue = if (target == null) {
        Modifier.testTag("pcb-wire-moving")
    } else {
        Modifier.testTag("pcb-wire-preview:$target").semantics { contentDescription = inputs.getValue(target) }
    }
    Canvas(Modifier.fillMaxSize().zIndex(2f).then(cue)) {
        if (card != null) {
            val area = card.inflate(3.dp.toPx())
            val corner = CornerRadius(6.dp.toPx())
            drawRoundRect(Color(0x24FFCC7D), area.topLeft, area.size, corner)
            drawRoundRect(Color(0xFF142C24), area.topLeft, area.size, corner, style = Stroke(4.dp.toPx()))
            drawRoundRect(Color(0xFFFFD392), area.topLeft, area.size, corner, style = Stroke(2.dp.toPx()))
        }
        drawPcbCopper(path ?: freeLead(sourceCard, from, pointer, density), density, lit = true)
        targets.forEach { (key, box) ->
            drawPort(box.input(density), key == target, if (key == target) 11.dp.toPx() else 7.dp.toPx())
        }
    }
}
