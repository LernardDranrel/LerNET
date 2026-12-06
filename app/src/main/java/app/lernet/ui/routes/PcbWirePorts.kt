package app.lernet.ui.routes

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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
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
import app.lernet.ui.controls.drawPcbCopper
import kotlin.math.roundToInt

/** Source is the selected rule. Tap two pads or draw a lead from the source to a destination. */
@Composable
internal fun PcbWirePorts(
    cards: Map<String, Rect>, selected: String?, viewport: IntSize,
    onJoin: (CanvasLink) -> Unit,
) {
    val source = selected?.takeIf(CanvasIds::isRule) ?: CanvasIds.ROOT
    val sourceCard = cards[source] ?: return
    val density = LocalDensity.current.density
    val screen = Rect(0f, 0f, viewport.width.toFloat(), viewport.height.toFloat())
    val from = Offset(sourceCard.right - 4f * density, sourceCard.center.y)
    if (!screen.contains(from)) return
    val targets = cards.filter { (key, card) ->
        key != source && (CanvasIds.isRule(key) || source != CanvasIds.ROOT && CanvasIds.isPipe(key)) && card.overlaps(screen)
    }
    val latestTargets by rememberUpdatedState(targets)
    val commit by rememberUpdatedState(onJoin)
    val pad by rememberUpdatedState(from)
    var armed by remember(source) { mutableStateOf(false) }
    var tip by remember(source) { mutableStateOf<Offset?>(null) }
    fun connect(to: String) {
        armed = false
        tip = null
        commit(CanvasLink(source, to))
    }
    tip?.let { to ->
        Canvas(Modifier.fillMaxSize()) {
            val middle = (from.x + to.x) / 2f
            drawPcbCopper(listOf(from, Offset(middle, from.y), Offset(middle, to.y), to), density, lit = true)
        }
    }
    WirePad(from, armed, "Выход выбранной платы", "pcb-wire-source",
        Modifier.pointerInput(source) {
            detectDragGestures(
                onDragStart = { armed = true; tip = pad },
                onDragCancel = { tip = null; armed = false },
                onDragEnd = {
                    val drop = tip
                    val target = drop?.let { point -> latestTargets.keys.firstOrNull { latestTargets.getValue(it).inflate(9.dp.toPx()).contains(point) } }
                    tip = null
                    if (target != null) connect(target) else armed = false
                },
            ) { change, movement ->
                change.consume()
                tip = (tip ?: pad) + movement
            }
        }) { armed = !armed }
    if (armed && tip == null) targets.forEach { (key, card) ->
        val at = Offset(card.left + 4f * density, card.center.y)
        if (screen.contains(at)) WirePad(at, false, "Вход платы", "pcb-wire-target:$key") { connect(key) }
    }
}

@Composable
private fun WirePad(
    point: Offset, lit: Boolean, label: String, tag: String, modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    Box(Modifier.offset {
        val r = 22.dp.toPx()
        IntOffset((point.x - r).roundToInt(), (point.y - r).roundToInt())
    }.size(44.dp).then(modifier).clickable(role = Role.Button, onClick = onClick)
        .testTag(tag).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(20.dp)) {
            val margin = size.minDimension / 2f
            val copper = if (lit) Color(0xFFFFD392) else Color(0xFFC79663)
            if (lit) drawCircle(copper.copy(alpha = .26f), margin)
            drawCircle(Color(0xFF142C24), margin - 2.dp.toPx())
            drawCircle(copper, margin - 2.dp.toPx(), style = Stroke(2.dp.toPx()))
            drawCircle(copper, 2.7.dp.toPx())
        }
    }
}
