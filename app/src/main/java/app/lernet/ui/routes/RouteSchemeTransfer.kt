package app.lernet.ui.routes

import app.lernet.config.parse.newId
import app.lernet.config.repo.LibraryRoutes
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.config.repo.toRuleRecord
import app.lernet.config.repo.toTransferRule
import app.lernet.config.transfer.InvalidScheme
import app.lernet.config.transfer.RouteScheme
import app.lernet.config.transfer.SchemeIssue
import app.lernet.config.transfer.TransferBoard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

internal class RouteSchemeTransfer(
    private val routes: LibraryRoutes,
    private val editor: MutableStateFlow<RouteEditorUiState>,
    private val history: RouteBoardHistory,
) {
    suspend fun readScheme(sourceId: String): RouteScheme {
        val state = editor.value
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
                val (title, revision) = routes.readSchemeSource(sourceId)
                build(title, revision.nodes, CanvasGraph.decode(revision.layout))
            }
        }
    }

    suspend fun importScheme(owner: String, scheme: RouteScheme) {
        val original = editor.value
        val (nodes, layout) = withContext(Dispatchers.Default) {
            val (rules, points) = scheme.forVpnOwner(owner)
            RouteFolders.seedMissingElse(rules.map { it.toRuleRecord() }, owner, ::newId) to
                points
        }
        editor.update { current ->
            if (original != current || owner != current.ownerId || !current.boardEditable) {
                throw InvalidScheme(SchemeIssue.CHANGED)
            }
            current.copy(
                nodes = nodes, layout = layout, extraPipes = CanvasGraph.savedPipeNames(layout),
                saved = false, fieldErrors = emptyList(), draftNodeIds = emptySet(), canvasSelection = null,
                selectedEdge = null, editingId = null, linkEpoch = current.linkEpoch + 1
            )
        }
        history.record(original)
    }
}
