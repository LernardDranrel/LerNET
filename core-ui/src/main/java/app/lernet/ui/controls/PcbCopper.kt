package app.lernet.ui.controls

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

private fun DrawScope.pcbVia(at: Offset, radius: Float, ink: Color, line: Float) {
    drawCircle(pcbLacquer, radius, at)
    drawCircle(ink, radius, at, style = Stroke(line))
}

/** Plate decoration uses the same world coordinates as the modules and copper. */
fun DrawScope.drawRoutePcb(plate: Rect, unit: Float) {
    drawRect(
        Brush.radialGradient(
            listOf(Color(0xFF243D30), Color(0xFF102119)), center,
            max(size.width, size.height).coerceAtLeast(1f) * .75f
        )
    )
    if (plate.width < 10f || plate.height < 10f) return
    val p = unit.coerceAtLeast(.05f)
    val rounded = CornerRadius(21f * p)
    val area = Size(plate.width, plate.height)
    drawRoundRect(Color(0xFF080C08), plate.topLeft + Offset(0f, 8f * p), area, rounded)
    drawRoundRect(
        Brush.linearGradient(
            0f to Color(0xFF426049), .42f to Color(0xFF294C39), 1f to Color(0xFF193D2D),
            start = plate.topLeft, end = plate.bottomRight
        ),
        plate.topLeft, area, rounded
    )
    drawRoundRect(Color(0xFF10231A), plate.topLeft, area, rounded, style = Stroke(7f * p))
    drawRoundRect(Color(0x6BBD9861), plate.topLeft, area, rounded, style = Stroke(2.4f * p))
    val inner = plate.deflate(9f * p)
    if (inner.width >= 1f && inner.height >= 1f) {
        drawRoundRect(
            Color(0x5C8E9760), inner.topLeft,
            Size(inner.width, inner.height), CornerRadius(12f * p), style = Stroke(p)
        )
    }
    val step = max(6f, 14f * p)
    val base = plate.topLeft + Offset(13f * p, 13f * p)
    var x = base.x + ceil(max(0f, -base.x) / step) * step
    while (x < min(size.width, plate.right - 13f * p)) {
        var y = base.y + ceil(max(0f, -base.y) / step) * step
        while (y < min(size.height, plate.bottom - 13f * p)) {
            drawRect(Color(0x7AA8C8A4), Offset(x, y), Size(p, p))
            y += step
        }
        x += step
    }
    for (cx in listOf(plate.left + 19f * p, plate.right - 19f * p)) {
        for (cy in listOf(plate.top + 19f * p, plate.bottom - 19f * p)) {
            val at = Offset(cx, cy)
            pcbVia(at, 7.8f * p, pcbScrews, 1.1f * p)
            drawCircle(
                Brush.linearGradient(
                    listOf(Color(0xFFD7CDB5), Color(0xFF586B58)),
                    at - Offset(4f, 4f) * p, at + Offset(4f, 4f) * p
                ),
                5.2f * p, at
            )
            drawLine(Color(0xFF29392C), at - Offset(3.7f, 1.6f) * p, at + Offset(3.7f, 1.6f) * p, 1.25f * p)
        }
    }
    for (i in 0..6) {
        val notch = i * 5.5f
        val upper = plate.topRight + Offset(-30f - notch, 40f) * p
        val lower = plate.bottomLeft + Offset(35f + notch, -27f) * p
        val topPath = listOf(
            upper, upper + Offset(-43f, 0f) * p, upper + Offset(-43f, 19f + notch) * p,
            upper + Offset(-100f, 19f + notch) * p
        )
        val lowerPath = listOf(lower, lower + Offset(0f, -19f - notch) * p, lower + Offset(66f, -19f - notch) * p)
        for (points in listOf(topPath, lowerPath)) {
            drawPath(pcbPath(points), Color(0x66D89D60), style = Stroke(1.6f * p))
            pcbVia(points.last(), 2.1f * p, Color(0x90D1A96B), p)
        }
    }
}

private fun pcbPath(points: List<Offset>): Path = Path().apply {
    if (points.isEmpty()) return@apply
    moveTo(points.first().x, points.first().y)
    points.drop(1).forEach { lineTo(it.x, it.y) }
}

fun pcbPointAt(points: List<Offset>, progress: Float): Offset? {
    val lengths = points.zipWithNext { a, b -> (a - b).getDistance() }
    var left = lengths.sum() * progress.coerceIn(0f, 1f)
    for (i in lengths.indices) {
        val length = lengths[i]
        if (left <= length && length > 0f) return points[i] + (points[i + 1] - points[i]) * (left / length)
        left -= length
    }
    return points.lastOrNull()
}

fun DrawScope.drawPcbPulse(path: List<Offset>, unit: Float, progress: Float) {
    val at = pcbPointAt(path, progress) ?: return
    val radius = max(4f * unit, 2.8f)
    val glow = Color(0xFFFFC371)
    drawCircle(Brush.radialGradient(listOf(glow, glow.copy(alpha = 0f)), at, radius * 2.8f), radius * 2.8f, at)
    drawCircle(Color(0xFFFFEDB9), radius, at)
}

fun DrawScope.drawPcbCopper(points: List<Offset>, unit: Float, lit: Boolean, tentative: Boolean = false) {
    if (points.size < 2) return
    val p = unit.coerceAtLeast(.07f)
    val path = pcbPath(points)
    val dash = if (tentative && lit) PathEffect.dashPathEffect(floatArrayOf(8f * p, 5f * p)) else null
    fun ink(color: Color, width: Float, pattern: PathEffect? = null) = drawPath(
        path, color,
        style = Stroke(width * p, cap = StrokeCap.Butt, join = StrokeJoin.Miter, pathEffect = pattern)
    )
    if (lit) {
        ink(Color(0xED352F20), 7.4f)
        ink(Color(0x95F8B86D), 5f)
        ink(Color(0xFCFFD392), 2.6f, dash)
        ink(Color(0xD6FFECB7), .90f, dash)
    } else {
        ink(Color(0xDE192A1C), 6f)
        ink(Color(0xC7A97149), 3.65f)
        ink(Color(0xB0D9AA70), 1.1f)
    }
    for (end in listOf(points.first(), points.last())) {
        pcbVia(end, (if (lit) 3.7f else 3f) * p, if (lit) Color(0xFFFDDC9B) else Color(0xACC59255), 1.1f * p)
    }
}
