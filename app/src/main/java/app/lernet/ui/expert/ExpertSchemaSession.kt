package app.lernet.ui.expert

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.lernet.config.transfer.TransferBundle
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.PolicyOwners
import app.lernet.ui.controls.SchemeTrail
import app.lernet.ui.controls.SchemeVisit
import app.lernet.ui.controls.childScheme
import app.lernet.ui.routes.BranchNavigation
import app.lernet.ui.routes.BranchView
import app.lernet.ui.routes.RuleBranchIndex
import java.util.UUID

/** One immutable policy snapshot plus the current selection. All mutations leave through checked intents. */
internal class ExpertSchemaSession(
    val runtime: ExpertRuntimeState,
    val bundle: TransferBundle,
    val owners: PolicyOwners,
    val tree: PolicyTree,
    val index: RuleBranchIndex,
    val navigation: BranchNavigation,
    val trail: SchemeTrail,
    val dialogs: ExpertSchemaDialogs,
    val commands: ExpertSchemaCommands,
) {
    val policy = runtime.draft
    val scope = tree.scope
    val origin = trail.parent(scope)
    val rootOtherwise = tree.nodes.first { it.parentId == null && !it.detached && PolicyOtherwise.isOtherwise(it) }

    fun backToSource() {
        if (origin != null && commands.selectedScope == origin.child && trail.back(origin)) commands.selectedScope = origin.source
    }

    fun selectOwner(owner: PolicyScope) {
        if (commands.selectedScope != owner) trail.clear()
        commands.selectedScope = owner
        dialogs.chooseScope = false
    }

    private fun follow(node: PolicyNode, child: PolicyScope) {
        if (commands.selectedScope != scope) return
        trail.follow(SchemeVisit(scope, node.id, child, navigation.view == BranchView.LIST, navigation.parentId))
        commands.selectedScope = child
    }

    fun add(parent: PolicyNode?) {
        dialogs.editing = PolicyNode(
            UUID.randomUUID().toString(), parentId = parent?.id,
            sortIndex = tree.nodes.count { it.parentId == parent?.id },
            target = PolicyBranchEditing.initialChildTarget(tree, parent?.id)
        )
    }
    fun addOtherwise(parent: PolicyNode) {
        dialogs.editing = PolicyNode(
            UUID.randomUUID().toString(), parentId = parent.id,
            sortIndex = tree.nodes.count { it.parentId == parent.id }, title = "ИНАЧЕ",
            target = if (PolicyBranchEditing.initialChildTarget(tree, parent.id) == PolicyTarget.Block) {
                PolicyTarget.Block
            } else {
                tree.defaultTarget
            },
            otherwise = true,
        )
    }
    fun move(node: PolicyNode, direction: Int) {
        commands.onIntent(ExpertIntent.EditChecked(policy, ExpertEdits.move(policy, scope, node.id, direction)))
    }

    fun revealIfMoved(next: PolicyNode) {
        if (navigation.view != BranchView.LIST || next.detached) return
        val old = index.byId[next.id]
        if (old == null || old.parentId != next.parentId || old.detached) navigation.reveal(next.parentId, next.id)
    }

    fun nodeCommands(node: PolicyNode?): ExpertNodeCommands {
        val channel = node?.target as? PolicyTarget.Channel
        val child = owners.childScheme(policy, tree, node)
        return ExpertNodeCommands(
            onAdd = { add(node) },
            onOtherwise = { node?.let(::addOtherwise) },
            onMove = { direction -> node?.let { move(it, direction) } },
            onDelete = { node?.let { dialogs.deleting = BranchRemoval(it, scope, policy, bundle) } },
            onEdit = { dialogs.editing = node ?: rootOtherwise },
            onChannel = channel?.let { { dialogs.openChannel(it.id) } },
            onChild = if (node == null || child == null) null else ({ follow(node, child) }),
        )
    }
}

internal class ExpertSchemaCommands(
    scopeState: MutableState<PolicyScope>,
    val onIntent: (ExpertIntent) -> Unit,
    val onSaveDraft: (suspend (NetworkPolicy, NetworkPolicy) -> String?)?,
    val formMemory: ExpertFormMemory,
) {
    var selectedScope by scopeState
}
