package app.lernet.ui.controls

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Navigation between workspaces. Activation is supplied by the caller. */
@Composable
fun WorkspaceModeSwitch(
    expert: Boolean,
    vpnLabel: String,
    expertLabel: String,
    description: String,
    onSelect: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    minSegmentHeight: Dp = 34.dp,
    reducedMotion: Boolean = false,
) {
    val palette = MaterialTheme.colorScheme
    val frame = RoundedCornerShape(11.dp)
    Row(
        modifier.clip(frame).background(palette.background)
            .border(1.dp, palette.outlineVariant, frame)
            .selectableGroup().semantics { contentDescription = description }.padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        listOf(false to vpnLabel, true to expertLabel).forEach { (value, label) ->
            val selected = value == expert
            val interaction = remember { MutableInteractionSource() }
            val focused by interaction.collectIsFocusedAsState()
            val fill by animateColorAsState(
                if (selected) palette.primaryContainer else palette.background,
                tween(if (reducedMotion) 0 else 150),
                label = "workspace-mode-segment",
            )
            val shape = RoundedCornerShape(8.dp)
            Box(
                Modifier.weight(1f).heightIn(min = minSegmentHeight).clip(shape).background(fill)
                    .then(
                        when {
                            focused -> Modifier.border(1.5.dp, palette.primary, shape)
                            selected -> Modifier.border(1.dp, palette.primary.copy(alpha = .37f), shape)
                            else -> Modifier
                        },
                    )
                    .selectable(
                        selected,
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Tab,
                        onClick = { if (!selected) onSelect(value) },
                    )
                    .padding(horizontal = 4.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) palette.onPrimaryContainer else palette.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
