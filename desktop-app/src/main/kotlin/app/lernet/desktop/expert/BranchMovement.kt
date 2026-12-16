package app.lernet.desktop.expert

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import app.lernet.routing.policy.PolicyTree

internal class BranchMovement(
    val dragging: MutableState<String?>,
    val actionKey: MutableState<String?>,
    val menuOpen: MutableState<Boolean>,
    val placement: MutableState<String?>,
    val dragDelta: MutableState<Offset>,
    val revealChild: MutableState<String?>,
    val density: Float,
)

@Composable
internal fun rememberMovement(tree: PolicyTree, view: BranchMapView): BranchMovement {
    val focusId = view.focusId
    val selectedKey = view.selectedKey
    // The list and the board keep separate viewports. On return, pan just enough
    // to show a choice made in the list. Never reset zoom during an ordinary click.
    var lastSelection by rememberSaveable(tree.scope, focusId) { mutableStateOf(selectedKey) }
    SideEffect { lastSelection = selectedKey }
    return BranchMovement(
        dragging = remember(tree.scope, focusId) { mutableStateOf<String?>(null) },
        actionKey = remember(tree.scope, focusId) { mutableStateOf<String?>(null) },
        menuOpen = remember(tree.scope, focusId) { mutableStateOf(false) },
        placement = remember(tree.scope, focusId) { mutableStateOf<String?>(null) },
        dragDelta = remember { mutableStateOf(Offset.Zero) },
        revealChild = remember(tree.scope, focusId) { mutableStateOf(selectedKey.takeIf { it != lastSelection }) },
        density = LocalDensity.current.density,
    )
}
