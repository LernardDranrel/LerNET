package app.lernet.ui.routes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.lernet.routing.policy.PolicyNode
import app.lernet.ui.controls.PcbProbeResult

internal class BranchMenus(
    pathState: MutableState<Boolean>,
    searchState: MutableState<Boolean>,
    probingState: MutableState<Boolean>,
    sessionToolsState: MutableState<Boolean>,
    cameraMenuState: MutableState<Boolean>,
    packetState: MutableState<PcbProbeResult?>,
    packetRunState: MutableState<Int>,
) {
    var path by pathState
    var search by searchState
    var probing by probingState
    var sessionTools by sessionToolsState
    var cameraMenu by cameraMenuState
    var packet by packetState
    var packetRun by packetRunState

    val modal get() = path || search || probing
}

internal class BranchPick(
    showingSelectionState: MutableState<Boolean>,
    positioningState: MutableState<Boolean>,
    partMenuState: MutableState<Boolean>,
) {
    var showingSelection by showingSelectionState
    var positioning by positioningState
    var partMenu by partMenuState

    fun clear() {
        showingSelection = false
        partMenu = false
        positioning = false
    }
}

/** Navigation survives reordering. Dialogs act on the current document and callbacks on every recomposition. */
internal class BranchWorkspaceSession(
    val document: BranchDocument,
    val navigation: BranchNavigation,
    val actions: BranchCommands,
    val menus: BranchMenus,
    val pick: BranchPick,
) {
    val index = document.index
    val parent get() = index.byId[navigation.parentId]

    fun goUp() {
        pick.clear()
        navigation.back(index)
    }

    fun back() {
        when {
            pick.positioning -> pick.positioning = false
            pick.showingSelection -> pick.clear()
            else -> goUp()
        }
    }

    fun reconcile() {
        val current = parent
        if (current != null && index.children(current.id).isEmpty()) {
            goUp()
            return
        }
        if (current == null) navigation.parentId = null
        val selected = navigation.selectedId
        if (selected != null && selected !in index.byId) {
            pick.clear()
            navigation.selectedId = current?.id
        }
    }

    fun open(node: PolicyNode) {
        if (index.children(node.id).isNotEmpty()) {
            navigation.level(node.id, index)
        } else {
            navigation.selectedId = node.id
            actions.onEdit(node)
        }
    }
}

@Composable
internal fun rememberBranchSession(
    document: BranchDocument,
    navigation: BranchNavigation,
    actions: BranchCommands,
): BranchWorkspaceSession {
    val owner = document.owner
    val menus = BranchMenus(
        rememberSaveable(owner) { mutableStateOf(false) },
        rememberSaveable(owner) { mutableStateOf(false) },
        rememberSaveable(owner) { mutableStateOf(false) },
        remember(owner) { mutableStateOf(false) },
        remember(owner) { mutableStateOf(false) },
        remember(owner, document.catalog.revision) { mutableStateOf<PcbProbeResult?>(null) },
        remember(owner) { mutableIntStateOf(0) },
    )
    val pick = BranchPick(
        rememberSaveable(owner) { mutableStateOf(false) },
        rememberSaveable(owner) { mutableStateOf(false) },
        remember(owner) { mutableStateOf(false) },
    )
    return BranchWorkspaceSession(document, navigation, actions, menus, pick)
}
