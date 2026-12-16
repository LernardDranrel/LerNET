package app.lernet.ui.controls

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.LinkCheck
import app.lernet.engine.text.HomeWords

private enum class Cap { COMMAND, AUXILIARY, CHOICE, ICON }
private val capShape = RoundedCornerShape(5.dp)

private class CapStyle(
    val kind: Cap,
    val padding: PaddingValues,
    val colors: ButtonColors? = null,
    val selected: Boolean? = null,
) {
    private val primary = kind == Cap.COMMAND
    private val supplied = colors?.containerColor?.takeIf { it.alpha > 0f }

    fun top(enabled: Boolean, hover: Boolean) = when {
        !enabled -> LightGuide.panel
        supplied != null -> supplied
        primary -> LightGuide.paper
        selected == true -> Color(0xff496a69)
        hover -> Color(0xff4a5a55)
        else -> Color(0xff3d4c47)
    }

    fun face(enabled: Boolean) = when {
        !enabled -> LightGuide.surface
        supplied != null -> lerp(supplied, LightGuide.well, .16f)
        primary -> LightGuide.paperShade
        selected == true -> Color(0xff29494c)
        else -> Color(0xff293835)
    }

    fun rim(enabled: Boolean, focus: Boolean) = when {
        focus -> LightGuide.accent
        selected == true -> Color(0xff78918e)
        primary && enabled -> Color(0xffa99e81)
        else -> LightGuide.rim
    }

    fun ink(enabled: Boolean) = when {
        !enabled -> LightGuide.muted
        colors != null -> colors.contentColor
        primary -> LightGuide.paperInk
        else -> LightGuide.ink
    }
}

/** One fixed socket and one travelling cap. Selection and press are independent. */
@Composable
private fun InstrumentCap(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    style: CapStyle,
    content: @Composable RowScope.() -> Unit
) {
    val selected = style.selected
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val focus = focused &&
        LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val hover by source.collectIsHoveredAsState()
    val travel by animateFloatAsState(
        if (down && enabled || selected == true) 1f else 0f,
        tween(if (LocalInstrumentMotionReduced.current) 0 else 90), label = "key-travel"
    )
    val capTop = style.top(enabled, hover)
    val capFace = style.face(enabled)
    val rim = style.rim(enabled, focus)
    val ink = style.ink(enabled)
    val press = if (selected == null) {
        Modifier.clickable(source, null, enabled, role = Role.Button, onClick = onClick)
    } else {
        Modifier.selectable(selected, source, null, enabled, Role.Tab, onClick)
    }
    val size = when (style.kind) {
        Cap.ICON -> Modifier.defaultMinSize(minWidth = 39.dp, minHeight = 40.dp)
        Cap.AUXILIARY -> Modifier.heightIn(min = 33.dp)
        else -> Modifier.heightIn(min = 39.dp)
    }
    Box(
        modifier.then(size).clip(capShape).hoverable(source, enabled).then(press)
            .background(LightGuide.well).padding(start = 2.dp, end = 2.dp, top = 1.dp, bottom = 3.dp),
        contentAlignment = Alignment.Center, propagateMinConstraints = true
    ) {
        Row(
            Modifier.graphicsLayer { translationY = travel * 1.65.dp.toPx() }
                .background(
                    Brush.verticalGradient(listOf(lerp(capTop, LightGuide.metal, .10f), capTop, capFace)),
                    capShape
                )
                .border(if (focus) 2.dp else 1.dp, rim, capShape).padding(style.padding),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
        ) {
            CompositionLocalProvider(LocalContentColor provides ink) {
                ProvideTextStyle(MaterialTheme.typography.labelMedium) { content() }
            }
        }
    }
}

@Composable
fun InstrumentCommand(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors? = null,
    content: @Composable RowScope.() -> Unit
) =
    InstrumentCap(
        onClick,
        modifier,
        enabled,
        CapStyle(
            Cap.COMMAND,
            padding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
            colors = colors,
        ),
        content = content,
    )

@Composable
fun InstrumentKey(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
    content: @Composable RowScope.() -> Unit
) =
    InstrumentCap(
        onClick,
        modifier,
        enabled,
        CapStyle(Cap.CHOICE, padding = contentPadding),
        content = content,
    )

@Composable
fun InstrumentAuxKey(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 7.dp, vertical = 4.dp),
    content: @Composable RowScope.() -> Unit
) =
    InstrumentCap(
        onClick,
        modifier,
        enabled,
        CapStyle(Cap.AUXILIARY, padding = contentPadding, colors = colors),
        content = content,
    )

@Composable
fun InstrumentIconKey(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) =
    InstrumentCap(onClick, modifier, enabled, CapStyle(Cap.ICON, padding = PaddingValues(4.dp))) { content() }

@Composable
fun InstrumentChoice(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) =
    InstrumentCap(
        onClick,
        modifier,
        enabled,
        CapStyle(
            Cap.CHOICE,
            padding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
            selected = selected,
        ),
    ) { label() }

/** Raised legend for a single larger clickable surface. The face shares its parent's stroke and focus. */
@Composable
internal fun LinkedKeyFace(
    label: String,
    glyph: KeyGlyph,
    interaction: MutableInteractionSource,
    reduced: Boolean,
    modifier: Modifier = Modifier,
    brass: Boolean = false
) {
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val travel by animateFloatAsState(if (pressed) 1f else 0f, tween(if (reduced) 0 else 85), label = "key-face")
    val shape = InstrumentShapes.small
    val top = if (brass) {
        LightGuide.paper
    } else if (hovered) {
        LightGuide.bevel
    } else {
        LightGuide.elevated
    }
    val base = if (brass) LightGuide.paperShade else LightGuide.outlineMuted
    val ink = if (brass) LightGuide.paperInk else LightGuide.ink
    Box(
        modifier.background(LightGuide.well, shape).padding(start = 2.dp, top = 1.dp, end = 2.dp, bottom = 4.dp),
        contentAlignment = Alignment.Center, propagateMinConstraints = true
    ) {
        Row(
            Modifier.graphicsLayer { translationY = 2.dp.toPx() * travel }
                .background(Brush.verticalGradient(listOf(top, base)), shape).border(1.dp, LightGuide.bevel, shape)
                .heightIn(min = 33.dp).padding(horizontal = 7.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            KeyIcon(glyph, Modifier.size(14.dp), tint = ink)
            Text(
                label,
                color = ink,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

data class InstrumentAction(
    val label: String,
    val act: () -> Unit,
    val enabled: Boolean = true,
    val tag: String,
    val primary: Boolean = false
)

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
                        if (command.primary) {
                            InstrumentCommand(command.act, box, command.enabled, content = label)
                        } else {
                            InstrumentKey(command.act, box, command.enabled, content = label)
                        }
                    }
                    repeat(count - group.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** Only the reviewed cassette may start a separate diagnostic connection. */
@Composable
fun FullProbeDialog(name: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val words = LinkCheck
    val decision = rememberDialogDecision(name)
    val cancel = decision.once(onDismiss)
    InstrumentDialog(
        onDismissRequest = cancel, title = { Text(words.FULL_CONFIRM_TITLE) },
        scroll = rememberScrollState(), text = {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    name, Modifier.fillMaxWidth().paperStock().padding(horizontal = 13.dp, vertical = 7.dp),
                    color = LightGuide.paperInk, style = MaterialTheme.typography.titleMedium
                )
                Text(words.FULL_CONFIRM_BODY)
            }
        },
        confirmButton = { InstrumentCommand(onClick = decision.once(onConfirm)) { Text(words.FULL_CONFIRM) } },
        dismissButton = { InstrumentAuxKey(onClick = cancel) { Text("Отмена") } },
    )
}

@Composable
fun LinkCheckHeader(
    title: String,
    quickLabel: String,
    quickEnabled: Boolean,
    fullEnabled: Boolean,
    live: Boolean,
    quick: () -> Unit,
    full: () -> Unit
) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val commands = buildList {
        val label = if (live && quickEnabled) HomeWords.CHECK_LIVE else quickLabel
        add(InstrumentAction(label, quick, quickEnabled, "home_link_check"))
        if (!live) add(InstrumentAction(LinkCheck.FULL_LABEL, full, fullEnabled, "home_link_check_full"))
    }
    val commandsWidth = (if (live) 164.dp else 268.dp) * scale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= commandsWidth + 129.dp * scale) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Box(Modifier.width(commandsWidth)) { InstrumentActions(commands) }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                InstrumentActions(commands)
            }
        }
    }
}
