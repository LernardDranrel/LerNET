package app.lernet.ui.expert

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.WorkspaceLabels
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
            labels = WorkspaceLabels(
                vpnLabel = stringResource(R.string.expert_tab_vpn),
                expertLabel = stringResource(R.string.expert_tab_expert),
                description = stringResource(R.string.mode_switch),
            ),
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
    InstrumentTabs(options.indices.toList(), selected, { options[it] }, onSelect, modifier)
}
