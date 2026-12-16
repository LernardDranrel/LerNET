package app.lernet.ui.routes

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.repo.RouteOwners
import app.lernet.config.transfer.RouteScheme
import app.lernet.engine.ConnectionController
import app.lernet.ui.nav.PROFILE_ID_ARGUMENT
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update

@HiltViewModel
class RouteEditorViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    repository: ConfigRepository,
    controller: ConnectionController,
) : ViewModel() {
    private val navOwnerId: String = checkNotNull(savedStateHandle[PROFILE_ID_ARGUMENT])
    private val _state = MutableStateFlow(RouteEditorUiState(ownerId = navOwnerId))
    val state: StateFlow<RouteEditorUiState> = _state.asStateFlow()

    // A completed save must survive the short interval without a collector during rotation.
    private val navigation = Channel<RouteEditorEvent>(Channel.CONFLATED)
    val events = navigation.receiveAsFlow()

    private fun finish(owner: String?) {
        navigation.trySend(if (owner == null) RouteEditorEvent.Leave else RouteEditorEvent.OpenOwner(owner))
    }

    private val history = RouteBoardHistory(_state)
    private val sheets = RouteSheets(_state)
    private val tree = RouteTreeEdits(_state, sheets)
    private val wires = RouteWireEdits(_state, tree)
    private val live = RouteLiveApply(repository.routes, controller, _state, viewModelScope, ::finish)
    private val documents = RouteDocuments(navOwnerId, repository.routes, _state, viewModelScope, sheets, history, live)
    private val transfer = RouteSchemeTransfer(repository.routes, _state, history)

    init {
        documents.open()
    }

    suspend fun readScheme(sourceId: String): RouteScheme = transfer.readScheme(sourceId)
    suspend fun importScheme(owner: String, scheme: RouteScheme) = transfer.importScheme(owner, scheme)

    fun onIntent(intent: RouteEditorIntent) {
        val current = _state.value
        if (!current.accepts(intent)) return
        val before = sheets.baseline
        when (intent) {
            is RouteEditorIntent.History -> return history.move(current, intent.step)
            is RouteEditorIntent.Document -> document(intent, current)
            is RouteEditorIntent.Answer -> answer(intent.question, intent.choice)
            is RouteEditorIntent.Tree -> tree.handle(intent)
            is RouteEditorIntent.Sheet -> sheets.handle(intent)
            is RouteEditorIntent.Wire -> wires.handle(intent)
            is RouteEditorIntent.Canvas -> _state.update { it.place(intent) }
        }
        sheets.refreshChanged()
        if (intent !is RouteEditorIntent.Document && !current.routesLocked) {
            history.record(before, automatic = intent is RouteEditorIntent.SetLayout)
        }
    }

    private fun document(intent: RouteEditorIntent.Document, current: RouteEditorUiState) {
        when (intent) {
            RouteEditorIntent.RetryOpen -> if (current.routesLocked) documents.open()
            RouteEditorIntent.OpenOwnerGroup -> openOwnerGroup()
            RouteEditorIntent.Save -> documents.save()
            is RouteEditorIntent.SaveAndOpen -> documents.save(intent.owner)
        }
    }

    private fun openOwnerGroup() {
        val groupId = _state.value.routingOwnerGroupId ?: return
        finish(RouteOwners.group(groupId))
    }

    private fun answer(question: RouteQuestion, choice: RouteAnswer) {
        if (choice == RouteAnswer.DISMISS) {
            if (question is RouteQuestion.Apply) {
                live.dismiss()
            } else {
                _state.update { it.copy(question = null) }
            }
            return
        }
        if (choice == RouteAnswer.KEEP_BRANCH && (question !is RouteQuestion.Outcome || question.change.children == 0)) return
        when (question) {
            is RouteQuestion.Apply -> live.accept()
            is RouteQuestion.Delete -> {
                tree.removeNode(question.id)
                _state.update { it.copy(question = null) }
            }
            is RouteQuestion.Join -> wires.connectPipe(question.wire)
            is RouteQuestion.Unplug -> wires.confirmBreakEdge()
            is RouteQuestion.Outcome -> wires.confirmOutcome(keepBranch = choice == RouteAnswer.KEEP_BRANCH)
        }
    }
}
