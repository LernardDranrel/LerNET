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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun InstrumentJackRow(
    title: String,
    hint: String,
    value: String,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueColor: Color = LightGuide.phosphor
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val hover by interaction.collectIsHoveredAsState()
    val travel by animateFloatAsState(
        if (pressed) 1f else 0f,
        tween(if (LocalInstrumentMotionReduced.current) 0 else 85), label = "index-key"
    )
    BoxWithConstraints(
        modifier.fillMaxWidth().heightIn(min = 48.dp).clip(InstrumentShapes.small).hoverable(interaction, enabled)
            .then(if (focused) Modifier.border(1.dp, LightGuide.accent, InstrumentShapes.small) else Modifier)
            .then(if (hover && enabled) Modifier.background(LightGuide.selection.copy(alpha = .46f)) else Modifier)
            .then(
                if (enabled) {
                    Modifier.clickable(interaction, indication = null, role = Role.Button, onClick = onOpen)
                } else {
                    Modifier.semantics(mergeDescendants = true) {
                        role = Role.Button
                        disabled()
                    }
                }
            )
            .padding(horizontal = 5.dp, vertical = 6.dp)
    ) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val widthBudget = minOf(148.dp * scale, maxWidth * .4f)
        val stacked = maxWidth < 254.dp * scale || jackValueOverflows(value, widthBudget)
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, color = LightGuide.ink, fontWeight = FontWeight.SemiBold)
                if (hint.isNotBlank()) Text(hint, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                if (stacked && value.isNotBlank()) Text(value, style = MaterialTheme.typography.labelMedium, color = valueColor)
            }
            if (!stacked && value.isNotBlank()) {
                Box(
                    Modifier.widthIn(max = widthBudget).background(LightGuide.well, InstrumentShapes.extraSmall)
                        .border(1.dp, LightGuide.rim, InstrumentShapes.extraSmall).padding(horizontal = 5.dp, vertical = 3.dp)
                ) {
                    Text(value, style = MaterialTheme.typography.labelSmall, color = valueColor)
                }
            }
            if (enabled) JackArrow(travel)
        }
    }
}

@Composable
private fun jackValueOverflows(value: String, widthBudget: Dp): Boolean {
    if (value.isBlank()) return false
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall
    return remember(value, style, measurer, widthBudget, density) {
        value.length > 64 ||
            measurer.measure(value, style, softWrap = false).size.width > with(density) { (widthBudget - 10.dp).roundToPx() }
    }
}

@Composable
private fun JackArrow(travel: Float) {
    Box(
        Modifier.size(21.dp, 23.dp).background(LightGuide.well, InstrumentShapes.extraSmall)
            .padding(start = 1.dp, end = 1.dp, top = 1.dp, bottom = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer { translationY = 1.5.dp.toPx() * travel }
                .background(Brush.verticalGradient(listOf(LightGuide.bevel, LightGuide.elevated)), InstrumentShapes.extraSmall),
            contentAlignment = Alignment.Center
        ) {
            KeyIcon(KeyGlyph.Next, Modifier.size(12.dp), tint = LightGuide.ink)
        }
    }
}
