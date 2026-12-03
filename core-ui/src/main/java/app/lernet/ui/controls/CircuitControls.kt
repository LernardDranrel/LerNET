package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Four pairs of metal contacts stay visible even when the circuit is idle. */
fun Modifier.chipHousing(selected: Boolean = false, glyph: BranchGlyph? = null): Modifier = drawWithCache {
    val pin = 4.dp.toPx()
    val corners = CornerRadius(4.dp.toPx())
    val body = Size((size.width - 2*pin).coerceAtLeast(0f), size.height)
    val coat = Brush.verticalGradient(listOf(if (selected) LightGuide.selection else Color(0xff293e3b), Color(0xff192e31)))
    onDrawBehind {
        repeat(4) { index ->
            val y = size.height * (index + 1) / 5 - pin / 3
            drawRect(Color(0xffc2aa79), Offset(0f, y), Size(size.width, pin * .6f))
        }
        drawRoundRect(coat, Offset(pin, 0f), body, corners)
        if (glyph!=null) {
            val x=size.width-3*pin
            val y=2.3f*pin
            drawLine(glyph.signal.copy(alpha=.65f),Offset(3*pin,size.height-1.6f*pin),Offset(size.width-3*pin,size.height-1.6f*pin),.8f*pin/3)
            when(glyph) {
                BranchGlyph.BLOCK -> { drawRoundRect(glyph.signal,Offset(x-pin,y-pin*.7f),Size(2*pin,1.4f*pin),CornerRadius(pin*.22f))
                    drawLine(LightGuide.well,Offset(x-pin*.53f,y),Offset(x+pin*.53f,y),.25f*pin) }
                BranchGlyph.BRANCH -> { val diamond=androidx.compose.ui.graphics.Path().apply { moveTo(x,y-pin);lineTo(x+pin,y);lineTo(x,y+pin);lineTo(x-pin,y);close() };drawPath(diamond,glyph.signal,style=Stroke(.27f*pin)) }
                else -> { drawCircle(glyph.signal,pin,Offset(x,y));drawCircle(LightGuide.well,pin*.5f,Offset(x,y)) }
            }
        } else drawCircle(Color(0xffbea678),1.6f*pin/3,Offset(body.width-pin,2.1f*pin))
        drawRoundRect(if (selected) LightGuide.accent else Color(0xff667365), Offset(pin, 0f), body, corners,
            style = Stroke(1.dp.toPx()))
    }
}

@Composable
fun PriorityArrows(canRaise: Boolean, canLower: Boolean, raise: () -> Unit, lower: () -> Unit) {
    Row(Modifier.background(LightGuide.well, InstrumentShapes.small).border(1.dp, LightGuide.rim, InstrumentShapes.small),
        verticalAlignment = Alignment.CenterVertically) {
        listOf(Triple(true, canRaise, raise), Triple(false, canLower, lower)).forEach { (up, enabled, action) ->
            val label = if (up) "Выше" else "Ниже"
            Box(Modifier.size(38.dp, 44.dp).clickable(enabled = enabled, role = Role.Button, onClick = action)
                .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(15.dp)) {
                    val w = size.width
                    fun y(t: Float) = if (up) t*w else (1f-t)*w
                    val arrow = Path().apply {
                        moveTo(w*.50f, y(.03f)); lineTo(w*.96f, y(.49f)); lineTo(w*.66f, y(.49f))
                        lineTo(w*.66f, y(.90f)); lineTo(w*.34f, y(.90f)); lineTo(w*.34f, y(.49f))
                        lineTo(w*.04f, y(.49f)); close()
                    }
                    drawPath(arrow, if (enabled) LightGuide.phosphor else Color(0xff435049))
                }
            }
        }
    }
}
