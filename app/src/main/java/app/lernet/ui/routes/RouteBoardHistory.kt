package app.lernet.ui.routes

import app.lernet.config.repo.RuleNodeRecord
import app.lernet.routing.RouteHistory
import app.lernet.routing.RouteStep
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** One undo step per accepted outer sheet. Automatic layout refreshes amend the current step. */
internal class RouteBoardHistory(private val editor: MutableStateFlow<RouteEditorUiState>) {
    private data class Board(
        val nodes: List<RuleNodeRecord>,
        val pins: Map<String, CanvasPoint>,
        val channels: List<String>,
        val newIds: Set<String>,
        val saved: Boolean,
    )
    private val history = RouteHistory<Board>()
    private fun RouteEditorUiState.board() = Board(nodes, layout, extraPipes, draftNodeIds, saved)

    fun clear() = history.clear()

    fun record(before: RouteEditorUiState, automatic: Boolean = false) {
        val after = editor.value
        if (before.editingId != null || after.editingId != null || after.busy) return
        if (after.ownerId != before.ownerId || after.routesLocked) return
        val from = before.board()
        val to = after.board()
        if (from == to) return
        if (automatic || from.copy(saved = to.saved) == to) history.amend(from, to) else history.record(from, to)
        editor.update { it.copy(steps = history.steps(to), saveNote = null) }
    }

    fun move(current: RouteEditorUiState, step: RouteStep) {
        if (current.editingId != null || current.orphansOpen) return
        val version = history.move(current.board(), step)
        if (version == null) {
            editor.value = current.copy(steps = history.steps(current.board()))
            return
        }
        editor.value = current.copy(
            nodes = version.nodes, layout = version.pins, extraPipes = version.channels, draftNodeIds = version.newIds,
            saved = version.saved, steps = history.steps(version), saveNote = null, fieldErrors = emptyList(),
            canvasSelection = null, selectedEdge = null, cycleRejected = false, terminalRejected = false,
            editorChanged = false, namingNodeId = null, linkEpoch = current.linkEpoch + 1,
        )
    }
}
