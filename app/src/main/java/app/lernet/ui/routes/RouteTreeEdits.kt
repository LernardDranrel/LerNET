package app.lernet.ui.routes

import app.lernet.config.parse.newId
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.routing.ConditionCodec
import app.lernet.routing.MatchJoin
import app.lernet.routing.RouteAction
import app.lernet.routing.RouteElse
import app.lernet.routing.RouteTree
import app.lernet.routing.RuleConditions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** All edits to the tree preserve the single Otherwise rule and reject stale moves. */
internal class RouteTreeEdits(
    private val editor: MutableStateFlow<RouteEditorUiState>,
    private val sheets: RouteSheets,
) {
    fun handle(intent: RouteEditorIntent.Tree) {
        when (intent) {
            is RouteEditorIntent.Toggle -> toggle(intent.id)
            is RouteEditorIntent.Move -> move(intent.id, intent.delta)
            is RouteEditorIntent.Update -> updateNode(intent.node)
            is RouteEditorIntent.Duplicate -> duplicate(intent.id)
            is RouteEditorIntent.AddChild -> addChild(intent.parentId, intent.elseRule)
            is RouteEditorIntent.RequestDelete -> requestDelete(intent.id)
            is RouteEditorIntent.Reparent -> reparent(intent.id, intent.parentId)
            is RouteEditorIntent.ReorderSiblings -> reorderSiblings(intent.parentId, intent.orderedIds)
            is RouteEditorIntent.PlaceOrphan -> dropOrphan(intent.id, intent.parentId, intent.displaced)
            RouteEditorIntent.RepairElse -> editor.update { it.repairElse(::newId) }
        }
    }

    private fun toggle(id: String) {
        editor.update { state ->
            val nodes = state.nodes.map { node ->
                if (node.id == id && !node.isElseRule()) node.copy(enabled = !node.enabled) else node
            }
            state.copy(nodes = nodes, saved = false)
        }
    }

    private fun updateNode(node: RuleNodeRecord) {
        editor.update { state ->
            val existing = state.nodes.firstOrNull { it.id == node.id } ?: return@update state
            if (existing == node) return@update state
            val next = state.nodes.map { if (it.id == node.id) node else it }
            val shapeChanged = existing.parentId != node.parentId || existing.isElseRule() != node.isElseRule()
            state.copy(
                nodes = if (shapeChanged) RouteFolders.seedMissingElse(next, state.ownerId, ::newId) else next,
                saved = false,
                fieldErrors = emptyList(),
            )
        }
    }

    private fun requestDelete(id: String) {
        val state = editor.value
        if (state.nodes.none { it.id == id }) return
        if (state.editingId == id && id in state.draftNodeIds) return sheets.cancel()
        if (state.editingId == id ||
            state.nodes.any { it.id == id && it.parentId == RouteFolders.ORPHAN } ||
            RouteFolders.deleteNeedsConfirm(state.nodes, id)
        ) {
            editor.update { it.copy(question = RouteQuestion.Delete(id)) }
        } else {
            removeNode(id)
        }
    }

    fun removeNode(id: String) {
        val state = editor.value
        if (state.nodes.none { it.id == id }) return
        val doomed = descendants(state.nodes, id) + id
        val kept = RouteFolders.restoreTerminalAfterElseDeletion(state.nodes, id).filterNot { it.id in doomed }
        val next = state.copy(
            nodes = RouteFolders.seedMissingElse(kept, state.ownerId, ::newId),
            draftNodeIds = state.draftNodeIds - doomed, layout = state.layout.withoutRules(doomed),
            canvasSelection = state.canvasSelection?.takeUnless { CanvasIds.isRule(it) && CanvasIds.ruleKey(it) in doomed },
            saved = false, fieldErrors = emptyList(),
        )
        val current = state.editingId
        if (current != null && current in doomed) sheets.finish(current, next) else editor.value = next
    }

    private fun addChild(parentId: String?, elseRule: Boolean) {
        val before = editor.value
        val state = sheets.prepareParent(before, parentId, elseRule) ?: return
        val node = createChild(state, parentId, elseRule) ?: return
        val branched = if (elseRule) {
            state.nodes.map { if (it.id == parentId) it.copy(pipeName = "") else it }
        } else {
            RouteFolders.branchPreservingOutcome(state.nodes, parentId, ::newId)
        }
        val next = RouteFolders.seedMissingElse(branched + node, state.ownerId, ::newId)
        if (!editor.validHierarchy(next)) return
        val draft = state.copy(
            nodes = next,
            draftNodeIds = if (elseRule) state.draftNodeIds else state.draftNodeIds + node.id,
            saved = false, canvasSelection = CanvasIds.rule(node.id),
            terminalRejected = false, cycleRejected = false, fieldErrors = emptyList(),
        )
        if (elseRule) editor.value = draft else sheets.begin(node.id, before, draft)
    }

    private fun createChild(state: RouteEditorUiState, parentId: String?, elseRule: Boolean): RuleNodeRecord? {
        val parent = state.nodes.firstOrNull { it.id == parentId }
        if (parentId != null && parent == null) {
            editor.update { it.copy(terminalRejected = true, cycleRejected = false) }
            return null
        }
        val ownerId = state.ownerId
        val siblings = state.nodes.filter { it.parentId == parentId }
        if (elseRule && siblings.any { it.isElseRule() }) {
            editor.update { it.copy(fieldErrors = listOf("else: ${RouteElse.EXTRA}")) }
            return null
        }
        val sortIndex = if (elseRule) {
            siblings.size
        } else {
            siblings.count { !it.isElseRule() }
        }
        return RuleNodeRecord(
            id = newId(),
            profileId = ownerId,
            parentId = parentId,
            enabled = true,
            sortIndex = sortIndex,
            action = if (elseRule) parent?.action ?: "proxy" else RouteAction.PROXY.name.lowercase(),
            apps = emptyList(),
            domains = emptyList(),
            domainSuffixes = emptyList(),
            ipCidrs = emptyList(),
            geoip = emptyList(),
            pipeName = if (elseRule) parent?.pipeName.orEmpty() else "",
            blocksJson = if (elseRule) {
                ""
            } else {
                ConditionCodec.encode(RuleConditions(MatchJoin.OR, emptyList()))
            },
        )
    }

    private fun duplicate(id: String) {
        val state = editor.value
        if (state.routesLocked || state.editingId != null) return
        val src = state.nodes.firstOrNull { it.id == id } ?: return
        if (src.isElseRule()) {
            editor.update { it.copy(fieldErrors = listOf("else: ${RouteElse.EXTRA}")) }
            return
        }
        val branch = descendants(state.nodes, id) + id
        val ids = branch.associateWith { newId() }
        val rank = state.nodes.count { it.parentId == src.parentId && !it.isElseRule() }
        val copies = state.nodes.filter { it.id in branch }.map { item ->
            if (item.id == id) {
                item.copy(
                    id = ids.getValue(id), sortIndex = rank,
                    title = item.title.takeIf(String::isNotBlank)?.let { "$it · копия" }.orEmpty()
                )
            } else {
                item.copy(id = ids.getValue(item.id), parentId = ids.getValue(checkNotNull(item.parentId)))
            }
        }
        val key = ids.getValue(id)
        sheets.begin(
            key, state,
            state.copy(
                nodes = RouteFolders.seedMissingElse(state.nodes + copies, state.ownerId, ::newId),
                draftNodeIds = state.draftNodeIds + key, saved = false, canvasSelection = CanvasIds.rule(key),
            )
        )
    }

    private fun move(id: String, delta: Int) {
        if (editor.value.routesLocked) return
        val nodes = editor.value.nodes
        val current = nodes.firstOrNull { it.id == id } ?: return
        val siblings = RouteFolders.children(nodes, current.parentId)
        val index = siblings.indexOfFirst { it.id == id }
        val swapWith = siblings.getOrNull(index + delta)
        if (current.isElseRule() || swapWith == null || swapWith.isElseRule()) return
        reorderSiblings(current.parentId, movedIds(siblings.map { it.id }, index, index + delta))
    }

    fun reparent(id: String, parentId: String?) {
        val nodes = editor.value.nodes
        val node = nodes.firstOrNull { it.id == id } ?: return
        if (node.parentId == parentId || editor.value.routesLocked) return
        when {
            parentId != null && nodes.none { it.id == parentId } ->
                editor.update { it.copy(terminalRejected = true, cycleRejected = false) }
            RouteTree.wouldCycle(nodes.associate { it.id to it.parentId }, id, parentId) ->
                editor.update { it.copy(cycleRejected = true, terminalRejected = false) }
            else -> commitReparent(nodes, id, parentId)
        }
    }

    private fun commitReparent(nodes: List<RuleNodeRecord>, id: String, parentId: String?) {
        val moving = nodes.firstOrNull { it.id == id } ?: return
        if (elseParentTaken(nodes, moving, parentId)) {
            editor.update { it.copy(fieldErrors = listOf("else: ${RouteElse.EXTRA}")) }
            return
        }
        val siblings = nodes.filter { it.parentId == parentId && it.id != id }
        val sort = (siblings.maxOfOrNull { it.sortIndex } ?: -1) + 1
        val extra = if (moving.isElseRule()) setOf(moving.parentId) else emptySet()
        val state = editor.value
        val base = if (moving.isElseRule()) nodes else RouteFolders.branchPreservingOutcome(nodes, parentId, ::newId)
        val moved = base.map { node ->
            if (node.id == id) node.copy(parentId = parentId, sortIndex = sort) else node
        }
        val next = RouteFolders.seedMissingElse(moved, state.ownerId, ::newId, extra)
        if (!editor.validHierarchy(next)) return
        editor.value = state.copy(
            nodes = next, saved = false, cycleRejected = false, terminalRejected = false, fieldErrors = emptyList(),
        )
    }

    private fun elseParentTaken(
        nodes: List<RuleNodeRecord>,
        moving: RuleNodeRecord,
        parentId: String?,
    ): Boolean {
        if (!moving.isElseRule()) return false
        return nodes.any { it.parentId == parentId && it.id != moving.id && it.isElseRule() }
    }

    private fun dropOrphan(id: String, parent: String?, displaced: String?) {
        val state = editor.value
        if (!state.boardEditable) return
        val node = state.nodes.firstOrNull { it.id == id && it.parentId == RouteFolders.ORPHAN } ?: return
        val proposed = adoption(state, node, parent, displaced) ?: return
        if (!editor.validHierarchy(proposed)) return
        editor.value = state.copy(
            nodes = proposed, orphansOpen = false, saved = false, terminalRejected = false, cycleRejected = false,
            canvasSelection = CanvasIds.rule(id), fieldErrors = emptyList(),
        )
    }

    private fun adoption(
        state: RouteEditorUiState,
        node: RuleNodeRecord,
        parent: String?,
        displaced: String?,
    ): List<RuleNodeRecord>? {
        val attached = RouteFolders.attached(state.nodes)
        if (parent != null && attached.none { it.id == parent }) {
            editor.value = state.copy(fieldErrors = listOf("Вложить правило можно только в действующую часть схемы."))
            return null
        }
        val fallback = if (node.isElseRule()) attached.singleOrNull { it.parentId == parent && it.isElseRule() } else null
        // Never evict an unseen «Иначе» or let the caller replace a different branch by stale ID.
        if (fallback?.id != displaced || node.isElseRule() && parent != null && fallback == null) {
            editor.value = state.copy(fieldErrors = listOf("Место изменилось. Выберите ветку ещё раз."), orphansOpen = false)
            return null
        }
        val base = if (fallback == null) {
            state.nodes
        } else {
            state.nodes.map {
                if (it.id == fallback.id) it.copy(parentId = RouteFolders.ORPHAN) else it
            }
        }
        return RouteFolders.adopt(base, node.id, parent, state.ownerId, ::newId)
    }

    private fun reorderSiblings(parentId: String?, orderedIds: List<String>) {
        if (editor.value.routesLocked) return
        if (rejectsChildren(parentId)) {
            editor.update { it.copy(terminalRejected = true, cycleRejected = false) }
            return
        }
        val indexOf = orderedIds.withIndex().associate { it.value to it.index }
        editor.update { state ->
            val moved = state.nodes.map { node ->
                val index = indexOf[node.id]
                val inFolder = node.parentId == parentId
                if (index != null && inFolder) node.copy(parentId = parentId, sortIndex = index) else node
            }
            state.copy(
                nodes = RouteFolders.seedMissingElse(moved, state.ownerId, ::newId),
                saved = false,
                terminalRejected = false,
                fieldErrors = emptyList(),
            )
        }
    }

    private fun rejectsChildren(parentId: String?): Boolean {
        if (parentId == null) return false
        val parent = editor.value.nodes.firstOrNull { it.id == parentId } ?: return true
        return !parent.canAdoptChild()
    }
}

internal fun descendants(nodes: List<RuleNodeRecord>, id: String) =
    RouteTree.descendants(nodes, id, RuleNodeRecord::id, RuleNodeRecord::parentId)

internal fun MutableStateFlow<RouteEditorUiState>.validHierarchy(nodes: List<RuleNodeRecord>): Boolean {
    val issue = RouteTree.hierarchyError(nodes, RuleNodeRecord::id, RuleNodeRecord::parentId) ?: return true
    update { it.copy(fieldErrors = listOf(issue.message)) }
    return false
}
