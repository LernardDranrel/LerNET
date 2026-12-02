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
import androidx.compose.ui.unit.dp

private enum class Cap { COMMAND, AUXILIARY, CHOICE, ICON }
private val capShape = RoundedCornerShape(5.dp)

/** One fixed socket and one travelling cap. Selection and press are independent. */
@Composable
private fun InstrumentCap(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, kind: Cap,
    colors: ButtonColors? = null, selected: Boolean? = null, padding: PaddingValues, content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val focus by source.collectIsFocusedAsState()
    val hover by source.collectIsHoveredAsState()
    val travel by animateFloatAsState(if (down && enabled) 1f else 0f, tween(80), label = "key-travel")
    val primary = kind == Cap.COMMAND
    val supplied = colors?.containerColor?.takeIf { it.alpha > 0f }
    val capTop = when {
        supplied != null -> supplied
        primary -> LightGuide.paper
        selected == true -> Color(0xff495d5e)
        hover && enabled -> Color(0xff4a5659)
        else -> Color(0xff404c50)
    }
    val capFace = when {
        supplied != null -> androidx.compose.ui.graphics.lerp(supplied, LightGuide.well, .16f)
        primary -> LightGuide.paperShade
        selected == true -> Color(0xff334649)
        else -> Color(0xff2e393e)
    }
    val rim = when {
        focus -> LightGuide.accent
        selected == true -> Color(0xff78918e)
        primary -> Color(0xffa99e81)
        else -> Color(0xff59676b)
    }
    val ink = when {
        !enabled -> LightGuide.muted.copy(alpha = .62f)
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
        .background(Color(0xff0f1518)).padding(start = 2.dp, end = 2.dp, top = 1.dp, bottom = 3.dp),
        contentAlignment = Alignment.Center, propagateMinConstraints = true) {
        Row(Modifier.graphicsLayer { translationY = travel * 1.65.dp.toPx() }
            .background(Brush.verticalGradient(listOf(capTop, capFace, capFace)), capShape)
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
