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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Machined surfaces used by the shell, service panels and instruments in the approved atlas. */
val InstrumentShapes = androidx.compose.material3.Shapes(
    extraSmall = RoundedCornerShape(3.dp), small = RoundedCornerShape(5.dp),
    medium = RoundedCornerShape(7.dp), large = RoundedCornerShape(9.dp), extraLarge = RoundedCornerShape(11.dp),
)

private val shellMetal = listOf(Color(0xff293137), Color(0xff20282e), Color(0xff1d252a))
private val panelMetal = listOf(Color(0xff293236), Color(0xff242d31), Color(0xff1c2429))
private val darkGlass = listOf(Color(0xff182b24), Color(0xff14231f), Color(0xff101c19))

fun Modifier.instrumentRail(): Modifier = background(Brush.linearGradient(shellMetal))

fun Modifier.instrumentDesk(): Modifier = background(Brush.linearGradient(listOf(Color(0xff1d282d), LightGuide.background, Color(0xff10161a))))

fun Modifier.instrumentGlass(): Modifier = background(Brush.linearGradient(darkGlass), InstrumentShapes.small)
    .border(1.dp, Color(0xff44524b), InstrumentShapes.small)

fun Modifier.instrumentPlate(fasteners: Boolean = false): Modifier = drawWithCache {
    val radius = 8.dp.toPx()
    val pixel = 1.dp.toPx()
    val base = Brush.linearGradient(panelMetal, Offset.Zero, Offset(size.width, size.height))
    val corner = CornerRadius(radius)
    val inner = Size((size.width - pixel * 2).coerceAtLeast(0f), (size.height - pixel * 2).coerceAtLeast(0f))
    val screws = if (fasteners && size.width >= 70.dp.toPx() && size.height >= 44.dp.toPx()) {
        val inset = 8.dp.toPx()
        listOf(Offset(inset, inset), Offset(size.width - inset, inset),
            Offset(inset, size.height - inset), Offset(size.width - inset, size.height - inset))
    } else emptyList()
    onDrawBehind {
        drawRoundRect(base, cornerRadius = corner)
        drawRoundRect(Color(0xff49575a), Offset(pixel, pixel), inner, corner, style = Stroke(pixel))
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
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (!parent.isNullOrBlank()) Text(parent, color = LightGuide.accent, style = MaterialTheme.typography.labelSmall)
        Text(title, color = LightGuide.ink, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(LightGuide.outlineMuted))
    }
}
