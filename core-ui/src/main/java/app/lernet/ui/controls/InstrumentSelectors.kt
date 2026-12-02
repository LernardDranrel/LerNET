package app.lernet.ui.controls

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
fun InstrumentSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier,
    enabled: Boolean = true) {
    val source = remember { MutableInteractionSource() }
    val focus by source.collectIsFocusedAsState()
    val position by animateFloatAsState(if (checked) 1f else 0f, tween(if (LocalInstrumentMotionReduced.current) 0 else 145), label = "rocker")
    val touch = if (onCheckedChange == null) Modifier else Modifier.defaultMinSize(minHeight = 44.dp)
        .toggleable(checked, source, null, enabled, Role.Switch, onCheckedChange)
    Box(modifier.then(touch), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(46.dp, 25.dp)) {
            val w = size.width
            val h = size.height
            val r = CornerRadius(4.dp.toPx())
            drawRoundRect(Brush.verticalGradient(listOf(Color(0xff081013), Color(0xff425153))), cornerRadius = r)
            drawRoundRect(if (focus) LightGuide.accent else LightGuide.bevel, cornerRadius = r, style = Stroke(1.dp.toPx()))
            val thumb = Size(w * .47f, h * .74f)
            val corner = Offset(w * .065f + position * w * .40f, h * .12f)
            val led = if (checked && enabled) LightGuide.success else Color(0xff596963)
            drawLine(led, Offset(w*.17f, h*.39f), Offset(w*.17f, h*.61f), 1.6.dp.toPx(), StrokeCap.Round)
            drawCircle(Color(0xff7c8b86), h*.12f, Offset(w*.83f,h*.5f), style=Stroke(1.dp.toPx()))
            drawRoundRect(Brush.verticalGradient(listOf(Color(0xffc7ccc0),Color(0xff87988c),Color(0xff57675f))),
                corner, thumb, CornerRadius(3.dp.toPx()))
            drawRoundRect(Color(0xffcbd3c7),corner,thumb,CornerRadius(3.dp.toPx()),style=Stroke(.7.dp.toPx()))
            for (i in 1..3) {
                val x = corner.x + thumb.width*(.30f+i*.095f)
                drawLine(Color(0xff48594f),Offset(x,h*.32f),Offset(x,h*.66f),1.dp.toPx())
            }
        }
    }
}

@Composable
fun InstrumentCheck(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val source = remember { MutableInteractionSource() }
    val touch = if (onCheckedChange == null) Modifier else Modifier.defaultMinSize(minWidth = 38.dp, minHeight = 42.dp)
        .toggleable(checked, source, null, enabled, Role.Checkbox, onCheckedChange)
    ContactLamp(checked, enabled, source, modifier.then(touch), round = false)
}

@Composable
fun InstrumentRadio(selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val source = remember { MutableInteractionSource() }
    val touch = if (onClick == null) Modifier else Modifier.defaultMinSize(minWidth = 38.dp, minHeight = 42.dp)
        .selectable(selected, source, null, enabled, Role.RadioButton, onClick)
    ContactLamp(selected, enabled, source, modifier.then(touch), round = true)
}

@Composable
private fun ContactLamp(lit: Boolean, enabled: Boolean, source: MutableInteractionSource, modifier: Modifier, round: Boolean) {
    val focus by source.collectIsFocusedAsState()
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(if (round) 19.dp else 21.dp)) {
            val r = CornerRadius(if (round) size.width/2 else 4.dp.toPx())
            drawRoundRect(Brush.linearGradient(listOf(LightGuide.bevel, LightGuide.well)),cornerRadius=r)
            drawRoundRect(if (focus) LightGuide.accent else LightGuide.rim,cornerRadius=r,style=Stroke(1.dp.toPx()))
            if (round) {
                drawCircle(LightGuide.well, size.width*.32f)
                drawCircle(if (lit && enabled) LightGuide.phosphor else Color(0xff586b60), size.width*.22f)
            } else {
                val inset = size.width*.17f
                drawRoundRect(LightGuide.glass,Offset(inset,inset),Size(size.width-2*inset,size.height-2*inset),CornerRadius(2.dp.toPx()))
                if (lit) {
                    val ink=if (enabled) LightGuide.phosphor else LightGuide.muted
                    val middle = Offset(size.width*.43f,size.height*.68f)
                    drawLine(ink, Offset(size.width*.26f,size.height*.5f),middle,2.dp.toPx(),StrokeCap.Round)
                    drawLine(ink,middle,Offset(size.width*.76f,size.height*.31f),2.dp.toPx(),StrokeCap.Round)
                }
            }
        }
    }
}
