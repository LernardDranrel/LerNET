package app.lernet.desktop

import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.PcbBranchKey
import app.lernet.routing.RouteBoardLayout

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

internal data class RouteMapOverview(
    val cards: Map<String, Rect>,
    val edges: List<Pair<String, String>>,
    val selected: String,
    val dragging: Boolean,
    val layout: RouteBoardLayout,
    val branches: List<PcbBranchKey>,
    val initialBranch: String?,
    val probeRun: Int?,
    val probeBranch: String?,
    val onBranch: (String) -> Unit,
)

@Composable
internal fun BoxScope.RouteMapMiniature(
    overview: RouteMapOverview,
    bounds: Rect,
    viewport: IntSize,
    transform: RouteCanvasTransform,
    onNavigate: (Offset) -> Unit,
) {
    val density = LocalDensity.current.density
    val border = Color(0xFF658273)
    val shape = RoundedCornerShape(7.dp)
    if (viewport.width > 440 * density && viewport.height > 230 * density) {
        Canvas(Modifier.align(Alignment.BottomStart).padding(8.dp).size(126.dp, 77.dp)
            .clip(shape).background(Color(0xFF172E24)).border(1.dp, border, shape).padding(5.dp)
            .semantics { contentDescription = "Мини-карта схемы" }
            .pointerInput(bounds, viewport, transform.zoom) {
                detectTapGestures { tap ->
                    val scale = minOf(size.width / bounds.width, size.height / bounds.height)
                    val midpoint = Offset(size.width / 2f, size.height / 2f)
                    onNavigate(bounds.center + (tap - midpoint) / scale)
                }
            }) {
            val scale = minOf(size.width / bounds.width, size.height / bounds.height)
            fun project(at: Offset) = center + (at - bounds.center) * scale
            overview.edges.forEach { (parent, child) ->
                drawLine(border, project(overview.cards.getValue(parent).center), project(overview.cards.getValue(child).center))
            }
            overview.cards.forEach { (key, card) ->
                drawRect(if (key == overview.selected) Color(0xFFEBC786) else Color(0xFF849784),
                    project(card.topLeft), Size(card.width * scale, card.height * scale))
            }
            val factor = transform.zoom * density
            val topLeft = project(-transform.pan / factor)
            val visible = Rect(topLeft, Size(viewport.width / factor * scale, viewport.height / factor * scale))
                .intersect(Rect(Offset.Zero, size))
            if (!visible.isEmpty) {
                drawRect(Color(0xFFB9D2BB).copy(alpha = .12f), visible.topLeft, visible.size)
                drawRect(Color(0xFFDCE9CF), visible.topLeft, visible.size, style = Stroke(1.dp.toPx()))
            }
        }
    }
}

@Composable
internal fun RouteMapToolbar(zoom: Float, onZoom: (Float) -> Unit, onFit: () -> Unit, onArrange: (() -> Unit)?,
    modifier: Modifier = Modifier, toolsOpen: Boolean? = null, closeTools: () -> Unit = {}) {
    var localMenu by remember { mutableStateOf(false) }
    val close = { if (toolsOpen != null) closeTools() else localMenu = false }
    Box(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            InstrumentAuxKey(onFit, Modifier.testTag("branch-map-fit").semantics { contentDescription = "Вся плата" }) {
            KeyIcon(KeyGlyph.FitView, Modifier.size(15.dp))
                Text((zoom * 100).roundToInt().toString() + "%", fontSize = 12.sp)
            }
            if (toolsOpen == null) InstrumentIconKey({ localMenu = true }) {
                KeyIcon(KeyGlyph.MoreHorizontal, description = "Масштаб и положение")
            }
        }
        InstrumentMenu(toolsOpen ?: localMenu, close) {
            InstrumentMenuItem({ Text("Увеличить масштаб") }, { close(); onZoom(1.2f) })
            InstrumentMenuItem({ Text("Уменьшить масштаб") }, { close(); onZoom(1f / 1.2f) })
            if (onArrange != null) InstrumentMenuItem({ Text("Упорядочить платы") }, { close(); onArrange() },
                Modifier.testTag("branch-map-arrange"))
        }
    }
}
