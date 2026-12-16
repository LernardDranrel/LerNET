package app.lernet.ui.routes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.routing.RouteTree
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.vpnBranchTarget
import app.lernet.routing.policy.vpnOwnerScope

/** Small view of the same attached branches for the board and the searchable list. */
internal class RouteBoardRules(owner: String, nodes: List<RuleNodeRecord>) {
    val byId = nodes.associateBy { it.id }
    val tree = PolicyTree(vpnOwnerScope(owner), RouteFolders.attached(nodes).map { it.asBranch() })
    val index = RuleBranchIndex(tree.nodes)
    val hasMisplaced = RouteFolders.hasNested(nodes)
    val inactive = androidInactiveRuleIds(nodes)
}

@Composable
internal fun RouteEditorSession.RevealEditedRule(rules: RouteBoardRules) {
    var revealAfterEdit by rememberSaveable(state.ownerId) { mutableStateOf<String?>(null) }
    LaunchedEffect(state.editingId) {
        val editing = state.editingId
        if (editing != null) {
            revealAfterEdit = editing
        } else {
            val rule = rules.byId[revealAfterEdit]
            if (rule != null && rule.id in rules.index.byId && navigation.view == BranchView.LIST) {
                navigation.reveal(rule.parentId, rule.id)
            }
            revealAfterEdit = null
        }
    }
}

internal fun RuleNodeRecord.asBranch() = PolicyNode(
    id = id, parentId = parentId, sortIndex = sortIndex, title = title, enabled = enabled,
    conditions = shownConditions(), otherwise = isElseRule(), detached = parentId == RouteTree.ORPHAN,
    target = vpnBranchTarget(action, pipeName),
)
