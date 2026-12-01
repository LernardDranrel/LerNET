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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun ProfileSelector(
    name: String, subtitle: String, changeLabel: String, rulesLabel: String,
    onChoose: (() -> Unit)?, onRules: (() -> Unit)?,
) {
    val shell = RoundedCornerShape(15.dp)
    val shape = RoundedCornerShape(11.dp)
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    Row(
        Modifier.fillMaxWidth().testTag("home_profile_line")
            .background(LightGuide.well, shell).border(1.dp, LightGuide.rim, shell).padding(5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        val select = if (onChoose == null) Modifier else Modifier.testTag("home_profile_change")
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, onClickLabel = changeLabel,
                role = Role.Button, onClick = onChoose)
        val surface = when {
            pressed -> LightGuide.well
            hovered -> LightGuide.elevated
            else -> LightGuide.panel
        }
        Row(
            Modifier.weight(1f).heightIn(min = 56.dp).clip(shape)
                .background(Brush.verticalGradient(listOf(surface, LightGuide.surface)), shape)
                .border(if (focused) 2.dp else 1.dp, if (focused) LightGuide.accent else LightGuide.rim, shape)
                .then(select).padding(horizontal = 9.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Box(
                Modifier.size(31.dp).background(LightGuide.well, RoundedCornerShape(7.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(18.dp).graphicsLayer { translationY = if (pressed) 1.dp.toPx() else 0f }) {
                    val stroke = 1.2.dp.toPx()
                    val x = size.width
                    val y = size.height
                    drawLine(LightGuide.accent, Offset(.14f * x, .5f * y), Offset(.57f * x, .5f * y), stroke, StrokeCap.Round)
                    drawLine(LightGuide.accent, Offset(.57f * x, .23f * y), Offset(.57f * x, .77f * y), stroke, StrokeCap.Round)
                    for (terminal in listOf(.23f, .5f, .77f)) {
                        drawLine(LightGuide.accent, Offset(.57f * x, terminal * y), Offset(.82f * x, terminal * y), stroke, StrokeCap.Round)
                        drawCircle(LightGuide.accent, 1.55.dp.toPx(), Offset(.82f * x, terminal * y))
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                Text(name, color = LightGuide.ink, style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = LightGuide.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (onChoose != null) Canvas(Modifier.size(12.dp)) {
                val mid = size.width / 2
                val stroke = 1.45.dp.toPx()
                drawLine(LightGuide.accent, Offset(1.dp.toPx(), mid - 1.dp.toPx()), Offset(mid, mid + 3.dp.toPx()), stroke, StrokeCap.Round)
                drawLine(LightGuide.accent, Offset(mid, mid + 3.dp.toPx()), Offset(size.width - 1.dp.toPx(), mid - 1.dp.toPx()), stroke, StrokeCap.Round)
            }
        }
        if (onRules != null) LightGuideKey(rulesLabel, onRules, Modifier.testTag("home_profile_rules"))
    }
}
