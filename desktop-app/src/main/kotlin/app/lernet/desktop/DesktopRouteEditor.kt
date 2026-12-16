package app.lernet.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.lernet.routing.RouteStep
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.ui.controls.RouteOwnerChoice
import app.lernet.ui.controls.RouteOwnerDirectory

internal class RouteSelection(
    val selectedId: MutableState<String?>,
    val creatingOtherwise: MutableState<Boolean>,
    val selectedChannel: MutableState<String?>,
    val editing: MutableState<StoredRule?>,
    val copyChildren: MutableState<List<StoredRule>>,
    val discardDraft: MutableState<Boolean>,
    val detachedOpen: MutableState<Boolean>,
)

internal class RoutePrompts(
    val draft: MutableState<DesktopRouteDraft>,
    val transferOpen: MutableState<Boolean>,
    val deleting: MutableState<StoredRule?>,
    val ownerMenu: MutableState<Boolean>,
    val pendingOwner: MutableState<RouteOwnerChoice?>,
    val draftError: MutableState<String?>,
    val apply: MutableState<WindowsRouteApply?>,
    val wiring: MutableState<DesktopWireChange?>,
)

@Composable
internal fun rememberRoutePrompts(activeOwner: String, controller: DesktopController) = RoutePrompts(
    draft = remember(activeOwner) { mutableStateOf(controller.routes.get(activeOwner)) },
    transferOpen = remember(activeOwner) { mutableStateOf(false) },
    deleting = remember(activeOwner) { mutableStateOf<StoredRule?>(null) },
    ownerMenu = remember(activeOwner) { mutableStateOf(false) },
    pendingOwner = remember(activeOwner) { mutableStateOf<RouteOwnerChoice?>(null) },
    draftError = remember(activeOwner) { mutableStateOf<String?>(null) },
    apply = remember { mutableStateOf<WindowsRouteApply?>(null) },
    wiring = remember(activeOwner) { mutableStateOf<DesktopWireChange?>(null) },
)

@Composable
internal fun rememberRouteSelection(activeOwner: String, graph: DesktopRouteGraph) = RouteSelection(
    selectedId = rememberSaveable(activeOwner) { mutableStateOf(graph.branches.children[null]?.firstOrNull()?.id) },
    creatingOtherwise = rememberSaveable(activeOwner) { mutableStateOf(false) },
    selectedChannel = rememberSaveable(activeOwner) { mutableStateOf<String?>(null) },
    editing = rememberSaveable(activeOwner, stateSaver = routeEditorStateSaver<StoredRule?>()) { mutableStateOf<StoredRule?>(null) },
    copyChildren = rememberSaveable(activeOwner, stateSaver = routeEditorStateSaver<List<StoredRule>>()) {
        mutableStateOf(emptyList<StoredRule>())
    },
    discardDraft = rememberSaveable(activeOwner) { mutableStateOf(false) },
    detachedOpen = rememberSaveable(activeOwner) { mutableStateOf(false) },
)

/** Captures the displayed revision. Mutable fields are owned by the owner-scoped Compose slots. */
internal class DesktopRouteEditor(
    val controller: DesktopController,
    val saved: StoredState,
    val directory: RouteOwnerDirectory,
    val owner: RouteOwnerChoice,
    val graph: DesktopRouteGraph,
    selection: RouteSelection,
    prompts: RoutePrompts,
    val changeOwner: (String) -> Unit,
) {
    var selectedId by selection.selectedId
    var creatingOtherwise by selection.creatingOtherwise
    var selectedChannel by selection.selectedChannel
    var editing by selection.editing
    var copyChildren by selection.copyChildren
    var discardDraft by selection.discardDraft
    var detachedOpen by selection.detachedOpen
    var draft by prompts.draft
    var transferOpen by prompts.transferOpen
    var deleting by prompts.deleting
    var ownerMenu by prompts.ownerMenu
    var pendingOwner by prompts.pendingOwner
    var draftError by prompts.draftError
    var apply by prompts.apply
    var wiring by prompts.wiring
    val activeOwner = owner.id
    val ownerGroup = directory[owner.routingOwner]?.takeIf { owner.routingOwner != owner.id && it.folder }
    val selected = graph.byId[selectedId]?.takeIf { it.id in graph.branches.byId }
    val blocked: Boolean get() = ownerMenu ||
        discardDraft ||
        detachedOpen ||
        editing != null ||
        deleting != null ||
        pendingOwner != null ||
        transferOpen ||
        apply != null ||
        wiring != null

    fun keep(next: DesktopRouteDraft) {
        draft = next
        controller.routes.keep(activeOwner, next)
    }

    fun applyEdit(edit: DesktopRouteTree.Edit, unplug: String = ""): Boolean {
        if (edit.error != null) {
            draftError = edit.error
            return false
        }
        val removed = (graph.rules.map { it.id } - edit.rules.mapTo(mutableSetOf()) { it.id })
            .map(PolicyCanvasKeys::node)
        val next = draft.copy(rules = edit.rules, layout = draft.layout - removed.toSet())
        keep(if (unplug.isBlank()) next else VpnRuleLayout.keepingSocket(next, unplug))
        draftError = null
        return true
    }

    fun saveDraft(): Boolean {
        if (!graph.dirty) return true
        if (!controller.routes.commit(activeOwner, draft)) {
            draftError = controller.state.value.message.ifBlank { "Не удалось сохранить черновик. Повторите попытку." }
            return false
        }
        val updated = draft.rules != draft.baseline
        controller.routes.clear(activeOwner)
        draft = controller.routes.get(activeOwner)
        if (updated) apply = controller.changes.offerSavedRoutes(activeOwner, draft.rules)
        draftError = null
        return true
    }

    fun chooseOwner(id: String) {
        ownerMenu = false
        val choice = directory[id]?.takeIf { it.editable } ?: return
        if (id != activeOwner) {
            if (graph.dirty) pendingOwner = choice else changeOwner(id)
        }
    }

    fun add(parent: String?) {
        creatingOtherwise = false
        editing = newRule(activeOwner, parent, graph.rules)
    }
    fun editRoot() {
        val existing = graph.rules.firstOrNull { it.parentId == null && DesktopRouteTree.isElse(it) }
        creatingOtherwise = existing == null
        editing = existing ?: newRule(activeOwner, null, graph.rules).copy(title = "Иначе")
    }

    fun step(direction: RouteStep) {
        if (blocked) return
        val next = controller.routes.step(activeOwner, draft, direction) ?: return
        draft = next
        selectedId = selectedId?.takeIf { id -> next.rules.any { it.id == id } }
        selectedChannel = null
        draftError = null
    }

    fun deleteSocket(channel: String, dismissal: InspectorDismissal) {
        if (selectedChannel == channel &&
            channel in VpnRuleLayout.channels(draft) &&
            controller.routes.get(activeOwner) == draft &&
            !blocked
        ) {
            val next = VpnRuleLayout.withoutSocket(draft, channel)
            if (next != draft) {
                keep(next)
                selectedChannel = null
                dismissal.drawer?.invoke()
            }
        }
    }
}
