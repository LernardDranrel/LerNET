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
    vpnLabel: String,
    expertLabel: String,
    description: String,
    onSelect: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    minSegmentHeight: Dp = 34.dp,
    reducedMotion: Boolean = false,
) {
    InstrumentTabs(
        listOf(false, true), expert, { if (it) expertLabel else vpnLabel }, onSelect,
        modifier.semantics { contentDescription = description }, minKeyHeight = minSegmentHeight, minKeyWidth = 79.dp,
        reducedMotion = reducedMotion || LocalInstrumentMotionReduced.current
    )
}
