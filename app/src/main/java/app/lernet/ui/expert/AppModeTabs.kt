package app.lernet.ui.expert

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.controls.WorkspaceModeSwitch
import app.lernet.ui.motion.rememberReduceMotion

/**
 * The mode switch occupies the same centred row under the toolbar in both workspaces.
 */
@Composable
fun AppModeTabs(expert: Boolean, onVpn: () -> Unit, onExpert: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        WorkspaceModeSwitch(
            expert = expert,
            vpnLabel = stringResource(R.string.expert_tab_vpn),
            expertLabel = stringResource(R.string.expert_tab_expert),
            description = stringResource(R.string.mode_switch),
            onSelect = { if (it) onExpert() else onVpn() },
            modifier = Modifier.widthIn(max = 230.dp).fillMaxWidth(),
            minSegmentHeight = 42.dp,
            reducedMotion = rememberReduceMotion(),
        )
    }
}

/** The same segmented button for any two or three choices (settings «Режим», events switch). */
@Composable
fun LerSegmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.clip(RoundedCornerShape(50)).border(1.dp, scheme.outlineVariant, RoundedCornerShape(50))
            .padding(3.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEachIndexed { index, label ->
            ModeSegment(label, index == selected, { onSelect(index) }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun ModeSegment(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier, horizontalPadding: Dp = 14.dp) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(50))
            .background(if (selected) scheme.secondaryContainer else scheme.background)
            .selectable(selected = selected, role = Role.Tab, onClick = { if (!selected) onClick() })
            .padding(horizontal = horizontalPadding, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, style = MaterialTheme.typography.labelLarge, maxLines = 1,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
