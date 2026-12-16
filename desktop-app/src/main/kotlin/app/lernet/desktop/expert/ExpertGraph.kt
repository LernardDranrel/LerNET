package app.lernet.desktop.expert

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree

@Composable
internal fun ExpertGraph(
    sourceTree: PolicyTree,
    state: ExpertUiState,
    modifier: Modifier,
    highlightedNodeIds: Set<String>,
    highlightedRoot: Boolean,
    highlightedDefaultTarget: Boolean,
    possiblePath: Boolean,
) {
    val tree = remember(sourceTree) { PolicyBranchEditing.displayTree(sourceTree) }
    val branches = remember(tree) { DesktopRuleBranches(tree) }
    val defaultNode = branches.children[null].orEmpty().firstOrNull(PolicyOtherwise::isOtherwise)
    val highlighted = if (highlightedDefaultTarget && defaultNode != null) highlightedNodeIds + defaultNode.id else highlightedNodeIds
    val channels = state.draft.channels.filter { it.owner == tree.scope }.distinctBy { it.id }.map { channel ->
        BoardChannel(
            channel.id, channel.name, ExpertPolicyEditing.targetName(channel.target, state),
            tree.nodes.filter { it.target == PolicyTarget.Channel(channel.id) }.map(PolicyNode::id),
            (channel.target as? PolicyTarget.Channel)?.id
        )
    }
    RuleBranchMap(
        BranchMapModel(
            tree,
            branches = branches,
            targetName = { policyNodeTargetLabel(it, tree, state) },
            inactiveReason = { ExpertPolicyEditing.inactiveReason(it, tree, state) },
            channels = channels,
        ),
        BranchMapView(
            null,
            selectedId = null,
            expanded = branches.children.keys.filterNotNull().toSet(),
            collapsedOrigin = false,
            cameraRequest = highlighted.hashCode(),
            selectedChannel = null,
        ),
        actions = BranchMapActions(select = {}, fold = {}, move = { _, _ -> }, openChannel = {}, arrange = {}),
        preview = BranchMapPreview(
            highlighted = highlighted,
            packet = null,
            highlightInput = highlightedRoot,
            tentative = possiblePath,
        ),
        tools = BranchMapTools(layoutEnabled = false, foldEnabled = false),
        modifier = modifier,
    )
}
