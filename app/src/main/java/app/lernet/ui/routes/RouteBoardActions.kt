package app.lernet.ui.routes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.lernet.ui.controls.PcbAddress

internal class RouteBoardActions(
    val workspace: PcbWorkspaceActions,
    val onIntent: (RouteEditorIntent) -> Unit,
    open: MutableState<String?>,
    moving: MutableState<String?>,
) {
    var openChannel by open
    var movingChannel by moving

    fun select(key: String, menu: Boolean) {
        movingChannel = null
        onIntent(RouteEditorIntent.SelectCanvas(key))
        workspace.pick(key.takeIf(CanvasIds::isRule)?.let(CanvasIds::ruleKey), menu)
    }

    fun channel(name: String, move: Boolean) {
        workspace.clear()
        onIntent(RouteEditorIntent.SelectCanvas(CanvasIds.pipe(name)))
        movingChannel = if (move) name else null
        openChannel = if (move) null else name
    }

    fun clear() {
        movingChannel = null
        workspace.clear()
        onIntent(RouteEditorIntent.SelectCanvas(null))
    }

    fun locate(address: PcbAddress) {
        when {
            address.rule != null -> select(CanvasIds.rule(requireNotNull(address.rule)), false)
            address.input -> select(CanvasIds.ROOT, false)
            else -> clear()
        }
    }
}

@Composable
internal fun rememberBoardActions(
    owner: String,
    workspace: PcbWorkspaceActions,
    onIntent: (RouteEditorIntent) -> Unit,
) = RouteBoardActions(
    workspace, onIntent,
    rememberSaveable(owner) { mutableStateOf<String?>(null) },
    rememberSaveable(owner) { mutableStateOf<String?>(null) }
)

@Composable
internal fun RouteBoardActions.ChannelDetails(state: RouteEditorUiState, wiring: Boolean) {
    val name = openChannel ?: return
    val editable = !state.routesLocked && !state.saving
    val removable = editable && name in state.extraPipes && channelSources(state.nodes, name).isEmpty()
    val move = {
        openChannel = null
        movingChannel = name
    }
    val remove = {
        onIntent(RouteEditorIntent.RemovePipe(name))
        openChannel = null
    }
    ChannelDetailsDialog(
        name, state.nodes, { onIntent(RouteEditorIntent.Edit(it)) },
        onMove = move.takeIf { editable && !wiring },
        onDelete = remove.takeIf { removable },
    ) { openChannel = null }
}
