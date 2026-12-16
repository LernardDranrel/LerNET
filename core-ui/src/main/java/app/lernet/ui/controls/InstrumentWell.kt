package app.lernet.ui.controls

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** The lip, glass and index are a single clipped layer. Validation never moves the cursor. */
internal fun Modifier.entryWell(
    enabled: Boolean,
    readOnly: Boolean,
    focused: Boolean,
    error: Boolean,
    fraction: Float?
) = drawWithCache {
    val px = 1.dp.toPx()
    val light = when {
        error -> LightGuide.problem
        focused -> LightGuide.accent
        else -> LightGuide.metal
    }
    val glass = glassColors(enabled, readOnly, error, focused)
    val paint = Brush.verticalGradient(glass)
    val lip = Brush.verticalGradient(listOf(Color(0x9b030707), Color.Transparent), endY = 6 * px)
    val bottom = size.height - 3 * px
    val left = 7 * px
    val right = size.width - left
    val meter = fraction?.takeIf { it.isFinite() && right - left > 40 * px && bottom > 25 * px }?.coerceIn(0f, 1f)
    val scale = if (meter != null) indexMarks(left, right, bottom, px) else null
    onDrawBehind {
        drawRect(paint)
        drawRect(lip)
        if (right > left && bottom > 0) {
            drawLine(Color(0x33557e76), Offset(left, bottom), Offset(right, bottom), px)
            if (meter != null && scale != null) {
                val marker = Offset(left + meter * (right - left), bottom)
                drawPath(scale, Color(0x80779890), style = Stroke(px))
                drawLine(light.copy(alpha = .7f), Offset(left, bottom), marker, px)
                drawCircle(light, 1.55f * px, marker)
            } else if (focused || error) {
                val end = minOf(right, left + 24 * px)
                drawLine(light, Offset(left, bottom), Offset(end, bottom), px)
            }
        }
    }
}

private fun indexMarks(left: Float, right: Float, bottom: Float, px: Float) = Path().apply {
    for (i in 0..10) {
        val x = left + (right - left) * i / 10f
        moveTo(x, bottom)
        lineTo(x, bottom - (if (i % 5 == 0) 3.2f else 1.6f) * px)
    }
}

private fun glassColors(enabled: Boolean, readOnly: Boolean, error: Boolean, focused: Boolean) = when {
    !enabled || readOnly -> listOf(Color(0xff141d20), Color(0xff1d2629), Color(0xff202a2d))
    error -> listOf(Color(0xff22191b), Color(0xff301e20), Color(0xff322728))
    focused -> listOf(Color(0xff0a1c20), Color(0xff10312e), Color(0xff183833))
    else -> listOf(Color(0xff0b1417), Color(0xff102326), Color(0xff16292c))
}
