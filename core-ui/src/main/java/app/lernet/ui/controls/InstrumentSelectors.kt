package app.lernet.ui.controls

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private val switchTravelEasing = CubicBezierEasing(.21f, .76f, .26f, 1f)

@Composable
fun InstrumentCheckLine(
    label: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    change: (Boolean) -> Unit,
) {
    InstrumentToggleRow(
        checked,
        change,
        modifier.fillMaxWidth(),
        enabled,
        Role.Checkbox,
        layout = ToggleLayout(padding = PaddingValues(vertical = 6.dp)),
    ) {
        Text(
            label, Modifier.weight(1f), color = if (enabled) LightGuide.ink else LightGuide.muted,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

/** One focus stop and one action for both the lamp and its legend. */
@Composable
fun InstrumentRadioLine(selected: Boolean, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(selected, source, null, true, Role.RadioButton, onClick),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        ContactLamp(selected, true, source, Modifier.padding(start = 4.dp), round = true)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

/** The label, lamp and any explanation share one touch target and one keyboard stop. */
@Composable
fun InstrumentToggleRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: Role = Role.Switch,
    layout: ToggleLayout = ToggleLayout(),
    content: @Composable RowScope.() -> Unit,
) {
    val indicatorFirst = layout.indicatorFirst ?: (role == Role.Checkbox)
    val source = remember { MutableInteractionSource() }
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(checked, source, null, enabled, role, onCheckedChange).padding(layout.padding),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(layout.gap),
    ) {
        if (indicatorFirst) ToggleIndicator(role, checked, enabled, source)
        // Measure the hardware first. A long label may wrap but cannot consume the switch.
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(layout.gap),
            content = content,
        )
        if (!indicatorFirst) ToggleIndicator(role, checked, enabled, source)
    }
}

@Composable
private fun ToggleIndicator(role: Role, checked: Boolean, enabled: Boolean, source: MutableInteractionSource) {
    if (role == Role.Checkbox) {
        ContactLamp(checked, enabled, source, Modifier, round = false)
    } else {
        SwitchPlate(checked, enabled, source)
    }
}

@Composable
internal fun SettingsSwitchRow(label: String, checked: Boolean, change: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    InstrumentToggleRow(
        checked,
        change,
        modifier.fillMaxWidth(),
        layout = ToggleLayout(indicatorFirst = true),
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SwitchPlate(checked: Boolean, enabled: Boolean, source: MutableInteractionSource) {
    val hasFocus by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()
    val focused = hasFocus &&
        LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val position by animateFloatAsState(
        if (checked) 1f else 0f,
        tween(if (LocalInstrumentMotionReduced.current) 0 else 185, easing = switchTravelEasing), label = "switch travel"
    )
    val skin = instrumentPlate("setting-switch")
    Canvas(Modifier.size(62.dp, 29.dp).testTag("instrument_switch_plate")) {
        // The socket and both cap finishes are registered to the left stop in switch-skin.cjs.
        val layer = IntSize(skin.width, skin.height / 3)
        val dest = IntSize(size.width.roundToInt(), size.height.roundToInt())
        val finish = if (checked && enabled) 2 else 1
        val travel = (size.width * (26f / 62f) * position).roundToInt()
        drawImage(skin, IntOffset.Zero, layer, IntOffset.Zero, dest, filterQuality = FilterQuality.Medium)
        drawImage(skin, IntOffset(0, layer.height * finish), layer, IntOffset(travel, 0), dest, filterQuality = FilterQuality.Medium)
        if (pressed && enabled) drawRoundRect(Color.Black.copy(alpha = 0.18f), cornerRadius = CornerRadius(5.dp.toPx()))
        if (focused && enabled) drawRoundRect(LightGuide.accent, cornerRadius = CornerRadius(5.dp.toPx()), style = Stroke(1.5.dp.toPx()))
    }
}

@Composable
private fun ContactLamp(lit: Boolean, enabled: Boolean, source: MutableInteractionSource, modifier: Modifier, round: Boolean) {
    val hasFocus by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()
    val focus = hasFocus &&
        LocalInputModeManager.current.inputMode == InputMode.Keyboard
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(if (round) 19.dp else 21.dp)) {
            val r = CornerRadius(if (round) size.width / 2 else 4.dp.toPx())
            drawRoundRect(Brush.linearGradient(listOf(LightGuide.bevel, LightGuide.well)), cornerRadius = r)
            val outline = when {
                enabled && focus -> LightGuide.accent
                enabled && pressed -> LightGuide.phosphor
                else -> LightGuide.rim
            }
            drawRoundRect(outline, cornerRadius = r, style = Stroke(if (enabled && focus) 2.dp.toPx() else 1.dp.toPx()))
            if (round) {
                drawCircle(LightGuide.well, size.width * .32f)
                drawCircle(if (lit && enabled) LightGuide.phosphor else Color(0xff586b60), size.width * .22f)
            } else {
                drawCheckMark(lit, enabled)
            }
        }
    }
}

private fun DrawScope.drawCheckMark(lit: Boolean, enabled: Boolean) {
    val inset = size.width * .17f
    drawRoundRect(
        LightGuide.glass,
        Offset(inset, inset),
        Size(size.width - 2 * inset, size.height - 2 * inset),
        CornerRadius(2.dp.toPx())
    )
    if (lit) {
        val ink = if (enabled) LightGuide.phosphor else LightGuide.muted
        val middle = Offset(size.width * .43f, size.height * .68f)
        drawLine(ink, Offset(size.width * .26f, size.height * .5f), middle, 2.dp.toPx(), StrokeCap.Round)
        drawLine(ink, middle, Offset(size.width * .76f, size.height * .31f), 2.dp.toPx(), StrokeCap.Round)
    }
}
