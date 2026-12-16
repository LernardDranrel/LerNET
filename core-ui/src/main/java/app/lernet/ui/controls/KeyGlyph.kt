package app.lernet.ui.controls

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

/** Each cap draws its mark on the same 18-unit grid. */
enum class KeyGlyph(internal val draw: DrawScope.(Color, Float) -> Unit) {
    Add({ tint, unit -> drawAddOrRemoveGlyph(tint, unit, add = true) }),
    Remove({ tint, unit -> drawAddOrRemoveGlyph(tint, unit, add = false) }),
    MoreHorizontal({ tint, unit -> drawMoreGlyph(tint, unit, horizontal = true) }),
    MoreVertical({ tint, unit -> drawMoreGlyph(tint, unit, horizontal = false) }),
    FitView({ tint, unit -> drawFitViewGlyph(tint, unit) }),
    Menu({ tint, unit -> drawMenuGlyph(tint, unit) }),
    Eject({ tint, unit -> drawEjectGlyph(tint, unit) }),
    Branch({ tint, unit -> drawBranchGlyph(tint, unit) }),
    Next({ tint, unit -> drawNextGlyph(tint, unit) }),
    Search({ tint, unit -> drawSearchGlyph(tint, unit) }),
    Locate({ tint, unit -> drawLocateGlyph(tint, unit) }),
    Signal({ tint, unit -> drawSignalGlyph(tint, unit) }),
    Deck({ tint, unit -> drawDeckGlyph(tint, unit) }),
    Pulse({ tint, unit -> drawPulseGlyph(tint, unit) }),
    Close({ tint, unit -> drawCloseGlyph(tint, unit) }),
    Filter({ tint, unit -> drawFilterGlyph(tint, unit) }),
    Undo({ tint, unit -> drawUndoOrRedoGlyph(tint, unit, undo = true) }),
    Redo({ tint, unit -> drawUndoOrRedoGlyph(tint, unit, undo = false) }),
    Copy({ tint, unit -> drawCopyGlyph(tint, unit) }),
}

private fun DrawScope.drawCopyGlyph(tint: Color, unit: Float) {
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

private fun DrawScope.drawUndoOrRedoGlyph(tint: Color, unit: Float, undo: Boolean) {
    val sign = if (undo) 1f else -1f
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

private fun DrawScope.drawFilterGlyph(tint: Color, unit: Float) {
    for (i in -1..1) {
        val y = i * 5f * unit
        val knob = (if (i == 0) 3f else -3f) * unit
        drawLine(tint, center + Offset(-7f * unit, y), center + Offset(7f * unit, y), 1.4f * unit, StrokeCap.Round)
        drawCircle(tint, 2.2f * unit, center + Offset(knob, y))
    }
}

private fun DrawScope.drawCloseGlyph(tint: Color, unit: Float) {
    for (direction in listOf(-1f, 1f)) {
        val end = Offset(5f * direction, 5f) * unit
        drawLine(tint, center - end, center + end, 1.8f * unit, StrokeCap.Round)
    }
}

private fun DrawScope.drawDeckGlyph(tint: Color, unit: Float) {
    drawRoundRect(
        tint, center - Offset(7f, 5f) * unit, Size(14f * unit, 10f * unit),
        CornerRadius(1.7f * unit),
        style = Stroke(1.4f * unit)
    )
    for (offset in listOf(-3f, 3f)) drawCircle(tint, 1.35f * unit, center + Offset(offset * unit, -.7f * unit))
    drawLine(tint, center + Offset(-3.5f, 2.4f) * unit, center + Offset(3.5f, 2.4f) * unit, 1.2f * unit, StrokeCap.Round)
}

private fun DrawScope.drawPulseGlyph(tint: Color, unit: Float) {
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

private fun DrawScope.drawSignalGlyph(tint: Color, unit: Float) {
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

private fun DrawScope.drawLocateGlyph(tint: Color, unit: Float) {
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

private fun DrawScope.drawSearchGlyph(tint: Color, unit: Float) {
    val lens = center - Offset(2f * unit, 2f * unit)
    drawCircle(tint, 4.7f * unit, lens, style = Stroke(1.7f * unit))
    drawLine(
        tint, lens + Offset(3.5f * unit, 3.5f * unit), center + Offset(6f * unit, 6f * unit),
        2f * unit, StrokeCap.Round
    )
}

private fun DrawScope.drawNextGlyph(tint: Color, unit: Float) {
    val tip = center + Offset(2.5f * unit, 0f)
    drawLine(tint, center + Offset(-2.5f * unit, -4.5f * unit), tip, 2f * unit, StrokeCap.Round)
    drawLine(tint, tip, center + Offset(-2.5f * unit, 4.5f * unit), 2f * unit, StrokeCap.Round)
}

private fun DrawScope.drawBranchGlyph(tint: Color, unit: Float) {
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

private fun DrawScope.drawEjectGlyph(tint: Color, unit: Float) {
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

private fun DrawScope.drawMenuGlyph(tint: Color, unit: Float) {
    for (line in -1..1) {
        val y = center.y + line * 4.5f * unit
        drawLine(tint, Offset(center.x - 6.5f * unit, y), Offset(center.x + 6.5f * unit, y), 1.8f * unit, StrokeCap.Round)
    }
}

private fun DrawScope.drawFitViewGlyph(tint: Color, unit: Float) {
    for (x in listOf(-1f, 1f)) {
        for (y in listOf(-1f, 1f)) {
            val corner = center + Offset(x * 6f, y * 6f) * unit
            drawLine(tint, corner, corner - Offset(x * 3.5f * unit, 0f), 1.7f * unit, StrokeCap.Round)
            drawLine(tint, corner, corner - Offset(0f, y * 3.5f * unit), 1.7f * unit, StrokeCap.Round)
        }
    }
}

private fun DrawScope.drawAddOrRemoveGlyph(tint: Color, unit: Float, add: Boolean) {
    val dx = Offset(5.5f * unit, 0f)
    drawLine(tint, center - dx, center + dx, 1.9f * unit, StrokeCap.Round)
    if (add) {
        val dy = Offset(0f, dx.x)
        drawLine(tint, center - dy, center + dy, 1.9f * unit, StrokeCap.Round)
    }
}

private fun DrawScope.drawMoreGlyph(tint: Color, unit: Float, horizontal: Boolean) {
    val gap = 4.8f * unit
    val spacing = if (horizontal) Offset(gap, 0f) else Offset(0f, gap)
    for (i in -1..1) drawCircle(tint, 1.45f * unit, center + spacing * i.toFloat())
}
