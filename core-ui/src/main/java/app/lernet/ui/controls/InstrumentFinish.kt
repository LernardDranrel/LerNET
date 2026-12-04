package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Machined surfaces used by the shell, service panels and instruments in the approved atlas. */
val InstrumentShapes = androidx.compose.material3.Shapes(
    extraSmall = RoundedCornerShape(3.dp), small = RoundedCornerShape(5.dp),
    medium = RoundedCornerShape(7.dp), large = RoundedCornerShape(9.dp), extraLarge = RoundedCornerShape(11.dp),
)

private val shellMetal = listOf(Color(0xff253333), Color(0xff1e2d2e), Color(0xff192728))
private val panelMetal = listOf(Color(0xff303e38), Color(0xff283633), Color(0xff202d2c))
private val darkGlass = listOf(Color(0xff123330), Color(0xff102b2b), Color(0xff0a2325))

fun Modifier.instrumentRail(): Modifier = background(Brush.linearGradient(shellMetal))

/** One contour for the fill, focus edge and clipping of a library object on either platform. */
fun Modifier.libraryObjectSurface(selected: Boolean, lifted: Boolean = false, target: Boolean = false): Modifier {
    val shape = InstrumentShapes.medium
    return clip(shape).indexedSelection(selected || lifted, target)

}

/** Etched traces stay on the chassis, anchored to its edges while the instruments scroll. */
fun Modifier.instrumentDesk(): Modifier = drawWithCache {
    val base = Brush.linearGradient(listOf(Color(0xff203330), LightGuide.background, Color(0xff111c1d)))
    val unit = 1.dp.toPx()
    val extent = minOf(size.width * .15f, 142.dp.toPx())
    val trace = androidx.compose.ui.graphics.Path()
    val vias = mutableListOf<Offset>()
    fun bank(right: Boolean, top: Float, count: Int) {
        fun x(inset: Float) = if (right) size.width - inset else inset
        repeat(count) { i ->
            val bend = extent * (.29f + i * .12f)
            val length = extent * (.72f + i * .12f)
            val y = top + i * 7 * unit
            trace.moveTo(x(0f), y)
            trace.lineTo(x(bend), y)
            trace.lineTo(x(bend + extent * .27f), y + extent * .27f)
            val end = Offset(x(length), y + extent * .27f)
            trace.lineTo(end.x, end.y)
            vias += end
        }
    }
    bank(false, size.height * .18f, 3)
    bank(true, size.height * .48f, 3)
    bank(false, size.height * .82f, 2)
    // A small surface-mount package terminates the lower bus. Keep the centre clear for type.
    val chipWidth = minOf(extent * .4f, 38f * unit)
    val chipHeight = chipWidth * .6f
    val chip = Offset(extent * .69f, size.height * .82f + extent * .27f + 3.5f * unit - chipHeight / 2)
    val hasChip = chipWidth >= 17f * unit && size.height >= 185f * unit
    if (hasChip) {
        repeat(5) { pin ->
            val x = chip.x + chipWidth * (pin + 1) / 6f
            trace.moveTo(x, chip.y - 3f * unit); trace.lineTo(x, chip.y)
            trace.moveTo(x, chip.y + chipHeight); trace.lineTo(x, chip.y + chipHeight + 3f * unit)
        }
    }
    val copper = Color(0x267d9d89)
    val via = Color(0x458ba698)
    val pen = Stroke(unit)
    onDrawBehind {
        drawRect(base)
        drawPath(trace, copper, style = pen)
        vias.forEach { drawCircle(via, 2.3f * unit, it, style = pen) }
        if (hasChip) {
            drawRoundRect(Color(0xff1a2928), chip, Size(chipWidth, chipHeight), CornerRadius(2f * unit))
            drawRoundRect(copper, chip, Size(chipWidth, chipHeight), CornerRadius(2f * unit), style = pen)
            drawCircle(via, 1.25f * unit, chip + Offset(4f * unit, 4f * unit))
        }
    }
}

fun Modifier.instrumentGlass(): Modifier = background(Brush.linearGradient(darkGlass), InstrumentShapes.small)
    .border(1.dp, Color(0xff345352), InstrumentShapes.small)

fun Modifier.instrumentPlate(fasteners: Boolean = false): Modifier = drawWithCache {
    val radius = 7.dp.toPx()
    val pixel = 1.dp.toPx()
    val base = Brush.linearGradient(panelMetal, Offset.Zero, Offset(size.width, size.height))
    val corner = CornerRadius(radius)
    val inset = pixel / 2f
    val inner = Size((size.width - pixel).coerceAtLeast(0f), (size.height - pixel).coerceAtLeast(0f))
    val screws = if (fasteners && size.width >= 70.dp.toPx() && size.height >= 44.dp.toPx()) {
        val inset = 8.dp.toPx()
        listOf(Offset(inset, inset), Offset(size.width - inset, inset),
            Offset(inset, size.height - inset), Offset(size.width - inset, size.height - inset))
    } else emptyList()
    onDrawBehind {
        drawRoundRect(base, cornerRadius = corner)
        drawRoundRect(Color(0xff45564f), Offset(inset, inset), inner, CornerRadius((radius - inset).coerceAtLeast(0f)), style = Stroke(pixel))
        drawLine(Color(0x279eafb0), Offset(radius, pixel * 2), Offset((size.width-radius).coerceAtLeast(radius), pixel * 2), pixel)
        for (center in screws) {
            val r = 2.45.dp.toPx()
            drawCircle(Color(0xff11191b), r, center)
            drawCircle(Color(0xff546364), r * .70f, center)
            drawLine(Color(0xff192222), center + Offset(-r*.45f, r*.28f), center + Offset(r*.45f, -r*.28f), pixel)
        }
    }
}

@Composable
fun InstrumentPlate(modifier: Modifier = Modifier, fasteners: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().instrumentPlate(fasteners).padding(if (fasteners) 16.dp else 13.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp), content = content)
}

@Composable
fun InstrumentHeading(title: String, parent: String? = null, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
      val wide = maxWidth >= 460.dp
      Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (wide) 8.dp else 5.dp)) {
        if (!parent.isNullOrBlank()) Text(parent, color = LightGuide.accent, style = MaterialTheme.typography.labelSmall)
        Text(title, color = LightGuide.ink, fontWeight = FontWeight.SemiBold,
            style = if (wide) MaterialTheme.typography.headlineMedium.copy(fontSize = 27.sp, lineHeight = 33.sp)
                else MaterialTheme.typography.headlineSmall)
        PrintedDivider()
      }
    }
}
