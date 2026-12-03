package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

enum class KeyGlyph { Add, Remove, MoreHorizontal, MoreVertical, FitView, Menu }

/** Marks are centred on the moving cap, independently of the surrounding font and its baseline. */
@Composable
fun KeyIcon(glyph: KeyGlyph, modifier: Modifier = Modifier, description: String? = null, tint: Color = LocalContentColor.current) {
    val accessible = if (description == null) Modifier else Modifier.semantics { contentDescription = description }
    Canvas(modifier.size(18.dp).then(accessible)) {
        val unit = size.minDimension / 18f
        when (glyph) {
            KeyGlyph.Menu -> {
                for (line in -1..1) {
                    val y = center.y + line * 4.5f * unit
                    drawLine(tint, Offset(center.x - 6.5f * unit, y), Offset(center.x + 6.5f * unit, y), 1.8f * unit, StrokeCap.Round)
                }
            }
            KeyGlyph.FitView -> {
                for (x in listOf(-1f, 1f)) for (y in listOf(-1f, 1f)) {
                    val corner = center + Offset(x * 6f, y * 6f) * unit
                    drawLine(tint, corner, corner - Offset(x * 3.5f * unit, 0f), 1.7f * unit, StrokeCap.Round)
                    drawLine(tint, corner, corner - Offset(0f, y * 3.5f * unit), 1.7f * unit, StrokeCap.Round)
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
