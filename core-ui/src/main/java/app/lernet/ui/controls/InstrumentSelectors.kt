package app.lernet.ui.controls

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private val switchTravelEasing = CubicBezierEasing(.21f, .76f, .26f, 1f)

@Composable
fun InstrumentSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier,
    enabled: Boolean = true) {
    val source = remember { MutableInteractionSource() }
    val touch = if (onCheckedChange == null) Modifier else Modifier.sizeIn(minHeight = 44.dp)
        .toggleable(checked, source, null, enabled, Role.Switch, onCheckedChange)
    Box(modifier.then(touch), contentAlignment = Alignment.Center) {
        SwitchPlate(checked, enabled, source)
    }
}

@Composable
internal fun SettingsSwitchRow(label: String, checked: Boolean, change: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    Row(modifier.fillMaxWidth().heightIn(min = 44.dp).toggleable(checked, source, null, true, Role.Switch, change),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SwitchPlate(checked, true, source)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SwitchPlate(checked: Boolean, enabled: Boolean, source: MutableInteractionSource) {
    val hasFocus by source.collectIsFocusedAsState()
    val focused = hasFocus && androidx.compose.ui.platform.LocalInputModeManager.current.inputMode == androidx.compose.ui.input.InputMode.Keyboard
    val position by animateFloatAsState(if (checked) 1f else 0f,
        tween(if (LocalInstrumentMotionReduced.current) 0 else 185, easing = switchTravelEasing), label = "switch travel")
    val skin = instrumentPlate("setting-switch")
    Canvas(Modifier.size(62.dp, 29.dp)) {
        // The socket and both cap finishes are registered to the left stop in switch-skin.cjs.
        val layer = IntSize(skin.width, skin.height / 3)
        val dest = IntSize(size.width.roundToInt(), size.height.roundToInt())
        val finish = if (checked && enabled) 2 else 1
        val travel = (size.width * (26f / 62f) * position).roundToInt()
        drawImage(skin, IntOffset.Zero, layer, IntOffset.Zero, dest, filterQuality = FilterQuality.Medium)
        drawImage(skin, IntOffset(0, layer.height * finish), layer, IntOffset(travel, 0), dest, filterQuality = FilterQuality.Medium)
        if (focused) drawRoundRect(LightGuide.accent, cornerRadius = CornerRadius(5.dp.toPx()), style = Stroke(1.5.dp.toPx()))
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
