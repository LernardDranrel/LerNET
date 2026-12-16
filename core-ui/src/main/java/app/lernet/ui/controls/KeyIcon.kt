package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

enum class KeyGlyph {
    Add,
    Remove,
    MoreHorizontal,
    MoreVertical,
    FitView,
    Menu,
    Eject,
    Branch,
    Next,
    Search,
    Locate,
    Signal,
    Deck,
    Pulse,
    Close,
    Filter,
    Undo,
    Redo,
    Copy
}

/** Marks are centred on the moving cap, independently of the surrounding font and its baseline. */
@Composable
fun KeyIcon(glyph: KeyGlyph, modifier: Modifier = Modifier, description: String? = null, tint: Color = LocalContentColor.current) {
    val accessible = if (description == null) Modifier else Modifier.semantics { contentDescription = description }
    Canvas(modifier.size(18.dp).then(accessible)) {
        val unit = size.minDimension / 18f
        when (glyph) {
            KeyGlyph.Copy -> {
                drawRoundRect(
                    tint, center + Offset(-3.2f, -3.4f) * unit, Size(10f * unit, 11f * unit),
                    CornerRadius(1.7f * unit),
                    style = Stroke(1.6f * unit)
                )
                val rear = Path().apply {
                    moveTo(center.x - 6.8f * unit, center.y + 3.7f * unit)
                    lineTo(center.x - 6.8f * unit, center.y - 7.2f * unit)
                    lineTo(center.x + 3.2f * unit, center.y - 7.2f * unit)
                }
                drawPath(
                    rear, tint,
                    style = Stroke(
                        1.6f * unit,
                        cap = StrokeCap.Round, join = StrokeJoin.Round
                    )
                )
            }
            KeyGlyph.Undo, KeyGlyph.Redo -> {
                val sign = if (glyph == KeyGlyph.Undo) 1f else -1f
                fun x(v: Float) = center.x + sign * v * unit
                fun y(v: Float) = center.y + v * unit
                val arc = Path().apply {
                    moveTo(x(6.7f), y(5.2f))
                    cubicTo(x(6.7f), y(-1f), x(3.2f), y(-3f), x(-1f), y(-3f))
                    lineTo(x(-6.5f), y(-3f))
                    moveTo(x(-2.2f), y(-7.1f))
                    lineTo(x(-6.5f), y(-3f))
                    lineTo(x(-2.2f), y(1.1f))
                }
                drawPath(
                    arc, tint,
                    style = Stroke(
                        width = 1.8f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round
                    )
                )
            }
            KeyGlyph.Filter -> {
                for (i in -1..1) {
                    val y = i * 5f * unit
                    val knob = (if (i == 0) 3f else -3f) * unit
                    drawLine(tint, center + Offset(-7f * unit, y), center + Offset(7f * unit, y), 1.4f * unit, StrokeCap.Round)
                    drawCircle(tint, 2.2f * unit, center + Offset(knob, y))
                }
            }
            KeyGlyph.Close -> {
                for (direction in listOf(-1f, 1f)) {
                    val end = Offset(5f * direction, 5f) * unit
                    drawLine(tint, center - end, center + end, 1.8f * unit, StrokeCap.Round)
                }
            }
            KeyGlyph.Deck -> {
                drawRoundRect(
                    tint, center - Offset(7f, 5f) * unit, Size(14f * unit, 10f * unit),
                    CornerRadius(1.7f * unit),
                    style = Stroke(1.4f * unit)
                )
                for (offset in listOf(-3f, 3f)) drawCircle(tint, 1.35f * unit, center + Offset(offset * unit, -.7f * unit))
                drawLine(tint, center + Offset(-3.5f, 2.4f) * unit, center + Offset(3.5f, 2.4f) * unit, 1.2f * unit, StrokeCap.Round)
            }
            KeyGlyph.Pulse -> {
                val pulse = Path().apply {
                    moveTo(center.x - 7f * unit, center.y)
                    lineTo(center.x - 3.5f * unit, center.y)
                    lineTo(center.x - 1f * unit, center.y - 5f * unit)
                    lineTo(center.x + unit, center.y + 4f * unit)
                    lineTo(center.x + 3.2f * unit, center.y)
                    lineTo(center.x + 7f * unit, center.y)
                }
                drawPath(pulse, tint, style = Stroke(1.5f * unit, cap = StrokeCap.Round))
            }
            KeyGlyph.Signal -> {
                for (radius in listOf(3.5f, 6f, 8.5f)) {
                    val pivot = center + Offset(0f, 4f * unit)
                    drawArc(
                        tint, 228f, 84f, false, pivot - Offset(radius * unit, radius * unit),
                        Size(radius * 2 * unit, radius * 2 * unit),
                        style = Stroke(1.35f * unit, cap = StrokeCap.Round)
                    )
                }
                drawCircle(tint, 1.15f * unit, center + Offset(0f, 4f * unit))
            }
            KeyGlyph.Locate -> {
                drawCircle(tint, 5.4f * unit, center, style = Stroke(1.5f * unit))
                drawCircle(tint, 1.65f * unit, center)
                for (i in listOf(-1f, 1f)) {
                    drawLine(
                        tint, center + Offset(0f, i * 5.6f * unit), center + Offset(0f, i * 8f * unit),
                        1.6f * unit, StrokeCap.Round
                    )
                    drawLine(
                        tint, center + Offset(i * 5.6f * unit, 0f), center + Offset(i * 8f * unit, 0f),
                        1.6f * unit, StrokeCap.Round
                    )
                }
            }
            KeyGlyph.Search -> {
                val lens = center - Offset(2f * unit, 2f * unit)
                drawCircle(tint, 4.7f * unit, lens, style = Stroke(1.7f * unit))
                drawLine(
                    tint, lens + Offset(3.5f * unit, 3.5f * unit), center + Offset(6f * unit, 6f * unit),
                    2f * unit, StrokeCap.Round
                )
            }
            KeyGlyph.Next -> {
                val tip = center + Offset(2.5f * unit, 0f)
                drawLine(tint, center + Offset(-2.5f * unit, -4.5f * unit), tip, 2f * unit, StrokeCap.Round)
                drawLine(tint, tip, center + Offset(-2.5f * unit, 4.5f * unit), 2f * unit, StrokeCap.Round)
            }
            KeyGlyph.Branch -> {
                val a = center + Offset(-5.5f * unit, 0f)
                for (dy in listOf(-4.5f, 4.5f)) {
                    val b = center + Offset(5.5f * unit, dy * unit)
                    drawLine(tint, a, Offset(center.x, a.y), 1.6f * unit)
                    drawLine(tint, center, Offset(center.x, b.y), 1.6f * unit)
                    drawLine(tint, Offset(center.x, b.y), b, 1.6f * unit)
                    drawCircle(tint, 2f * unit, b)
                }
                drawCircle(tint, 2f * unit, a)
            }
            KeyGlyph.Eject -> {
                val triangle = Path().apply {
                    moveTo(center.x, center.y - 5.5f * unit)
                    lineTo(center.x + 6f * unit, center.y + unit)
                    lineTo(center.x - 6f * unit, center.y + unit)
                    close()
                }
                drawPath(triangle, tint)
                drawLine(
                    tint, center + Offset(-6f * unit, 4.5f * unit),
                    center + Offset(6f * unit, 4.5f * unit), 2f * unit
                )
            }
            KeyGlyph.Menu -> {
                for (line in -1..1) {
                    val y = center.y + line * 4.5f * unit
                    drawLine(tint, Offset(center.x - 6.5f * unit, y), Offset(center.x + 6.5f * unit, y), 1.8f * unit, StrokeCap.Round)
                }
            }
            KeyGlyph.FitView -> {
                for (x in listOf(-1f, 1f)) {
                    for (y in listOf(-1f, 1f)) {
                        val corner = center + Offset(x * 6f, y * 6f) * unit
                        drawLine(tint, corner, corner - Offset(x * 3.5f * unit, 0f), 1.7f * unit, StrokeCap.Round)
                        drawLine(tint, corner, corner - Offset(0f, y * 3.5f * unit), 1.7f * unit, StrokeCap.Round)
                    }
                }
            }
            KeyGlyph.Add, KeyGlyph.Remove -> {
                val dx = Offset(5.5f * unit, 0f)
                drawLine(tint, center - dx, center + dx, 1.9f * unit, StrokeCap.Round)
                if (glyph == KeyGlyph.Add) {
                    val dy = Offset(0f, dx.x)
                    drawLine(tint, center - dy, center + dy, 1.9f * unit, StrokeCap.Round)
                }
            }
            KeyGlyph.MoreHorizontal, KeyGlyph.MoreVertical -> {
                val gap = 4.8f * unit
                val spacing = if (glyph == KeyGlyph.MoreHorizontal) Offset(gap, 0f) else Offset(0f, gap)
                for (i in -1..1) drawCircle(tint, 1.45f * unit, center + spacing * i.toFloat())
            }
        }
    }
}
