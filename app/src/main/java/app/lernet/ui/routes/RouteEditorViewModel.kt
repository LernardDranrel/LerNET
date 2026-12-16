package app.lernet.ui.routes

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lernet.config.parse.newId
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.repo.EditedRoutes
import app.lernet.config.repo.RouteEditConflict
import app.lernet.config.repo.RouteOwners
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.config.repo.toRuleRecord
import app.lernet.config.repo.toTransferRule
import app.lernet.config.transfer.InvalidScheme
import app.lernet.config.transfer.RouteScheme
import app.lernet.config.transfer.SchemeIssue
import app.lernet.config.transfer.TransferBoard
import app.lernet.engine.AppliedRoutes
import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionState
import app.lernet.engine.RunMode
import app.lernet.engine.SimplePathOrigin
import app.lernet.engine.pathOrigin
import app.lernet.engine.redact.LerNetLog
import app.lernet.engine.toRuleNode
import app.lernet.routing.ConditionCodec
import app.lernet.routing.MatchJoin
import app.lernet.routing.RouteAction
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RouteElse
import app.lernet.routing.RouteHistory
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RouteStep
import app.lernet.routing.RouteSteps
import app.lernet.routing.RouteTree
import app.lernet.routing.RuleConditions
import app.lernet.routing.RuleNode
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PendingWire(val before: RuleNodeRecord, val channel: String)

data class RouteApplyTarget(val name: String, val mode: RunMode)
enum class RouteSaveNote { NETWORK_UNAVAILABLE, SOURCE_CHANGED }

/** Different visits to the same question have different identities, including after a quick cancel and reopen. */
sealed class RouteQuestion {
    class Apply(val target: RouteApplyTarget) : RouteQuestion()
    class Delete(val id: String) : RouteQuestion()
    class Unplug(val edge: SchemaEdge) : RouteQuestion()
    class Join(val wire: PendingWire) : RouteQuestion()
    class Outcome(val change: PendingOutcome) : RouteQuestion() {
        fun keepBranch() = RouteEditorIntent.Answer(this, RouteAnswer.KEEP_BRANCH)
    }

    fun accept() = RouteEditorIntent.Answer(this, RouteAnswer.ACCEPT)
    fun dismiss() = RouteEditorIntent.Answer(this, RouteAnswer.DISMISS)
}

enum class RouteAnswer { ACCEPT, DISMISS, KEEP_BRANCH }

data class RouteEditorUiState(
    val ownerId: String,
    val profileName: String = "",
    val nodes: List<RuleNodeRecord> = emptyList(),
    val fieldErrors: List<String> = emptyList(),
    val saved: Boolean = false,
    val saving: Boolean = false,
    val question: RouteQuestion? = null,
    val saveNote: RouteSaveNote? = null,
    val loading: Boolean = true,
    val editingId: String? = null,
    val draftNodeIds: Set<String> = emptySet(),
    val editorChanged: Boolean = false,
    val cycleRejected: Boolean = false,
    val terminalRejected: Boolean = false,
    val linkEpoch: Int = 0,
    val layout: Map<String, CanvasPoint> = emptyMap(),
    val extraPipes: List<String> = emptyList(),
    val canvasSelection: String? = null,
    val selectedEdge: SchemaEdge? = null,
    val orphansOpen: Boolean = false,
    val namingNodeId: String? = null,
    val routesLocked: Boolean = false,
    val routingOwnerGroupName: String? = null,
    val routingOwnerGroupId: String? = null,
    val steps: RouteSteps = RouteSteps(),
) {
    val applyTarget get() = (question as? RouteQuestion.Apply)?.target
    val applyPrompt get() = question is RouteQuestion.Apply
    val confirmDeleteId get() = (question as? RouteQuestion.Delete)?.id
    val confirmEdge get() = (question as? RouteQuestion.Unplug)?.edge
    val pendingWire get() = (question as? RouteQuestion.Join)?.wire
    val pendingOutcome get() = (question as? RouteQuestion.Outcome)?.change

    internal fun repairElse(newId: () -> String): RouteEditorUiState {
        if (routesLocked || editingId != null || !RouteFolders.elseNeedsRepair(fieldErrors)) return this
        val seeded = RouteFolders.seedMissingElse(nodes, ownerId, newId)
        val ordered = seeded.map { it.copy(profileId = ownerId) }
        val compiled = RouteCompiler.compile(ordered.map { it.toRuleNode() }, RoutePlatform.ANDROID)
        return copy(
            nodes = ordered,
            fieldErrors = compiled.errors.map { "${it.field}: ${it.message}" },
            saved = saved && nodes == ordered,
        )
    }
}

sealed class RouteEditorIntent {
    data class AddChild(val parentId: String?, val elseRule: Boolean = false) : RouteEditorIntent()

    data class RequestDelete(val id: String) : RouteEditorIntent()

    class Answer internal constructor(val question: RouteQuestion, val choice: RouteAnswer) : RouteEditorIntent()

    data class Toggle(val id: String) : RouteEditorIntent()

    data class Move(val id: String, val delta: Int) : RouteEditorIntent()

    data class Update(val node: RuleNodeRecord) : RouteEditorIntent()

    data class Duplicate(val id: String) : RouteEditorIntent()

    data class Edit(val id: String) : RouteEditorIntent()

    data object CloseEditor : RouteEditorIntent()
    data object CancelEditor : RouteEditorIntent()

    /** Done in the sheet: validate conditions; stay open if the gate fails. */
    data object DoneEditor : RouteEditorIntent()

    data class History(val step: RouteStep) : RouteEditorIntent()

    data object Save : RouteEditorIntent()
    data class SaveAndOpen(val owner: String) : RouteEditorIntent()

    data object RepairElse : RouteEditorIntent()

    data class Reparent(val id: String, val parentId: String?) : RouteEditorIntent()

    data class PinNode(val key: String, val point: CanvasPoint) : RouteEditorIntent()
    data class ClearPins(val owner: String?, val pins: Map<String, CanvasPoint>) : RouteEditorIntent()
    data class SetLayout(val layout: Map<String, CanvasPoint>) : RouteEditorIntent()

    data class Join(val link: CanvasLink) : RouteEditorIntent()
    data class AddPipe(val name: String) : RouteEditorIntent()

    data class RemovePipe(val name: String) : RouteEditorIntent()

    data class ReorderSiblings(val parentId: String?, val orderedIds: List<String>) : RouteEditorIntent()

    data class SelectCanvas(val id: String?) : RouteEditorIntent()

    data class SelectEdge(val edge: SchemaEdge?) : RouteEditorIntent()

    data class RequestBreakEdge(val edge: SchemaEdge, val requireSelection: Boolean = false) : RouteEditorIntent()

    data object OpenOwnerGroup : RouteEditorIntent()
    data object RetryOpen : RouteEditorIntent()

    data class Detach(val id: String) : RouteEditorIntent()

    data class SetOrphansOpen(val open: Boolean) : RouteEditorIntent()

    data class PlaceOrphan(val id: String, val parentId: String?, val displaced: String? = null) : RouteEditorIntent()

    data class RequestOutcome(val id: String, val choice: OutcomeChoice) : RouteEditorIntent()
}

enum class OutcomeChoice {
    AUTO,
    NAMED,
    FORK,
    DIRECT,
    BLOCK,
}

data class PendingOutcome(val nodeId: String, val choice: OutcomeChoice, val children: Int, val channel: String)

sealed class RouteEditorEvent {
    data object Leave : RouteEditorEvent()

    data class OpenOwner(val owner: String) : RouteEditorEvent()
}

@HiltViewModel
class RouteEditorViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: ConfigRepository,
    private val controller: ConnectionController,
) : ViewModel() {
    private data class ApplyRequest(
        val profileId: String,
        val origin: SimplePathOrigin,
        val revision: EditedRoutes,
        val nextOwner: String?,
    )
    private var pendingApply: ApplyRequest? = null
    private var applyWatch: Job? = null
    private var loadedRevision: EditedRoutes? = null
    private data class Board(
        val nodes: List<RuleNodeRecord>,
        val pins: Map<String, CanvasPoint>,
        val channels: List<String>,
        val newIds: Set<String>,
        val saved: Boolean,
    )
    private val history = RouteHistory<Board>()
    private fun RouteEditorUiState.board() = Board(nodes, layout, extraPipes, draftNodeIds, saved)
    private val navOwnerId: String = checkNotNull(savedStateHandle["profileId"])
    private val _state = MutableStateFlow(RouteEditorUiState(ownerId = navOwnerId))
    val state: StateFlow<RouteEditorUiState> = _state.asStateFlow()

    // A completed save must survive the short interval without a collector during rotation.
    private val navigation = Channel<RouteEditorEvent>(Channel.CONFLATED)
    val events = navigation.receiveAsFlow()

    private fun finish(owner: String? = null) {
        navigation.trySend(if (owner == null) RouteEditorEvent.Leave else RouteEditorEvent.OpenOwner(owner))
    }

    init {
        open()
    }

    private fun open() {
        history.clear()
        _state.update { it.copy(loading = true, routesLocked = false, fieldErrors = emptyList()) }
        viewModelScope.launch {
            try {
                load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update {
                    it.copy(
                        loading = false, saved = true, routesLocked = true,
                        fieldErrors = listOf("Не удалось открыть схему. Возможно, источник удалён или перемещён в папку.")
                    )
                }
            }
        }
    }

    fun onIntent(intent: RouteEditorIntent) {
        val current = _state.value
        if (current.saving || current.loading) return
        // Queued clicks behind a dialog and answers from a previous dialog can both arrive late.
        if (intent is RouteEditorIntent.Answer) {
            if (intent.question !== current.question) return
        } else if (current.question != null) {
            return
        }
        if (current.routesLocked && intent != RouteEditorIntent.RetryOpen && intent != RouteEditorIntent.OpenOwnerGroup) return
        val before = sheets.firstOrNull()?.before ?: current
        when (intent) {
            is RouteEditorIntent.History -> {
                if (current.editingId == null && !current.orphansOpen) {
                    restoreBoard(current, intent.step)
                }
                return
            }
            RouteEditorIntent.RetryOpen -> if (current.routesLocked) open()
            is RouteEditorIntent.AddChild -> addChild(intent.parentId, intent.elseRule)
            is RouteEditorIntent.RequestDelete -> requestDelete(intent.id)
            is RouteEditorIntent.Answer -> answer(intent.question, intent.choice)
            is RouteEditorIntent.Toggle,
            is RouteEditorIntent.Move,
            is RouteEditorIntent.Update,
            is RouteEditorIntent.Duplicate,
            -> onMutateIntent(intent)
            is RouteEditorIntent.Edit,
            RouteEditorIntent.CloseEditor,
            RouteEditorIntent.CancelEditor,
            RouteEditorIntent.DoneEditor,
            is RouteEditorIntent.Reparent,
            -> onEditorIntent(intent)
            RouteEditorIntent.Save -> save()
            is RouteEditorIntent.SaveAndOpen -> save(intent.owner)
            RouteEditorIntent.RepairElse -> repairElse()
            is RouteEditorIntent.PinNode -> _state.update { state ->
                val exists = intent.key == CanvasIds.ROOT ||
                    state.nodes.any { CanvasIds.rule(it.id) == intent.key } ||
                    CanvasGraph.pipeNames(state.nodes, state.extraPipes).any { CanvasIds.pipe(it) == intent.key }
                if (!exists || state.routesLocked || state.saving || !intent.point.isValid()) {
                    state
                } else {
                    state.copy(layout = state.layout + (CanvasIds.pin(intent.key) to intent.point), saved = false)
                }
            }
            is RouteEditorIntent.ClearPins -> _state.update { state ->
                if (state.routesLocked ||
                    state.saving ||
                    state.ownerId != intent.owner ||
                    state.layout.filterKeys { it.startsWith("pin:") } != intent.pins
                ) {
                    state
                } else {
                    state.copy(layout = state.layout - intent.pins.keys, saved = false)
                }
            }
            is RouteEditorIntent.SetLayout -> _state.update { state ->
                val validIds = buildSet {
                    add(CanvasIds.AXIS)
                    add(CanvasIds.ROOT)
                    add(CanvasIds.SYSTEM)
                    state.nodes.forEach { add(CanvasIds.rule(it.id)) }
                    CanvasGraph.pipeNames(state.nodes, state.extraPipes).forEach { add(CanvasIds.pipe(it)) }
                }
                val savedPipes = state.layout.filterKeys { id ->
                    CanvasIds.isPipe(id) && CanvasIds.pipeKey(id) in state.extraPipes
                }
                val parked = state.layout.filterKeys { CanvasIds.isRule(it) && it in validIds && it !in intent.layout }
                state.copy(
                    layout = parked + savedPipes + intent.layout.filterKeys { it in validIds } + state.layout.filterKeys {
                        it.startsWith("pin:") && it.removePrefix("pin:") in validIds
                    }
                )
            }
            is RouteEditorIntent.Join -> join(intent.link)
            is RouteEditorIntent.AddPipe -> addPipe(intent.name)
            is RouteEditorIntent.RemovePipe -> removePipe(intent.name)
            is RouteEditorIntent.ReorderSiblings -> reorderSiblings(intent.parentId, intent.orderedIds)
            is RouteEditorIntent.SelectCanvas -> _state.update { it.copy(canvasSelection = intent.id, selectedEdge = null) }
            is RouteEditorIntent.SelectEdge,
            is RouteEditorIntent.RequestBreakEdge,
            -> onEdgeIntent(intent)
            RouteEditorIntent.OpenOwnerGroup -> openOwnerGroup()
            is RouteEditorIntent.Detach,
            is RouteEditorIntent.SetOrphansOpen,
            is RouteEditorIntent.PlaceOrphan,
            -> onFolderIntent(intent)
            is RouteEditorIntent.RequestOutcome -> requestOutcome(intent.id, intent.choice)
        }
        val sheet = sheets.lastOrNull()
        _state.update { next ->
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
        // A nested edit contributes one step only when its outermost sheet is accepted.
        if (intent != RouteEditorIntent.Save && intent !is RouteEditorIntent.SaveAndOpen && !current.routesLocked) {
            recordBoard(before, automatic = intent is RouteEditorIntent.SetLayout)
        }
    }

    private fun recordBoard(before: RouteEditorUiState, automatic: Boolean = false) {
        val after = _state.value
        if (after.editingId != null ||
            before.editingId != null ||
            after.saving ||
            after.loading ||
            after.ownerId != before.ownerId ||
            after.routesLocked
        ) {
            return
        }
        val from = before.board()
        val to = after.board()
        if (from == to) return
        if (automatic || from.copy(saved = to.saved) == to) history.amend(from, to) else history.record(from, to)
        _state.update { it.copy(steps = history.steps(to), saveNote = null) }
    }

    private fun restoreBoard(current: RouteEditorUiState, step: RouteStep) {
        val version = history.move(current.board(), step)
        if (version == null) {
            _state.value = current.copy(steps = history.steps(current.board()))
            return
        }
        _state.value = current.copy(
            nodes = version.nodes, layout = version.pins, extraPipes = version.channels, draftNodeIds = version.newIds,
            saved = version.saved, steps = history.steps(version), saveNote = null, fieldErrors = emptyList(),
            canvasSelection = null, selectedEdge = null, cycleRejected = false, terminalRejected = false,
            editorChanged = false, namingNodeId = null, linkEpoch = current.linkEpoch + 1,
        )
    }

    private fun answer(question: RouteQuestion, choice: RouteAnswer) {
        if (choice == RouteAnswer.DISMISS) {
            if (question is RouteQuestion.Apply) {
                dismissApply()
            } else {
                _state.update { it.copy(question = null) }
            }
            return
        }
        if (choice == RouteAnswer.KEEP_BRANCH && (question !is RouteQuestion.Outcome || question.change.children == 0)) return
        when (question) {
            is RouteQuestion.Apply -> applyConnected()
            is RouteQuestion.Delete -> {
                removeNode(question.id)
                _state.update { it.copy(question = null) }
            }
            is RouteQuestion.Join -> connectPipe(question.wire)
            is RouteQuestion.Unplug -> confirmBreakEdge()
            is RouteQuestion.Outcome -> confirmOutcome(keepBranch = choice == RouteAnswer.KEEP_BRANCH)
        }
    }

    private fun onEdgeIntent(intent: RouteEditorIntent) {
        when (intent) {
            is RouteEditorIntent.SelectEdge -> _state.update { state ->
                val valid = intent.edge?.takeIf { it in SchemaEdges.edges(RouteFolders.attached(state.nodes)) }
                state.copy(selectedEdge = valid)
            }
            is RouteEditorIntent.RequestBreakEdge -> requestBreakEdge(intent)
            else -> error("not an edge intent: $intent")
        }
    }

    private fun onFolderIntent(intent: RouteEditorIntent) {
        when (intent) {
            is RouteEditorIntent.Detach -> detach(intent.id)
            is RouteEditorIntent.SetOrphansOpen -> _state.update { it.copy(orphansOpen = intent.open) }
            is RouteEditorIntent.PlaceOrphan -> dropOrphan(intent.id, intent.parentId, intent.displaced)
            else -> error("not a folder intent: $intent")
        }
    }

    suspend fun readScheme(sourceId: String): RouteScheme {
        val state = _state.value
        return withContext(Dispatchers.IO) {
            fun build(title: String, nodes: List<RuleNodeRecord>, positions: Map<String, CanvasPoint>): RouteScheme {
                val ids = nodes.mapTo(hashSetOf()) { it.id }
                val attached = positions.filterKeys { key ->
                    TransferBoard.ruleId(key)?.let(ids::contains) != false
                }
                return RouteScheme.vpn(
                    title, nodes.map { it.toTransferRule() },
                    attached
                )
            }
            if (sourceId == state.ownerId) {
                build(state.profileName, state.nodes, state.layout)
            } else {
                val (title, revision) = repository.readSchemeSource(sourceId)
                build(title, revision.nodes, CanvasGraph.decode(revision.layout))
            }
        }
    }

    suspend fun importScheme(owner: String, scheme: RouteScheme) {
        val original = _state.value
        val (nodes, layout) = withContext(Dispatchers.Default) {
            val (rules, points) = scheme.forVpnOwner(owner)
            RouteFolders.seedMissingElse(rules.map { it.toRuleRecord() }, owner, ::newId) to
                points
        }
        _state.update { current ->
            if (original != current ||
                owner != current.ownerId ||
                current.routesLocked ||
                current.saving ||
                current.loading ||
                current.question != null ||
                current.editingId != null
            ) {
                throw InvalidScheme(SchemeIssue.CHANGED)
            }
            current.copy(
                nodes = nodes, layout = layout, extraPipes = CanvasGraph.savedPipeNames(layout),
                saved = false, fieldErrors = emptyList(), draftNodeIds = emptySet(), canvasSelection = null,
                selectedEdge = null, editingId = null, linkEpoch = current.linkEpoch + 1
            )
        }
        recordBoard(original)
    }

    private suspend fun load() {
        if (RouteOwners.isGroup(navOwnerId)) {
            publishLoaded(repository.openEditedRoutes(navOwnerId))
            return
        }
        val (_, ownerGroup) = repository.routingOwnerForProfile(navOwnerId)
        if (ownerGroup != null) {
            _state.update {
                it.copy(
                    ownerId = navOwnerId,
                    profileName = repository.ownerDisplayName(navOwnerId),
                    loading = false,
                    routesLocked = true,
                    routingOwnerGroupName = ownerGroup.name,
                    routingOwnerGroupId = ownerGroup.id,
                    nodes = emptyList(),
                )
            }
            return
        }
        publishLoaded(repository.openEditedRoutes(navOwnerId))
    }

    private suspend fun publishLoaded(revision: EditedRoutes) {
        loadedRevision = revision
        history.clear()
        val loaded = revision.nodes
        val seeded = RouteFolders.seedMissingElse(loaded, navOwnerId, ::newId)
        val layout = CanvasGraph.decode(revision.layout)
        _state.update {
            it.copy(
                ownerId = navOwnerId,
                profileName = repository.ownerDisplayName(navOwnerId),
                nodes = seeded,
                draftNodeIds = emptySet(),
                loading = false,
                layout = layout,
                extraPipes = CanvasGraph.savedPipeNames(layout),
                routesLocked = false,
                routingOwnerGroupName = null,
                routingOwnerGroupId = null,
                saved = loaded.isEmpty() || seeded == loaded,
            )
        }
    }

    private fun openOwnerGroup() {
        val groupId = _state.value.routingOwnerGroupId ?: return
        finish(RouteOwners.group(groupId))
    }

    private fun onMutateIntent(intent: RouteEditorIntent) {
        when (intent) {
            is RouteEditorIntent.Toggle ->
                _state.update {
                    it.copy(
                        nodes = it.nodes.map { n -> if (n.id == intent.id && !n.isElseRule()) n.copy(enabled = !n.enabled) else n },
                        saved = false,
                    )
                }
            is RouteEditorIntent.Move -> move(intent.id, intent.delta)
            is RouteEditorIntent.Update ->
                _state.update {
                    val existing = it.nodes.firstOrNull { n -> n.id == intent.node.id } ?: return@update it
                    if (existing == intent.node) return@update it
                    val next = it.nodes.map { n -> if (n.id == intent.node.id) intent.node else n }
                    it.copy(
                        nodes = if (existing.parentId == intent.node.parentId && existing.isElseRule() == intent.node.isElseRule()) {
                            next
                        } else {
                            RouteFolders.seedMissingElse(next, it.ownerId, ::newId)
                        },
                        saved = false,
                        fieldErrors = emptyList(),
                    )
                }
            is RouteEditorIntent.Duplicate -> duplicate(intent.id)
            else -> error("not a mutate intent: $intent")
        }
    }

    /** Each modal can open a child. Undoing that child must also undo the automatic «Иначе». */
    private data class Sheet(val id: String, val before: RouteEditorUiState)
    private val sheets = ArrayDeque<Sheet>()

    private fun beginSheet(id: String, before: RouteEditorUiState, draft: RouteEditorUiState = before) {
        if (before.editingId == null) sheets.clear()
        if (draft.nodes.none { it.id == id } || sheets.any { it.id == id }) return
        sheets.addLast(Sheet(id, before.copy(saving = false, question = null)))
        _state.value = draft.copy(
            editingId = id,
            namingNodeId = id.takeIf { key ->
                draft.nodes.any { it.id == key && it.pipeName.isNotBlank() } && draft.nodes.none { it.parentId == key }
            },
            fieldErrors = emptyList(), question = null
        )
    }

    private fun cancelSheet() {
        val id = _state.value.editingId ?: return
        val first = sheets.lastOrNull()?.takeIf { it.id == id }
        if (first != null) {
            sheets.removeLast()
            _state.value = first.before
        } else {
            // A sheet opened by a validation error may have no interactive edit history.
            _state.update { it.copy(editingId = null, namingNodeId = null, fieldErrors = emptyList()) }
        }
    }

    private fun finishSheet(id: String, draft: RouteEditorUiState) {
        val origin = sheets.lastOrNull()?.takeIf { it.id == id }?.also { sheets.removeLast() }?.before
        val previous = origin?.editingId?.takeIf { parent -> draft.nodes.any { it.id == parent } }
        val same = origin != null &&
            draft.nodes == origin.nodes &&
            draft.layout == origin.layout &&
            draft.extraPipes == origin.extraPipes
        _state.value = draft.copy(
            saved = if (same) origin.saved else draft.saved,
            editingId = previous,
            namingNodeId = origin?.namingNodeId?.takeIf { key ->
                key == previous && draft.nodes.none { it.parentId == key }
            },
            draftNodeIds = draft.draftNodeIds - id, fieldErrors = emptyList(),
            question = null,
        )
    }

    private fun closeEditor() {
        val state = _state.value
        val id = state.editingId ?: return
        val node = state.nodes.firstOrNull { it.id == id }
        if (node == null ||
            (
                !node.isElseRule() &&
                    RuleSheetDismiss.shouldDiscardDraft(node.shownConditions(), id in state.draftNodeIds)
                ) ||
            (state.namingNodeId == id && node.pipeName.isBlank())
        ) {
            cancelSheet()
        } else {
            // A completed edit may be kept as an unsaved draft. Dismiss always leaves this modal.
            finishSheet(id, normalized(state, node))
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
        if (issues.isNotEmpty()) _state.update { it.copy(fieldErrors = issues) }
        return issues.isEmpty()
    }

    private fun doneEditor() {
        val state = _state.value
        val id = state.editingId ?: return
        val node = state.nodes.firstOrNull { it.id == id } ?: return cancelSheet()
        if (ready(state, node)) finishSheet(id, normalized(state, node))
    }

    private fun onEditorIntent(intent: RouteEditorIntent) {
        when (intent) {
            is RouteEditorIntent.Edit -> if (_state.value.editingId == null) beginSheet(intent.id, _state.value)
            RouteEditorIntent.CancelEditor -> cancelSheet()
            RouteEditorIntent.CloseEditor -> closeEditor()
            RouteEditorIntent.DoneEditor -> doneEditor()
            is RouteEditorIntent.Reparent -> reparent(intent.id, intent.parentId)
            else -> error("not an editor intent: $intent")
        }
    }

    private fun requestDelete(id: String) {
        val state = _state.value
        if (state.nodes.none { it.id == id }) return
        if (state.editingId == id && id in state.draftNodeIds) return cancelSheet()
        if (state.editingId == id ||
            state.nodes.any { it.id == id && it.parentId == RouteFolders.ORPHAN } ||
            RouteFolders.deleteNeedsConfirm(state.nodes, id)
        ) {
            _state.update { it.copy(question = RouteQuestion.Delete(id)) }
        } else {
            removeNode(id)
        }
    }

    private fun removeNode(id: String) {
        val state = _state.value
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
        if (current != null && current in doomed) finishSheet(current, next) else _state.value = next
    }

    private fun addChild(parentId: String?, elseRule: Boolean) {
        val before = _state.value
        if (before.routesLocked) return
        val active = before.nodes.firstOrNull { it.id == before.editingId }
        if (active != null && (active.id != parentId || elseRule || !ready(before, active))) return
        val state = if (active != null) normalized(before, active) else before
        val parent = state.nodes.firstOrNull { it.id == parentId }
        if (parentId != null && parent == null) {
            _state.update { it.copy(terminalRejected = true, cycleRejected = false) }
            return
        }
        val ownerId = state.ownerId
        val siblings = state.nodes.filter { it.parentId == parentId }
        if (elseRule && siblings.any { it.isElseRule() }) {
            _state.update { it.copy(fieldErrors = listOf("else: ${RouteElse.EXTRA}")) }
            return
        }
        val sortIndex = if (elseRule) {
            siblings.size
        } else {
            siblings.count { !it.isElseRule() }
        }
        val node = RuleNodeRecord(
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
        val branched = if (elseRule) {
            state.nodes.map { if (it.id == parentId) it.copy(pipeName = "") else it }
        } else {
            RouteFolders.branchPreservingOutcome(state.nodes, parentId, ::newId)
        }
        val next = RouteFolders.seedMissingElse(branched + node, state.ownerId, ::newId)
        if (!validHierarchy(next)) return
        val draft = state.copy(
            nodes = next,
            draftNodeIds = if (elseRule) state.draftNodeIds else state.draftNodeIds + node.id,
            saved = false, canvasSelection = CanvasIds.rule(node.id),
            terminalRejected = false, cycleRejected = false, fieldErrors = emptyList(),
        )
        if (elseRule) _state.value = draft else beginSheet(node.id, before, draft)
    }

    private fun duplicate(id: String) {
        val state = _state.value
        if (state.routesLocked || state.editingId != null) return
        val src = state.nodes.firstOrNull { it.id == id } ?: return
        if (src.isElseRule()) {
            _state.update { it.copy(fieldErrors = listOf("else: ${RouteElse.EXTRA}")) }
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
        beginSheet(
            key, state,
            state.copy(
                nodes = RouteFolders.seedMissingElse(state.nodes + copies, state.ownerId, ::newId),
                draftNodeIds = state.draftNodeIds + key, saved = false, canvasSelection = CanvasIds.rule(key),
            )
        )
    }

    private fun move(id: String, delta: Int) {
        if (_state.value.routesLocked) return
        val nodes = _state.value.nodes
        val current = nodes.firstOrNull { it.id == id } ?: return
        val siblings = RouteFolders.children(nodes, current.parentId)
        val index = siblings.indexOfFirst { it.id == id }
        val swapWith = siblings.getOrNull(index + delta)
        if (current.isElseRule() || swapWith == null || swapWith.isElseRule()) return
        reorderSiblings(current.parentId, movedIds(siblings.map { it.id }, index, index + delta))
    }

    private fun reparent(id: String, parentId: String?) {
        if (_state.value.routesLocked) return
        val node = _state.value.nodes.firstOrNull { it.id == id } ?: return
        if (node.parentId == parentId) return
        val nodes = _state.value.nodes
        // Explicit reparenting can make a terminal a branch. commitReparent keeps its channel in Else.
        if (parentId != null && nodes.none { it.id == parentId }) {
            _state.update { it.copy(terminalRejected = true, cycleRejected = false) }
            return
        }
        val parents = nodes.associate { it.id to it.parentId }
        if (RouteTree.wouldCycle(parents, id, parentId)) {
            _state.update { it.copy(cycleRejected = true, terminalRejected = false) }
            return
        }
        commitReparent(nodes, id, parentId)
    }

    private fun commitReparent(nodes: List<RuleNodeRecord>, id: String, parentId: String?) {
        val moving = nodes.firstOrNull { it.id == id } ?: return
        if (elseParentTaken(nodes, moving, parentId)) {
            _state.update { it.copy(fieldErrors = listOf("else: ${RouteElse.EXTRA}")) }
            return
        }
        val siblings = nodes.filter { it.parentId == parentId && it.id != id }
        val sort = (siblings.maxOfOrNull { it.sortIndex } ?: -1) + 1
        val extra = if (moving.isElseRule()) setOf(moving.parentId) else emptySet()
        val state = _state.value
        val base = if (moving.isElseRule()) nodes else RouteFolders.branchPreservingOutcome(nodes, parentId, ::newId)
        val moved = base.map { node ->
            if (node.id == id) node.copy(parentId = parentId, sortIndex = sort) else node
        }
        val next = RouteFolders.seedMissingElse(moved, state.ownerId, ::newId, extra)
        if (!validHierarchy(next)) return
        _state.value = state.copy(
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

    private fun save(nextOwner: String? = null) {
        val original = loadedRevision ?: return
        val edit = _state.value
        if (edit.routesLocked || edit.saving || edit.question != null || edit.editingId != null) return
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            try {
                val ownerId = edit.ownerId
                val layout = edit.layout
                val ordered = edit.nodes.map { it.copy(profileId = ownerId) }
                val inactive = androidInactiveRuleIds(ordered)
                val incomplete = ordered.filterNot { it.isElseRule() || it.id in inactive }.firstOrNull { node ->
                    RuleSheetGate.isIncomplete(node.shownConditions())
                }
                if (incomplete != null) {
                    beginSheet(incomplete.id, edit)
                    _state.update { it.copy(nodes = ordered, fieldErrors = RuleSheetGate.errors(incomplete.shownConditions())) }
                    return@launch
                }
                val compiled = withContext(Dispatchers.Default) { RouteCompiler.compile(ordered.toRouting(), RoutePlatform.ANDROID) }
                if (!compiled.isValid) {
                    _state.update { it.copy(fieldErrors = compiled.errors.map { e -> "${e.field}: ${e.message}" }, nodes = ordered) }
                    return@launch
                }
                val current = controller.snapshot.value
                val origin = current.pathOrigin(controller.intentEpoch)
                val id = current.activeProfileId
                val applies = id != null &&
                    current.state in setOf(ConnectionState.CONNECTED, ConnectionState.RECONNECTING) &&
                    withContext(Dispatchers.Default) { controller.rulesWouldChange(compiled) == true } &&
                    repository.routingOwnerForProfile(id).first == ownerId
                val saved = repository.saveEditedRoutes(original, ordered, CanvasGraph.encode(layout))
                loadedRevision = saved
                history.clear()
                val unchanged = _state.value.nodes == ordered && _state.value.layout == layout
                val offer = if (applies && unchanged && origin.live) {
                    repository.currentRouteTarget(id, saved)?.takeIf { profile ->
                        controller.ownsLivePath(origin, AppliedRoutes.source(profile))
                    }
                } else {
                    null
                }
                pendingApply = offer?.let { ApplyRequest(it.id, origin, saved, nextOwner) }
                _state.update {
                    it.copy(
                        fieldErrors = emptyList(),
                        saved = unchanged,
                        steps = RouteSteps(),
                        question = offer?.let { target -> RouteQuestion.Apply(RouteApplyTarget(target.name, current.mode)) },
                        saveNote = if (applies && unchanged && offer == null) saveNote() else null,
                        draftNodeIds = it.draftNodeIds - ordered.map { node -> node.id }.toSet(),
                    )
                }
                pendingApply?.let(::watchApply)
                if (unchanged && !applies) finish(nextOwner)
            } catch (error: CancellationException) {
                throw error
            } catch (_: RouteEditConflict) {
                _state.update {
                    it.copy(
                        saved = false,
                        fieldErrors = listOf(
                            "Источник изменился. Черновик остался здесь. Чтобы не потерять правки, сохраните его через перенос схемы и " +
                                "откройте источник заново.",
                        )
                    )
                }
            } catch (error: Exception) {
                LerNetLog.e("LerNet.RouteEditor", "save failed", error)
                _state.update { it.copy(fieldErrors = listOf("Не удалось сохранить маршруты. Изменения остались в редакторе.")) }
            } finally {
                _state.update { it.copy(saving = false) }
            }
        }
    }

    private fun saveNote() = if (controller.snapshot.value.waitingForNetwork) {
        RouteSaveNote.NETWORK_UNAVAILABLE
    } else {
        RouteSaveNote.SOURCE_CHANGED
    }

    /** Stop offering a restart as soon as the network, process or cassette behind the dialog changes. */
    private fun watchApply(request: ApplyRequest) {
        applyWatch?.cancel()
        applyWatch = viewModelScope.launch {
            controller.snapshot.map { it.pathOrigin(controller.intentEpoch) }.first { it != request.origin }
            if (pendingApply !== request) return@launch
            pendingApply = null
            _state.update { it.copy(question = null, saveNote = saveNote()) }
        }
    }

    private fun takeApply(): ApplyRequest? {
        applyWatch?.cancel()
        applyWatch = null
        return pendingApply.also { pendingApply = null }
    }

    private fun applyConnected() {
        val request = takeApply() ?: return
        _state.update { it.copy(question = null, saving = true) }
        viewModelScope.launch {
            try {
                val profile = repository.currentRouteTarget(request.profileId, request.revision)
                if (profile != null && controller.reapplyRoutes(profile, request.revision.nodes, request.origin)) {
                    finish(request.nextOwner)
                } else {
                    _state.update { it.copy(saveNote = saveNote()) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update { it.copy(fieldErrors = listOf("Схема сохранена. Проверьте подключение на пульте.")) }
            } finally {
                _state.update { it.copy(saving = false) }
            }
        }
    }

    private fun dismissApply() {
        val request = takeApply() ?: return
        _state.update { it.copy(question = null) }
        finish(request.nextOwner)
    }

    private fun addPipe(raw: String) {
        if (_state.value.routesLocked) return
        val name = raw.trim()
        if (name.isEmpty()) return
        _state.update { state ->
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
        _state.update { state ->
            if (name !in state.extraPipes || channelSources(state.nodes, name).isNotEmpty()) return@update state
            state.copy(
                extraPipes = state.extraPipes - name,
                canvasSelection = state.canvasSelection?.takeUnless { it == CanvasIds.pipe(name) },
                layout = state.layout - CanvasIds.pipe(name) - CanvasIds.pin(CanvasIds.pipe(name)),
                saved = false,
            )
        }
    }

    private fun dropOrphan(id: String, parent: String?, displaced: String?) {
        val state = _state.value
        if (state.routesLocked || state.editingId != null) return
        val node = state.nodes.firstOrNull { it.id == id && it.parentId == RouteFolders.ORPHAN } ?: return
        val attached = RouteFolders.attached(state.nodes)
        if (parent != null && attached.none { it.id == parent }) {
            _state.value = state.copy(fieldErrors = listOf("Вложить правило можно только в действующую часть схемы."))
            return
        }
        val fallback = if (node.isElseRule()) attached.singleOrNull { it.parentId == parent && it.isElseRule() } else null
        // Never evict an unseen «Иначе» or let the caller replace a different branch by stale ID.
        if (fallback?.id != displaced || node.isElseRule() && parent != null && fallback == null) {
            _state.value = state.copy(fieldErrors = listOf("Место изменилось. Выберите ветку ещё раз."), orphansOpen = false)
            return
        }
        val base = if (fallback == null) {
            state.nodes
        } else {
            state.nodes.map {
                if (it.id == fallback.id) it.copy(parentId = RouteFolders.ORPHAN) else it
            }
        }
        val proposed = RouteFolders.adopt(base, id, parent, state.ownerId, ::newId)
        if (!validHierarchy(proposed)) return
        _state.value = state.copy(
            nodes = proposed, orphansOpen = false, saved = false, terminalRejected = false, cycleRejected = false,
            canvasSelection = CanvasIds.rule(id), fieldErrors = emptyList(),
        )
    }

    private fun validHierarchy(nodes: List<RuleNodeRecord>): Boolean {
        val issue = RouteTree.hierarchyError(nodes, RuleNodeRecord::id, RuleNodeRecord::parentId) ?: return true
        _state.update { it.copy(fieldErrors = listOf(issue.message)) }
        return false
    }

    private fun reorderSiblings(parentId: String?, orderedIds: List<String>) {
        if (_state.value.routesLocked) return
        if (rejectsChildren(parentId)) {
            _state.update { it.copy(terminalRejected = true, cycleRejected = false) }
            return
        }
        val nodes = _state.value.nodes
        val indexOf = orderedIds.withIndex().associate { it.value to it.index }
        _state.update { state ->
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

    /** Accept only an actual gesture's two endpoints. Re-read the current tree at commit time. */
    private fun join(link: CanvasLink) {
        val state = _state.value
        if (state.question != null || state.editingId != null) return
        val attached = RouteFolders.attached(state.nodes)
        val from = link.fromId
        val to = link.toId
        val source = from.takeIf(CanvasIds::isRule)?.let(CanvasIds::ruleKey)
        if (from != CanvasIds.ROOT && attached.none { it.id == source }) return
        if (CanvasIds.isRule(to)) {
            val child = attached.firstOrNull { it.id == CanvasIds.ruleKey(to) } ?: return
            if (child.parentId == source) return
            if (child.isElseRule()) {
                _state.value = state.copy(fieldErrors = listOf("Для переноса «Иначе» сначала снимите связь с его родителем."))
                return
            }
            reparent(child.id, source)
            return
        }
        if (!CanvasIds.isPipe(to)) return
        val name = CanvasIds.pipeKey(to)
        if (name !in CanvasGraph.pipeNames(attached, state.extraPipes)) return
        val node = attached.firstOrNull { it.id == source } ?: return
        if (attached.any { it.parentId == source }) {
            _state.value = state.copy(
                fieldErrors = listOf("Соединение можно назначить только конечному правилу. Выберите одну из дочерних веток.")
            )
            return
        }
        val proxy = node.action.equals("proxy", true)
        if (proxy && node.pipeName == name) return
        val request = PendingWire(node, name)
        if (!proxy || node.pipeName.isNotBlank()) {
            _state.value = state.copy(question = RouteQuestion.Join(request))
        } else {
            connectPipe(request)
        }
    }

    private fun connectPipe(change: PendingWire) {
        val state = _state.value
        val attached = RouteFolders.attached(state.nodes)
        val node = change.before
        if (node !in attached ||
            attached.any { it.parentId == node.id } ||
            change.channel !in CanvasGraph.pipeNames(attached, state.extraPipes)
        ) {
            _state.value = state.copy(question = null, fieldErrors = listOf("Схема изменилась. Выберите соединение ещё раз."))
            return
        }
        val base = if (node.pipeName.isNotBlank() && node.action.equals("proxy", true)) {
            state.keepingPipe(node.pipeName)
        } else {
            state
        }
        _state.value = base.copy(
            nodes = state.nodes.map { if (it.id == node.id) it.copy(action = "proxy", pipeName = change.channel) else it },
            selectedEdge = null, question = null, saved = false,
            fieldErrors = emptyList(), cycleRejected = false, terminalRejected = false,
        )
    }

    private fun rejectsChildren(parentId: String?): Boolean {
        if (parentId == null) return false
        val parent = _state.value.nodes.firstOrNull { it.id == parentId } ?: return true
        return !parent.canAdoptChild()
    }

    private fun requestOutcome(id: String, choice: OutcomeChoice) {
        val state = _state.value
        if (state.routesLocked) return
        val node = state.nodes.firstOrNull { it.id == id } ?: return
        val children = if (choice == OutcomeChoice.FORK) 0 else descendants(state.nodes, id).size
        val channel = if (choice == OutcomeChoice.NAMED || choice == OutcomeChoice.FORK) "" else node.pipeName.trim()
        if (children == 0 && channel.isEmpty()) {
            applyOutcome(id, choice)
        } else {
            _state.value = state.copy(question = RouteQuestion.Outcome(PendingOutcome(id, choice, children, channel)))
        }
    }

    private fun confirmOutcome(keepBranch: Boolean) {
        val pending = _state.value.pendingOutcome ?: return
        applyOutcome(pending.nodeId, pending.choice, keepBranch && pending.children > 0)
    }

    private fun applyOutcome(id: String, choice: OutcomeChoice, keepBranch: Boolean = false) {
        val state = _state.value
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
        if (!validHierarchy(withElse)) {
            _state.update { it.copy(question = null) }
            return
        }
        val naming = if (choice == OutcomeChoice.NAMED) id else null
        _state.update { current ->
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

    private fun repairElse() {
        _state.update { it.repairElse(::newId) }
    }

    private fun requestBreakEdge(request: RouteEditorIntent.RequestBreakEdge) {
        val edge = request.edge
        val current = _state.value
        if (current.routesLocked ||
            current.editingId != null ||
            current.question != null ||
            ((request.requireSelection || current.selectedEdge != null) && current.selectedEdge != edge) ||
            edge !in SchemaEdges.edges(RouteFolders.attached(current.nodes))
        ) {
            return
        }
        when (SchemaEdges.confirmBeforeBreak(_state.value.nodes, edge)) {
            EdgeConfirm.NONE -> applyBreak(edge)
            EdgeConfirm.ELSE, EdgeConfirm.PIPE -> _state.update {
                it.copy(question = RouteQuestion.Unplug(edge), selectedEdge = edge)
            }
        }
    }

    private fun confirmBreakEdge() {
        val edge = _state.value.confirmEdge ?: return
        if (edge in SchemaEdges.edges(RouteFolders.attached(_state.value.nodes))) {
            applyBreak(edge)
        } else {
            _state.update { it.copy(question = null, selectedEdge = null) }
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
        if (_state.value.routesLocked) return
        val id = edge.fromId.takeIf(CanvasIds::isRule)?.let(CanvasIds::ruleKey) ?: return
        _state.update { state ->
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
        if (_state.value.routesLocked) return
        _state.update { state ->
            state.copy(
                nodes = SchemaEdges.afterTreeBreak(state.nodes, state.ownerId, id, ::newId),
                selectedEdge = null,
                canvasSelection = null,
                question = null,
                saved = false,
            )
        }
    }

    private fun List<RuleNodeRecord>.toRouting(): List<RuleNode> = map { it.toRuleNode() }
}

private fun RuleNodeRecord.withChoice(choice: OutcomeChoice): RuleNodeRecord = when (choice) {
    OutcomeChoice.AUTO -> copy(action = "proxy", pipeName = "")
    OutcomeChoice.NAMED -> copy(action = "proxy")
    OutcomeChoice.FORK -> copy(pipeName = "")
    OutcomeChoice.DIRECT -> copy(action = "direct", pipeName = "")
    OutcomeChoice.BLOCK -> copy(action = "block", pipeName = "")
}

internal fun descendants(nodes: List<RuleNodeRecord>, id: String) =
    RouteTree.descendants(nodes, id, RuleNodeRecord::id, RuleNodeRecord::parentId)

private fun Map<String, CanvasPoint>.withoutRules(ids: Set<String>): Map<String, CanvasPoint> =
    if (ids.isEmpty()) {
        this
    } else {
        filterKeys { key ->
            val raw = key.removePrefix("pin:")
            !CanvasIds.isRule(raw) || CanvasIds.ruleKey(raw) !in ids
        }
    }
