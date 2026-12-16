package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun LightGuideKey(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val shape = RoundedCornerShape(5.dp)
    val rim = when {
        focused -> LightGuide.accent
        primary && enabled -> if (hovered) LightGuide.paper else LightGuide.paperShade
        else -> LightGuide.rim
    }
    val finish = keyFinish(enabled, primary, pressed, hovered)
    val ink = when {
        !enabled -> LightGuide.muted
        primary -> LightGuide.paperInk
        else -> LightGuide.ink
    }
    Box(
        modifier.heightIn(min = 46.dp).clip(shape).background(LightGuide.well)
            .hoverable(interaction, enabled)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(bottom = 2.dp)
            .background(Brush.verticalGradient(finish), shape)
            .border(if (focused) 2.dp else 1.dp, rim, shape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.graphicsLayer { translationY = if (pressed) 1.dp.toPx() else 0f },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (primary) {
                Canvas(Modifier.size(13.dp)) {
                    val inkWidth = 1.55.dp.toPx()
                    drawLine(
                        ink,
                        Offset(size.width * .12f, size.height * .52f),
                        Offset(size.width * .40f, size.height * .80f),
                        inkWidth,
                        StrokeCap.Round
                    )
                    drawLine(
                        ink,
                        Offset(size.width * .40f, size.height * .80f),
                        Offset(size.width * .90f, size.height * .20f),
                        inkWidth,
                        StrokeCap.Round
                    )
                }
            }
            Text(label, color = ink, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        }
    }
}

private fun keyFinish(enabled: Boolean, primary: Boolean, pressed: Boolean, hovered: Boolean) = when {
    !enabled -> listOf(LightGuide.surface, LightGuide.well)
    primary && pressed -> listOf(LightGuide.paperShade, LightGuide.paper)
    primary -> listOf(LightGuide.paper, LightGuide.paperShade)
    hovered -> listOf(LightGuide.elevated, LightGuide.panel)
    pressed -> listOf(LightGuide.well, LightGuide.surface)
    else -> listOf(LightGuide.panel, LightGuide.surface)
}
