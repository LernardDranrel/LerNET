package app.lernet.ui.routes

import app.lernet.config.repo.RuleNodeRecord
import app.lernet.routing.RouteCompiler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** Cancel restores the entire parent draft, including its automatically created Otherwise rule. */
internal class RouteSheets(private val editor: MutableStateFlow<RouteEditorUiState>) {
    private data class Sheet(val id: String, val before: RouteEditorUiState)
    private val sheets = ArrayDeque<Sheet>()

    val baseline get() = sheets.firstOrNull()?.before ?: editor.value

    fun handle(intent: RouteEditorIntent.Sheet) {
        when (intent) {
            is RouteEditorIntent.Edit -> if (editor.value.editingId == null) begin(intent.id, editor.value)
            RouteEditorIntent.CancelEditor -> cancel()
            RouteEditorIntent.CloseEditor -> closeEditor()
            RouteEditorIntent.DoneEditor -> doneEditor()
        }
    }

    fun refreshChanged() {
        val sheet = sheets.lastOrNull()
        editor.update { next ->
            val changed = sheet != null &&
                sheet.id == next.editingId &&
                (
                    sheet.before.nodes != next.nodes ||
                        sheet.before.layout != next.layout ||
                        sheet.before.extraPipes != next.extraPipes ||
                        next.namingNodeId == sheet.id &&
                        next.nodes.any { it.id == sheet.id && it.pipeName.isBlank() }
                    )
            if (next.editorChanged == changed) next else next.copy(editorChanged = changed)
        }
    }

    fun prepareParent(before: RouteEditorUiState, parentId: String?, otherwise: Boolean): RouteEditorUiState? {
        val active = before.nodes.firstOrNull { it.id == before.editingId } ?: return before
        if (active.id != parentId || otherwise || !ready(before, active)) return null
        return normalized(before, active)
    }

    fun begin(id: String, before: RouteEditorUiState, draft: RouteEditorUiState = before) {
        if (before.editingId == null) sheets.clear()
        if (draft.nodes.none { it.id == id } || sheets.any { it.id == id }) return
        sheets.addLast(Sheet(id, before.copy(saving = false, question = null)))
        editor.value = draft.copy(
            editingId = id,
            namingNodeId = id.takeIf { key ->
                draft.nodes.any { it.id == key && it.pipeName.isNotBlank() } && draft.nodes.none { it.parentId == key }
            },
            fieldErrors = emptyList(), question = null
        )
    }

    fun cancel() {
        val id = editor.value.editingId ?: return
        val first = sheets.lastOrNull()?.takeIf { it.id == id }
        if (first != null) {
            sheets.removeLast()
            editor.value = first.before
        } else {
            // A sheet opened by a validation error may have no interactive edit history.
            editor.update { it.copy(editingId = null, namingNodeId = null, fieldErrors = emptyList()) }
        }
    }

    fun finish(id: String, draft: RouteEditorUiState) {
        val origin = sheets.lastOrNull()?.takeIf { it.id == id }?.also { sheets.removeLast() }?.before
        val previous = origin?.editingId?.takeIf { parent -> draft.nodes.any { it.id == parent } }
        val same = origin != null &&
            draft.nodes == origin.nodes &&
            draft.layout == origin.layout &&
            draft.extraPipes == origin.extraPipes
        editor.value = draft.copy(
            saved = if (same) origin.saved else draft.saved,
            editingId = previous,
            namingNodeId = origin?.namingNodeId?.takeIf { key ->
                key == previous && draft.nodes.none { it.parentId == key }
            },
            draftNodeIds = draft.draftNodeIds - id, fieldErrors = emptyList(),
            question = null,
        )
    }

    private fun discard(state: RouteEditorUiState, node: RuleNodeRecord): Boolean {
        if (state.namingNodeId == node.id && node.pipeName.isBlank()) return true
        return !node.isElseRule() && RuleSheetDismiss.shouldDiscardDraft(node.shownConditions(), node.id in state.draftNodeIds)
    }

    private fun closeEditor() {
        val state = editor.value
        val id = state.editingId ?: return
        val node = state.nodes.firstOrNull { it.id == id }
        if (node == null || discard(state, node)) {
            cancel()
        } else {
            // A completed edit may be kept as an unsaved draft. Dismiss always leaves this modal.
            finish(id, normalized(state, node))
        }
    }

    private fun normalized(state: RouteEditorUiState, node: RuleNodeRecord): RouteEditorUiState {
        val original = sheets.lastOrNull()?.before?.nodes?.firstOrNull { it.id == node.id }
        val trimmed = node.copy(
            title = if (node.title == original?.title) node.title else node.title.trim(),
            pipeName = if (node.pipeName == original?.pipeName) node.pipeName else node.pipeName.trim(),
        )
        return if (trimmed == node) state else state.copy(nodes = state.nodes.map { if (it.id == node.id) trimmed else it })
    }

    private fun ready(state: RouteEditorUiState, node: RuleNodeRecord): Boolean {
        val issues = when {
            state.namingNodeId == node.id && node.pipeName.isBlank() -> listOf(RuleSheetGate.PIPE_REQUIRED)
            node.isElseRule() || node.id in androidInactiveRuleIds(state.nodes) -> emptyList()
            else -> {
                val conditions = node.shownConditions()
                RuleSheetGate.errors(conditions).ifEmpty {
                    RouteCompiler.validateConditions(node.id, conditions).map { it.message }
                }
            }
        }
        if (issues.isNotEmpty()) editor.update { it.copy(fieldErrors = issues) }
        return issues.isEmpty()
    }

    private fun doneEditor() {
        val state = editor.value
        val id = state.editingId ?: return
        val node = state.nodes.firstOrNull { it.id == id } ?: return cancel()
        if (ready(state, node)) finish(id, normalized(state, node))
    }
}
