package app.lernet.ui.expert

import app.lernet.config.policy.PolicyMigration
import app.lernet.config.transfer.TransferBundle
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyLinkRules
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.routing.policy.PolicyProgramCompiler
import app.lernet.routing.policy.PolicyScope

/** Validation and rendering must see the same owner, policy inventory and branch structure. */
internal class ExpertRuleContext(
    val scope: PolicyScope,
    val initial: PolicyNode,
    val policy: NetworkPolicy,
    val bundle: TransferBundle,
) {
    val otherwise = PolicyOtherwise.isOtherwise(initial)
    val tree = PolicyBranchEditing.displayTree(ExpertEdits.tree(policy, scope))
    val links = PolicyLinkRules(policy, scope)
    val isNew = tree.nodes.none { it.id == initial.id }
    val hasChildren = tree.nodes.any { it.parentId == initial.id && it.enabled && !it.detached }

    fun requiresCondition(clean: PolicyNode) =
        !otherwise && clean.conditions.blocks.isEmpty() && (initial.conditions.blocks.isNotEmpty() || isNew)

    fun compile(clean: PolicyNode): Pair<NetworkPolicy, List<String>> {
        val next = ExpertEdits.putNode(policy, scope, clean)
        val problems = PolicyProgramCompiler.compile(next, PolicyMigration.inventory(bundle), RoutePlatform.ANDROID).errors
        return next to problems.map { it.message }.distinct()
    }
}
