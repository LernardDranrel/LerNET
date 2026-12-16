package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Machined surfaces used by the shell, service panels and instruments in the approved atlas. */
val InstrumentShapes = Shapes(
    extraSmall = RoundedCornerShape(3.dp), small = RoundedCornerShape(5.dp),
    medium = RoundedCornerShape(7.dp), large = RoundedCornerShape(9.dp), extraLarge = RoundedCornerShape(11.dp),
)

private val shellMetal = listOf(Color(0xff303b3e), Color(0xff242d30), Color(0xff1e2629))
private val panelMetal = listOf(Color(0xff3d4648), Color(0xff2e3538), Color(0xff252c30))
private val darkGlass = listOf(Color(0xff233a32), Color(0xff1b2f2a), Color(0xff152326))

fun Modifier.instrumentRail(): Modifier = drawWithCache {
    val base = Brush.linearGradient(shellMetal)
    val px = 1.dp.toPx()
    val polish = Brush.verticalGradient(listOf(Color(0x18788277), Color.Transparent, Color(0x3504090b)))
    onDrawBehind {
        drawRect(base)
        drawRect(polish)
        drawLine(Color(0x568f9c91), Offset.Zero, Offset(size.width, 0f), px)
        drawLine(Color(0x9905090b), Offset(0f, size.height), Offset(size.width, size.height), 2 * px)
    }
}

/** One contour for the fill, focus edge and clipping of a library object on either platform. */
fun Modifier.libraryObjectSurface(selected: Boolean, lifted: Boolean = false, target: Boolean = false): Modifier {
    val shape = InstrumentShapes.medium
    return clip(shape).semantics { this.selected = selected }.indexedSelection(selected || lifted, target)
}

/** Etched traces stay on the chassis, anchored to its edges while the instruments scroll. */
fun Modifier.instrumentDesk(): Modifier = drawWithCache {
    val base = Brush.linearGradient(listOf(Color(0xff253234), LightGuide.background, Color(0xff131c1e)))
    val unit = 1.dp.toPx()
    // At phone widths the reading surface has only a narrow margin. Extra copper belongs
    // in the open chassis beside the panel, never behind a heading or a soft key.
    val margin = (size.width - 740.dp.toPx()).coerceAtLeast(0f) / 2f
    val extent = (10.dp.toPx() + margin).coerceAtMost(110.dp.toPx())
    val trace = Path()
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
    val tracks = if (extent >= 32.dp.toPx()) 3 else 2
    bank(false, size.height * .18f, tracks)
    bank(true, size.height * .48f, tracks)
    bank(false, size.height * .82f, 2)
    // A small surface-mount package terminates the lower bus. Keep the centre clear for type.
    val chipWidth = minOf(extent * .4f, 38f * unit)
    val chipHeight = chipWidth * .6f
    val chip = Offset(extent * .69f, size.height * .82f + extent * .27f + 3.5f * unit - chipHeight / 2)
    val hasChip = chipWidth >= 17f * unit && size.height >= 185f * unit
    if (hasChip) {
        repeat(5) { pin ->
            val x = chip.x + chipWidth * (pin + 1) / 6f
            trace.moveTo(x, chip.y - 3f * unit)
            trace.lineTo(x, chip.y)
            trace.moveTo(x, chip.y + chipHeight)
            trace.lineTo(x, chip.y + chipHeight + 3f * unit)
        }
    }
    val copper = Color(0x387d9d89)
    val via = Color(0x5c8ba698)
    // Registration dots give large unoccupied areas a quiet backplane. Keep the paint batch bounded.
    val grid = Path()
    val step = maxOf(22 * unit, size.maxDimension / 90)
    var y = step * .5f
    while (y < size.height) {
        var x = step * .5f
        while (x < size.width) {
            grid.moveTo(x, y)
            grid.lineTo(x + unit, y)
            x += step
        }
        y += step
    }
    val rail = Brush.verticalGradient(listOf(Color(0x8804090a), Color.Transparent), endY = 13 * unit)
    val pen = Stroke(unit)
    onDrawBehind {
        drawRect(base)
        drawPath(grid, Color(0x297a9484), style = pen)
        drawRect(rail)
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
    .border(1.dp, Color(0xff526b65), InstrumentShapes.small)

internal fun Modifier.phosphorDisplay(): Modifier = instrumentGlass().clip(InstrumentShapes.small).drawWithCache {
    val interval = 3.dp.toPx().coerceAtLeast(2f)
    val scanlines = Path()
    for (line in 1 until (size.height / interval).toInt()) {
        val y = line * interval
        scanlines.moveTo(0f, y)
        scanlines.lineTo(size.width, y)
    }
    onDrawBehind { drawPath(scanlines, Color(0x19020D0C), style = Stroke(1f)) }
}

fun Modifier.instrumentPlate(fasteners: Boolean = false): Modifier = drawWithCache {
    val radius = (if (fasteners) 12.dp else 7.dp).toPx()
    val pixel = 1.dp.toPx()
    val base = Brush.linearGradient(panelMetal, Offset.Zero, Offset(size.width, size.height))
    val band = Brush.verticalGradient(listOf(Color(0x1afbf2cd), Color.Transparent, Color(0x20041115)))
    val corner = CornerRadius(radius)
    val inset = pixel / 2f
    val inner = Size((size.width - pixel).coerceAtLeast(0f), (size.height - pixel).coerceAtLeast(0f))
    val flange = 5.dp.toPx()
    val hasFlange = fasteners && size.width >= 110.dp.toPx() && size.height >= 80.dp.toPx()
    val flangeSize = Size((size.width - 2 * flange).coerceAtLeast(0f), (size.height - 2 * flange).coerceAtLeast(0f))
    val screws = if (fasteners && size.width >= 70.dp.toPx() && size.height >= 44.dp.toPx()) {
        val inset = 8.dp.toPx()
        listOf(
            Offset(inset, inset), Offset(size.width - inset, inset),
            Offset(inset, size.height - inset), Offset(size.width - inset, size.height - inset)
        )
    } else {
        emptyList()
    }
    onDrawBehind {
        drawRoundRect(base, cornerRadius = corner)
        drawRoundRect(band, cornerRadius = corner)
        drawLine(
            Color(0x9006090a), Offset(radius, size.height - inset),
            Offset((size.width - radius).coerceAtLeast(radius), size.height - inset), pixel
        )
        drawRoundRect(LightGuide.rim, Offset(inset, inset), inner, CornerRadius((radius - inset).coerceAtLeast(0f)), style = Stroke(pixel))
        if (hasFlange) {
            drawRoundRect(Color(0x485F6156), Offset(flange, flange), flangeSize, CornerRadius(radius - flange), style = Stroke(pixel))
        }
        drawLine(Color(0x279eafb0), Offset(radius, pixel * 2), Offset((size.width - radius).coerceAtLeast(radius), pixel * 2), pixel)
        for (center in screws) {
            val r = 3.9.dp.toPx()
            drawCircle(Color(0xff161b1c), r, center + Offset(0f, pixel))
            drawCircle(Color(0xff75807f), r * .85f, center)
            drawCircle(Color(0xff37494a), r * .73f, center + Offset(pixel * .4f, pixel * .3f))
            drawLine(Color(0xffadc0bb), center + Offset(-r * .34f, r * .26f), center + Offset(r * .34f, -r * .26f), pixel)
        }
    }
}

@Composable
fun InstrumentPlate(modifier: Modifier = Modifier, fasteners: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    CompositionLocalProvider(LocalContentColor provides LightGuide.ink) {
        Column(
            modifier.fillMaxWidth().instrumentPlate(fasteners).padding(if (fasteners) 16.dp else 13.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp), content = content
        )
    }
}

@Composable
fun InstrumentHeading(title: String, parent: String? = null, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val wide = maxWidth >= 460.dp
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (wide) 8.dp else 5.dp)) {
            if (!parent.isNullOrBlank()) Text(parent, color = LightGuide.accent, style = MaterialTheme.typography.labelSmall)
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text(
                    title, Modifier.weight(1f), color = LightGuide.ink, fontWeight = FontWeight.Bold,
                    style = if (wide) {
                        MaterialTheme.typography.headlineMedium.copy(
                            fontSize = 36.sp,
                            lineHeight = 43.sp,
                            letterSpacing = (-1).sp
                        )
                    } else {
                        MaterialTheme.typography.headlineSmall.copy(fontSize = 27.sp, lineHeight = 32.sp, letterSpacing = (-.6).sp)
                    }
                )
                action?.invoke()
            }
            PrintedDivider()
        }
    }
}
