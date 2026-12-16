package app.lernet.ui.routes

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import app.lernet.ui.controls.rememberConditionDirectory

internal class PcbWorkspaceActions(
    val pick: (String?, Boolean) -> Unit,
    val clear: () -> Unit,
    val addFirst: (() -> Unit)?,
    val cameraMenuOpen: Boolean,
    val closeCameraMenu: () -> Unit,
    val selectionKeys: @Composable (Rect, IntSize, Collection<Rect>, Map<PcbDirection, () -> Unit>) -> Unit,
)

internal fun BranchWorkspaceSession.boardActions(): PcbWorkspaceActions = PcbWorkspaceActions(
    pick = { id, menu ->
        navigation.selectedId = id
        pick.showingSelection = true
        pick.partMenu = menu
        pick.positioning = false
    },
    clear = pick::clear,
    addFirst = if (index.byId.isEmpty() && actions.canAdd(null)) ({ actions.onAdd(null) }) else null,
    cameraMenuOpen = menus.cameraMenu,
    closeCameraMenu = { menus.cameraMenu = false },
    selectionKeys = { bounds, viewport, nearby, placement ->
        if (pick.showingSelection) Selection(SelectionFrame(bounds, viewport, nearby, placement))
    },
)

@Composable
private fun BranchWorkspaceSession.Selection(frame: SelectionFrame) {
    val node = index.byId[navigation.selectedId]
    val enter = if (node != null && node != parent && index.children(node.id).isNotEmpty()) {
        {
            pick.clear()
            navigation.level(node.id, index)
        }
    } else {
        null
    }
    val directory = rememberConditionDirectory(node)
    BranchSelection(
        frame,
        SelectedBranch(
            node?.let { branchRuleTitle(it) } ?: document.ownerTitle,
            condition = node?.let { branchRuleCondition(it, directory) },
            directory = directory,
        ),
        actions = SelectionActions(
            onOpenBranch = enter,
            onAdd = if (actions.canAdd(node)) ({ actions.onAdd(node) }) else null,
            onEdit = { actions.onEdit(node) },
        ),
        menus = SelectionMenus(
            menuOpen = pick.partMenu,
            setMenuOpen = { pick.partMenu = it },
            positioning = pick.positioning,
            setPositioning = { pick.positioning = it },
        ),
    ) { close -> actions.nodeMenu(node, close) }
}
