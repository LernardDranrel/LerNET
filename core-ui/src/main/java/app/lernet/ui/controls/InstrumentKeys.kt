package app.lernet.ui.controls

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

private enum class Cap { COMMAND, AUXILIARY, CHOICE, ICON }
private val capShape = RoundedCornerShape(5.dp)

/** One fixed socket and one travelling cap. Selection and press are independent. */
@Composable
private fun InstrumentCap(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, kind: Cap,
    colors: ButtonColors? = null, selected: Boolean? = null, padding: PaddingValues, content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val focus = focused && androidx.compose.ui.platform.LocalInputModeManager.current.inputMode == androidx.compose.ui.input.InputMode.Keyboard
    val hover by source.collectIsHoveredAsState()
    val travel by animateFloatAsState(if (down && enabled || selected == true) 1f else 0f,
        tween(if (LocalInstrumentMotionReduced.current) 0 else 90), label = "key-travel")
    val primary = kind == Cap.COMMAND
    val supplied = colors?.containerColor?.takeIf { it.alpha > 0f }
    val capTop = when {
        !enabled -> LightGuide.panel
        supplied != null -> supplied
        primary -> LightGuide.paper
        selected == true -> Color(0xff496a69)
        hover && enabled -> Color(0xff4a5a55)
        else -> Color(0xff3d4c47)
    }
    val capFace = when {
        !enabled -> LightGuide.surface
        supplied != null -> androidx.compose.ui.graphics.lerp(supplied, LightGuide.well, .16f)
        primary -> LightGuide.paperShade
        selected == true -> Color(0xff29494c)
        else -> Color(0xff293835)
    }
    val rim = when {
        focus -> LightGuide.accent
        selected == true -> Color(0xff78918e)
        primary && enabled -> Color(0xffa99e81)
        else -> LightGuide.rim
    }
    val ink = when {
        !enabled -> LightGuide.muted
        colors != null -> colors.contentColor
        primary -> LightGuide.paperInk
        else -> LightGuide.ink
    }
    val press = if (selected == null) Modifier.clickable(source, null, enabled, role = Role.Button, onClick = onClick)
        else Modifier.selectable(selected, source, null, enabled, Role.Tab, onClick)
    val size = when (kind) {
        Cap.ICON -> Modifier.defaultMinSize(minWidth = 39.dp, minHeight = 40.dp)
        Cap.AUXILIARY -> Modifier.heightIn(min = 33.dp)
        else -> Modifier.heightIn(min = 39.dp)
    }
    Box(modifier.then(size).clip(capShape).hoverable(source, enabled).then(press)
        .background(LightGuide.well).padding(start = 2.dp, end = 2.dp, top = 1.dp, bottom = 3.dp),
        contentAlignment = Alignment.Center, propagateMinConstraints = true) {
        Row(Modifier.graphicsLayer { translationY = travel * 1.65.dp.toPx() }
            .background(Brush.verticalGradient(listOf(androidx.compose.ui.graphics.lerp(capTop,LightGuide.metal,.10f),capTop,capFace)), capShape)
            .border(if (focus) 2.dp else 1.dp, rim, capShape).padding(padding),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            CompositionLocalProvider(LocalContentColor provides ink) {
                ProvideTextStyle(MaterialTheme.typography.labelMedium) { content() }
            }
        }
    }
}

@Composable
fun InstrumentCommand(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: ButtonColors? = null, content: @Composable RowScope.() -> Unit) =
    InstrumentCap(onClick, modifier, enabled, Cap.COMMAND, colors, padding = PaddingValues(horizontal = 12.dp, vertical = 7.dp), content = content)

@Composable
fun InstrumentKey(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 6.dp), content: @Composable RowScope.() -> Unit) =
    InstrumentCap(onClick, modifier, enabled, Cap.CHOICE, padding = contentPadding, content = content)

@Composable
fun InstrumentAuxKey(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: ButtonColors? = null, contentPadding: PaddingValues = PaddingValues(horizontal = 7.dp, vertical = 4.dp),
    content: @Composable RowScope.() -> Unit) =
    InstrumentCap(onClick, modifier, enabled, Cap.AUXILIARY, colors, padding = contentPadding, content = content)

@Composable
fun InstrumentIconKey(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) =
    InstrumentCap(onClick, modifier, enabled, Cap.ICON, padding = PaddingValues(4.dp)) { content() }

@Composable
fun InstrumentChoice(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true) =
    InstrumentCap(onClick, modifier, enabled, Cap.CHOICE, selected = selected, padding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)) { label() }

/** Raised legend for a single larger clickable surface. The face shares its parent's stroke and focus. */
@Composable
internal fun LinkedKeyFace(label: String, glyph: KeyGlyph, interaction: MutableInteractionSource, reduced: Boolean,
    modifier: Modifier = Modifier, brass: Boolean = false) {
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val travel by animateFloatAsState(if (pressed) 1f else 0f, tween(if (reduced) 0 else 85), label = "key-face")
    val shape = InstrumentShapes.small
    val top = if (brass) LightGuide.paper else if (hovered) LightGuide.bevel else LightGuide.elevated
    val base = if (brass) LightGuide.paperShade else LightGuide.outlineMuted
    val ink = if (brass) LightGuide.paperInk else LightGuide.ink
    Box(modifier.background(LightGuide.well, shape).padding(start = 2.dp, top = 1.dp, end = 2.dp, bottom = 4.dp),
        contentAlignment = Alignment.Center, propagateMinConstraints = true) {
        Row(Modifier.graphicsLayer { translationY = 2.dp.toPx() * travel }
            .background(Brush.verticalGradient(listOf(top, base)), shape).border(1.dp, LightGuide.bevel, shape)
            .heightIn(min = 33.dp).padding(horizontal = 7.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            KeyIcon(glyph, Modifier.size(14.dp), tint = ink)
            Text(label, color = ink, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
        }
    }
}

data class InstrumentAction(val label: String, val act: () -> Unit, val enabled: Boolean = true, val tag: String, val primary: Boolean = false)

@Composable
fun InstrumentActions(commands: List<InstrumentAction>) {
    if (commands.isEmpty()) return
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val count = (maxWidth / (124.dp * scale)).toInt().coerceIn(1, commands.size)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            commands.chunked(count).forEach { group ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    group.forEach { command ->
                        val box = Modifier.weight(1f).heightIn(min = 43.dp).fillMaxHeight().testTag(command.tag)
                        val label: @Composable RowScope.() -> Unit = { Text(command.label, textAlign = TextAlign.Center) }
                        if (command.primary) InstrumentCommand(command.act, box, command.enabled, content = label)
                        else InstrumentKey(command.act, box, command.enabled, content = label)
                    }
                    repeat(count - group.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
fun LinkCheckHeader(title: String, quickLabel: String, quickEnabled: Boolean, fullEnabled: Boolean,
    quick: () -> Unit, full: () -> Unit) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val commands = listOf(
        InstrumentAction(quickLabel, quick, quickEnabled, "home_link_check"),
        InstrumentAction(app.lernet.engine.policy.LinkCheck.FULL_LABEL, full, fullEnabled, "home_link_check_full"))
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 397.dp * scale) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Box(Modifier.width(268.dp * scale)) { InstrumentActions(commands) }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                InstrumentActions(commands)
            }
        }
    }
}
