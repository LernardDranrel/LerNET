package app.lernet.desktop.expert

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.lernet.desktop.routeEditorStateSaver
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.PolicyOwners
import app.lernet.ui.controls.SchemeTrail
import app.lernet.ui.controls.rememberSchemeTrail
import java.util.UUID
import kotlinx.coroutines.flow.first

internal data class BranchRemoval(
    val node: PolicyNode,
    val scope: PolicyScope,
    val template: String,
    val revision: Long,
    val inventoryRevision: Long,
    val tree: PolicyTree,
) {
    fun matches(state: ExpertUiState): Boolean {
        if (state.selectedScope != scope ||
            state.selectedTemplateId != template ||
            state.saved.revision != revision ||
            state.inventoryRevision != inventoryRevision
        ) {
            return false
        }
        val current = ExpertPolicyEditing.tree(state.draft, scope)
        return current.nodes == tree.nodes && current.defaultTarget == tree.defaultTarget
    }
}

internal class SchemeMemory(
    val transferOpen: MutableState<Boolean>,
    val selectedId: MutableState<String?>,
    val editing: MutableState<PolicyNode?>,
    val deleting: MutableState<BranchRemoval?>,
    val editingChannel: MutableState<PolicyChannel?>,
    val folderSettings: MutableState<Boolean>,
    val profileSettings: MutableState<Boolean>,
    val pendingPolicy: MutableState<ExpertDraftSubmission?>,
    val pendingCompletion: MutableState<(() -> Unit)?>,
)

@Composable
internal fun expertScheme(state: ExpertUiState, onIntent: (ExpertIntent) -> Unit): ExpertScheme {
    val tree = remember(state.draft, state.selectedScope) {
        PolicyBranchEditing.displayTree(ExpertPolicyEditing.tree(state.draft, state.selectedScope))
    }
    val owners = rememberPolicyOwners(state)
    val trail = rememberSchemeTrail(state.selectedTemplateId)
    val returning = trail.returning?.takeIf { it.source == tree.scope }
    LaunchedEffect(tree.scope) { trail.arrived(tree.scope) }
    val branches = remember(tree.nodes) { DesktopRuleBranches(tree) }
    val memory = SchemeMemory(
        transferOpen = remember(tree.scope, state.selectedTemplateId) { mutableStateOf(false) },
        selectedId = rememberSaveable(state.selectedScope, state.selectedTemplateId) {
            mutableStateOf(returning?.branch?.takeIf { it in branches.byId } ?: branches.children[null]?.firstOrNull()?.id)
        },
        editing = rememberSaveable(state.selectedScope, stateSaver = routeEditorStateSaver<PolicyNode?>()) {
            mutableStateOf<PolicyNode?>(null)
        },
        deleting = remember(state.selectedScope) { mutableStateOf<BranchRemoval?>(null) },
        editingChannel = rememberSaveable(state.selectedScope, stateSaver = routeEditorStateSaver<PolicyChannel?>()) {
            mutableStateOf<PolicyChannel?>(null)
        },
        folderSettings = rememberSaveable(state.selectedScope) { mutableStateOf(false) },
        profileSettings = rememberSaveable(state.selectedScope) { mutableStateOf(false) },
        pendingPolicy = remember { mutableStateOf<ExpertDraftSubmission?>(null) },
        pendingCompletion = remember { mutableStateOf<(() -> Unit)?>(null) },
    )
    return ExpertScheme(state, onIntent, tree, branches, owners, trail, memory, rememberUpdatedState(state))
}

internal class ExpertScheme(
    val state: ExpertUiState,
    val onIntent: (ExpertIntent) -> Unit,
    val tree: PolicyTree,
    val branches: DesktopRuleBranches,
    val owners: PolicyOwners,
    val trail: SchemeTrail,
    memory: SchemeMemory,
    latest: State<ExpertUiState>,
) {
    var transferOpen by memory.transferOpen
    var selectedId by memory.selectedId
    var editing by memory.editing
    var deleting by memory.deleting
    var editingChannel by memory.editingChannel
    var folderSettings by memory.folderSettings
    var profileSettings by memory.profileSettings
    var pendingPolicy by memory.pendingPolicy
    var pendingCompletion by memory.pendingCompletion
    val latestState by latest
    val origin = trail.parent(tree.scope)
    val returning = trail.returning?.takeIf { it.source == tree.scope }
    val rootOtherwise = tree.nodes.first { it.parentId == null && !it.detached && PolicyOtherwise.isOtherwise(it) }
    val selected = branches.byId[selectedId]
    fun editPolicy(updated: NetworkPolicy) = onIntent(state.edit(updated))
    val editingOpen = editing != null || deleting != null || editingChannel != null || folderSettings || profileSettings

    fun requestRemoval(node: PolicyNode) {
        if (state.busy || PolicyOtherwise.isOtherwise(node)) return
        deleting = BranchRemoval(
            node, tree.scope, state.selectedTemplateId, state.saved.revision,
            state.inventoryRevision, ExpertPolicyEditing.tree(state.draft, tree.scope)
        )
    }

    fun newNode(parent: PolicyNode? = null) {
        editing = PolicyNode(
            UUID.randomUUID().toString(), parentId = parent?.id,
            sortIndex = tree.nodes.count { it.parentId == parent?.id },
            target = PolicyBranchEditing.initialChildTarget(tree, parent?.id),
        )
    }
    fun newOtherwise(parent: PolicyNode) {
        editing = PolicyNode(
            UUID.randomUUID().toString(), parentId = parent.id,
            sortIndex = tree.nodes.count { it.parentId == parent.id }, title = "ИНАЧЕ",
            target = if (ExpertPolicyEditing.inheritedProtection(tree, parent.id)) PolicyTarget.Block else tree.defaultTarget,
            otherwise = true,
        )
    }
}
