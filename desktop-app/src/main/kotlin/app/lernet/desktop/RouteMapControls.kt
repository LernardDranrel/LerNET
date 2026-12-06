package app.lernet.desktop

import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon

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
    val origin: String,
    val selected: String,
    val dragging: Boolean,
) {
    fun fit(bounds: Rect, viewport: IntSize, density: Float, readable: Boolean): RouteCanvasTransform {
        val width = (viewport.width / density - 32f).coerceAtLeast(1f)
        val hasMiniature = viewport.width > 440 * density && viewport.height > 230 * density
        val height = (viewport.height / density - if (hasMiniature) 100f else 25f).coerceAtLeast(1f)
        val whole = minOf(1.25f, width / bounds.width.coerceAtLeast(1f), height / bounds.height.coerceAtLeast(1f))
        val zoom = if (readable) maxOf(.90f, whole) else whole
        val anchor = cards[selected] ?: cards.getValue(origin)
        fun center(low: Float, high: Float, extent: Float, target: Float): Float {
            val half = extent / (2 * zoom)
            return if (high - low <= 2 * half) (high + low) / 2 else target.coerceIn(low + half, high - half)
        }
        val point = Offset(center(bounds.left, bounds.right, width, anchor.center.x), center(bounds.top, bounds.bottom, height, anchor.center.y))
        val reserve = if (hasMiniature) 38f * density else 4f * density
        return RouteCanvasTransform(zoom, Offset(viewport.width / 2f, viewport.height / 2f - reserve) - point * (zoom * density))
    }
}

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
        Canvas(Modifier.align(Alignment.BottomEnd).padding(8.dp).size(126.dp, 77.dp)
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
internal fun RouteMapToolbar(zoom: Float, onZoom: (Float) -> Unit, onFit: () -> Unit, onArrange: (() -> Unit)?) {
    val border = Color(0xFF658273)
    BoxWithConstraints(Modifier.fillMaxWidth().height(44.dp).background(Color(0xFF25382E)).padding(horizontal = 7.dp)) {
        val compact = maxWidth < 337.dp
        val key = Modifier.size(36.dp)
        Row(Modifier.align(Alignment.CenterStart).clip(RoundedCornerShape(4.dp)).background(Color(0xFF172E24))
            .border(1.dp, border, RoundedCornerShape(4.dp)), verticalAlignment = Alignment.CenterVertically) {
            InstrumentIconKey({ onZoom(1f / 1.2f) }, key) { KeyIcon(KeyGlyph.Remove, description = "Уменьшить масштаб") }
            Text("${(zoom * 100).roundToInt()}%", Modifier.padding(horizontal = 3.dp), color = Color(0xFFDFE5D8), fontSize = 12.sp)
            InstrumentIconKey({ onZoom(1.2f) }, key) { KeyIcon(KeyGlyph.Add, description = "Увеличить масштаб") }
        }
        if (compact) InstrumentIconKey(onFit, Modifier.align(Alignment.Center).size(36.dp).testTag("branch-map-fit")) {
            KeyIcon(KeyGlyph.FitView, description = "Вписать")
        } else InstrumentAuxKey(onFit, Modifier.align(Alignment.Center).testTag("branch-map-fit")) {
            KeyIcon(KeyGlyph.FitView, Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text("Вписать")
        }
        if (onArrange != null) InstrumentAuxKey(onArrange, Modifier.align(Alignment.CenterEnd).testTag("branch-map-arrange")) {
            Text("Уложить")
        }
    }
}
