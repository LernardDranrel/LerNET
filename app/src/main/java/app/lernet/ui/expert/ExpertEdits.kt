package app.lernet.ui.expert

import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyCanvasEditing
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyEditing
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.routes.orderedBranchNodes

/** Canvas coordinates are presentation only; these operations preserve semantic sibling order. */
internal object ExpertEdits {
    fun tree(policy: NetworkPolicy, scope: PolicyScope) = PolicyEditing.tree(policy, scope)

    fun replaceTree(policy: NetworkPolicy, original: PolicyTree) = PolicyEditing.replaceTree(policy, original)

    fun putNode(policy: NetworkPolicy, scope: PolicyScope, node: PolicyNode) = PolicyEditing.putNode(policy, scope, node)

    fun removeNode(policy: NetworkPolicy, scope: PolicyScope, id: String): NetworkPolicy =
        replaceTree(policy, PolicyBranchEditing.removeNode(tree(policy, scope), id))

    fun position(policy: NetworkPolicy, scope: PolicyScope, key: String, point: PolicyCanvasPoint): NetworkPolicy {
        require(point.isValid())
        return PolicyCanvasEditing.update(policy, scope, mapOf(key to point))
    }

    fun align(policy: NetworkPolicy, scope: PolicyScope): NetworkPolicy =
        PolicyCanvasEditing.update(policy, scope, emptyMap(), clear = true)

    fun removeChannel(policy: NetworkPolicy, id: String) = PolicyEditing.deleteChannel(policy, id)

    fun move(policy: NetworkPolicy, scope: PolicyScope, id: String, delta: Int): NetworkPolicy =
        replaceTree(policy, PolicyBranchEditing.moveNode(tree(policy, scope), id, delta))

    fun canAddChild(node: PolicyNode): Boolean = PolicyEditing.canAddChild(node)

    fun canAddChild(target: PolicyTarget): Boolean = when (target) {
        PolicyTarget.Direct, PolicyTarget.Block, PolicyTarget.CurrentExit -> true
        is PolicyTarget.Profile, is PolicyTarget.Folder, is PolicyTarget.Channel -> false
    }

    fun ordered(tree: PolicyTree): List<Pair<PolicyNode, Int>> = orderedBranchNodes(PolicyBranchEditing.displayTree(tree).nodes)
}
