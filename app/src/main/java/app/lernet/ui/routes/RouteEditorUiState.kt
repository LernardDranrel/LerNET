package app.lernet.ui.routes

import app.lernet.config.parse.newId
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.engine.RunMode
import app.lernet.engine.toRuleNode
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RouteSteps
import kotlinx.coroutines.flow.map

data class PendingWire(val before: RuleNodeRecord, val channel: String)

data class RouteApplyTarget(val name: String, val mode: RunMode)
enum class RouteSaveNote { NETWORK_UNAVAILABLE, SOURCE_CHANGED, VERIFICATION_FAILED }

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

    internal val busy get() = saving || loading
    internal val boardEditable get() = !routesLocked && !busy && question == null && editingId == null

    /** A queued answer is valid only for the exact question still on screen. */
    internal fun accepts(intent: RouteEditorIntent): Boolean {
        if (busy) return false
        val current = if (intent is RouteEditorIntent.Answer) intent.question === question else question == null
        return current && (!routesLocked || intent == RouteEditorIntent.RetryOpen || intent == RouteEditorIntent.OpenOwnerGroup)
    }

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
