package app.lernet.ui.routes

import app.lernet.config.parse.newId
import app.lernet.config.repo.RuleNodeRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** A wire can only attach to a current terminal. Revalidate it after any confirmation. */
internal class RouteWireEdits(
    private val editor: MutableStateFlow<RouteEditorUiState>,
    private val tree: RouteTreeEdits,
) {
    fun handle(intent: RouteEditorIntent.Wire) {
        when (intent) {
            is RouteEditorIntent.SelectEdge -> editor.update { state ->
                val valid = intent.edge?.takeIf { it in SchemaEdges.edges(RouteFolders.attached(state.nodes)) }
                state.copy(selectedEdge = valid)
            }
            is RouteEditorIntent.RequestBreakEdge -> requestBreakEdge(intent)
            is RouteEditorIntent.Join -> join(intent.link)
            is RouteEditorIntent.AddPipe -> addPipe(intent.name)
            is RouteEditorIntent.RemovePipe -> removePipe(intent.name)
            is RouteEditorIntent.Detach -> detach(intent.id)
            is RouteEditorIntent.RequestOutcome -> requestOutcome(intent.id, intent.choice)
        }
    }

    private fun addPipe(raw: String) {
        if (editor.value.routesLocked) return
        val name = raw.trim()
        if (name.isEmpty()) return
        editor.update { state ->
            if (name in state.extraPipes) state else state.keepingPipe(name).copy(saved = false)
        }
    }

    private fun RouteEditorUiState.keepingPipe(name: String): RouteEditorUiState {
        val pipes = (extraPipes + name).distinct()
        val key = CanvasIds.pipe(name)
        return copy(
            extraPipes = pipes,
            layout = if (key in layout) layout else layout + (key to CanvasPoint(620f, 36f + 170f * pipes.indexOf(name))),
        )
    }

    private fun removePipe(name: String) {
        editor.update { state ->
            if (name !in state.extraPipes || channelSources(state.nodes, name).isNotEmpty()) return@update state
            state.copy(
                extraPipes = state.extraPipes - name,
                canvasSelection = state.canvasSelection?.takeUnless { it == CanvasIds.pipe(name) },
                layout = state.layout - CanvasIds.pipe(name) - CanvasIds.pin(CanvasIds.pipe(name)),
                saved = false,
            )
        }
    }

    /** Accept only an actual gesture's two endpoints. Re-read the current tree at commit time. */
    private fun join(link: CanvasLink) {
        val state = editor.value
        if (state.question != null || state.editingId != null) return
        val attached = RouteFolders.attached(state.nodes)
        val from = link.fromId
        val to = link.toId
        val source = from.takeIf(CanvasIds::isRule)?.let(CanvasIds::ruleKey)
        if (from != CanvasIds.ROOT && attached.none { it.id == source }) return
        when {
            CanvasIds.isRule(to) -> joinChild(attached, source, CanvasIds.ruleKey(to))
            CanvasIds.isPipe(to) -> joinPipe(attached, source, CanvasIds.pipeKey(to))
        }
    }

    private fun joinChild(attached: List<RuleNodeRecord>, source: String?, id: String) {
        val child = attached.firstOrNull { it.id == id } ?: return
        if (child.parentId == source) return
        if (child.isElseRule()) {
            editor.update { it.copy(fieldErrors = listOf("Для переноса «Иначе» сначала снимите связь с его родителем.")) }
        } else {
            tree.reparent(child.id, source)
        }
    }

    private fun joinPipe(attached: List<RuleNodeRecord>, source: String?, name: String) {
        val state = editor.value
        if (name !in CanvasGraph.pipeNames(attached, state.extraPipes)) return
        val node = attached.firstOrNull { it.id == source } ?: return
        if (attached.any { it.parentId == source }) {
            editor.value = state.copy(
                fieldErrors = listOf("Соединение можно назначить только конечному правилу. Выберите одну из дочерних веток.")
            )
            return
        }
        val proxy = node.action.equals("proxy", true)
        if (proxy && node.pipeName == name) return
        val request = PendingWire(node, name)
        if (!proxy || node.pipeName.isNotBlank()) {
            editor.value = state.copy(question = RouteQuestion.Join(request))
        } else {
            connectPipe(request)
        }
    }

    fun connectPipe(change: PendingWire) {
        val state = editor.value
        val attached = RouteFolders.attached(state.nodes)
        val node = change.before
        if (node !in attached ||
            attached.any { it.parentId == node.id } ||
            change.channel !in CanvasGraph.pipeNames(attached, state.extraPipes)
        ) {
            editor.value = state.copy(question = null, fieldErrors = listOf("Схема изменилась. Выберите соединение ещё раз."))
            return
        }
        val base = if (node.pipeName.isNotBlank() && node.action.equals("proxy", true)) {
            state.keepingPipe(node.pipeName)
        } else {
            state
        }
        editor.value = base.copy(
            nodes = state.nodes.map { if (it.id == node.id) it.copy(action = "proxy", pipeName = change.channel) else it },
            selectedEdge = null, question = null, saved = false,
            fieldErrors = emptyList(), cycleRejected = false, terminalRejected = false,
        )
    }

    private fun requestOutcome(id: String, choice: OutcomeChoice) {
        val state = editor.value
        if (state.routesLocked) return
        val node = state.nodes.firstOrNull { it.id == id } ?: return
        val children = if (choice == OutcomeChoice.FORK) 0 else descendants(state.nodes, id).size
        val channel = if (choice == OutcomeChoice.NAMED || choice == OutcomeChoice.FORK) "" else node.pipeName.trim()
        if (children == 0 && channel.isEmpty()) {
            applyOutcome(id, choice)
        } else {
            editor.value = state.copy(question = RouteQuestion.Outcome(PendingOutcome(id, choice, children, channel)))
        }
    }

    fun confirmOutcome(keepBranch: Boolean) {
        val pending = editor.value.pendingOutcome ?: return
        applyOutcome(pending.nodeId, pending.choice, keepBranch && pending.children > 0)
    }

    private fun applyOutcome(id: String, choice: OutcomeChoice, keepBranch: Boolean = false) {
        val state = editor.value
        val node = state.nodes.firstOrNull { it.id == id } ?: return
        val doomed = if (choice != OutcomeChoice.FORK && !keepBranch) descendants(state.nodes, id) else emptySet()
        val base = when {
            choice == OutcomeChoice.FORK -> RouteFolders.branchPreservingOutcome(state.nodes, id, ::newId)
            keepBranch -> {
                // Only the root needs a new id. Descendant ids, conditions, positions and Else stay together.
                val copy = node.copy(
                    id = newId(), parentId = RouteFolders.ORPHAN,
                    sortIndex = state.nodes.count { it.parentId == RouteFolders.ORPHAN }
                )
                state.nodes.map { if (it.parentId == id) it.copy(parentId = copy.id) else it } + copy
            }
            else -> state.nodes
        }
        val edited = node.withChoice(choice)
        val kept = base.filterNot { it.id in doomed }.map { if (it.id == id) edited else it }
        val withElse = if (choice == OutcomeChoice.FORK) {
            RouteFolders.seedMissingElse(kept, state.ownerId, ::newId, setOf(id))
        } else {
            RouteFolders.pinElseLast(kept)
        }
        if (!editor.validHierarchy(withElse)) {
            editor.update { it.copy(question = null) }
            return
        }
        val naming = if (choice == OutcomeChoice.NAMED) id else null
        editor.update { current ->
            val preserved = if (node.pipeName.isNotBlank() &&
                choice != OutcomeChoice.FORK &&
                edited.pipeName != node.pipeName
            ) {
                current.keepingPipe(node.pipeName)
            } else {
                current
            }
            preserved.copy(
                nodes = withElse,
                layout = preserved.layout.withoutRules(doomed),
                draftNodeIds = preserved.draftNodeIds - doomed,
                saved = false,
                question = null,
                namingNodeId = naming,
                fieldErrors = emptyList(),
                terminalRejected = false,
                editingId = preserved.editingId?.takeUnless { edit -> edit in doomed },
            )
        }
    }

    private fun requestBreakEdge(request: RouteEditorIntent.RequestBreakEdge) {
        val edge = request.edge
        val current = editor.value
        val selected = request.requireSelection || current.selectedEdge != null
        if (!current.boardEditable || (selected && current.selectedEdge != edge)) return
        if (edge !in SchemaEdges.edges(RouteFolders.attached(current.nodes))) return
        when (SchemaEdges.confirmBeforeBreak(editor.value.nodes, edge)) {
            EdgeConfirm.NONE -> applyBreak(edge)
            EdgeConfirm.ELSE, EdgeConfirm.PIPE -> editor.update {
                it.copy(question = RouteQuestion.Unplug(edge), selectedEdge = edge)
            }
        }
    }

    fun confirmBreakEdge() {
        val edge = editor.value.confirmEdge ?: return
        if (edge in SchemaEdges.edges(RouteFolders.attached(editor.value.nodes))) {
            applyBreak(edge)
        } else {
            editor.update { it.copy(question = null, selectedEdge = null) }
        }
    }

    private fun applyBreak(edge: SchemaEdge) {
        when (edge.kind) {
            SchemaEdgeKind.TREE -> {
                val id = edge.toId.takeIf(CanvasIds::isRule)?.let(CanvasIds::ruleKey) ?: return
                detach(id)
            }
            SchemaEdgeKind.PIPE -> releasePipe(edge)
        }
    }

    private fun releasePipe(edge: SchemaEdge) {
        if (editor.value.routesLocked) return
        val id = edge.fromId.takeIf(CanvasIds::isRule)?.let(CanvasIds::ruleKey) ?: return
        editor.update { state ->
            val name = state.nodes.firstOrNull { it.id == id }?.pipeName?.trim().orEmpty()
            val base = if (name.isEmpty()) state else state.keepingPipe(name)
            base.copy(
                nodes = SchemaEdges.afterPipeBreak(state.nodes, id),
                selectedEdge = null,
                question = null,
                saved = false,
            )
        }
    }

    private fun detach(id: String) {
        if (editor.value.routesLocked) return
        editor.update { state ->
            state.copy(
                nodes = SchemaEdges.afterTreeBreak(state.nodes, state.ownerId, id, ::newId),
                selectedEdge = null,
                canvasSelection = null,
                question = null,
                saved = false,
            )
        }
    }
}

private fun RuleNodeRecord.withChoice(choice: OutcomeChoice): RuleNodeRecord = when (choice) {
    OutcomeChoice.AUTO -> copy(action = "proxy", pipeName = "")
    OutcomeChoice.NAMED -> copy(action = "proxy")
    OutcomeChoice.FORK -> copy(pipeName = "")
    OutcomeChoice.DIRECT -> copy(action = "direct", pipeName = "")
    OutcomeChoice.BLOCK -> copy(action = "block", pipeName = "")
}
