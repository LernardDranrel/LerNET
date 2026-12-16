package app.lernet.ui.controls

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Navigation between workspaces. Activation is supplied by the caller. */
@Composable
fun WorkspaceModeSwitch(
    expert: Boolean,
    labels: WorkspaceLabels,
    onSelect: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    minSegmentHeight: Dp = 34.dp,
    reducedMotion: Boolean = false,
) {
    InstrumentTabs(
        listOf(false, true),
        expert,
        { if (it) labels.expertLabel else labels.vpnLabel },
        onSelect,
        modifier.semantics { contentDescription = labels.description },
        layout = TabLayout(
            minKeyWidth = 79.dp,
            minKeyHeight = minSegmentHeight,
            reducedMotion = reducedMotion || LocalInstrumentMotionReduced.current,
        ),
    )
}
