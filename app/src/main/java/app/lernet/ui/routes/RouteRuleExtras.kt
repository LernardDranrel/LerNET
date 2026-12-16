package app.lernet.ui.routes

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import app.lernet.R
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.ui.controls.NamedConnectionField
import app.lernet.ui.controls.RouteParent
import app.lernet.ui.controls.RouteParentPicker

@Composable
internal fun RouteRuleExtras(
    node: RuleNodeRecord,
    nodes: List<RuleNodeRecord>,
    namingNodeId: String?,
    extraPipes: List<String>,
    onIntent: (RouteEditorIntent) -> Unit,
) {
    if (node.isElseRule() && node.pipeName.isNotBlank()) {
        Text(stringResource(R.string.route_catchall_pipe), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (showsNamedPipe(node, nodes, namingNodeId)) {
        val names = remember(node.id) { nodes.map { it.pipeName }.filter(String::isNotBlank) + extraPipes }
        NamedConnectionField(node.pipeName, { onIntent(RouteEditorIntent.Update(node.copy(pipeName = it))) }, names)
    }
    ParentChips(node, nodes, onIntent)
}

@Composable
private fun ParentChips(
    node: RuleNodeRecord,
    nodes: List<RuleNodeRecord>,
    onIntent: (RouteEditorIntent) -> Unit,
) {
    val byId = remember(nodes) { nodes.associateBy { it.id } }
    val illegalKids = !node.acceptsChildren(nodes) && nodes.any { it.parentId == node.id }
    if (RouteFolders.misplaced(nodes, node) || illegalKids) {
        Text(stringResource(R.string.route_terminal), color = MaterialTheme.colorScheme.error)
    }
    val root = stringResource(R.string.route_parent_root)
    val chain = mutableListOf<String>()
    val seen = mutableSetOf<String>()
    var cursor = node.parentId
    while (cursor != null && seen.add(cursor)) {
        val parent = byId[cursor] ?: break
        chain.add(ruleHeadline(parent))
        cursor = parent.parentId
    }
    val path = (
        listOf(if (cursor == RouteFolders.ORPHAN) stringResource(R.string.route_orphans_title) else root) + chain.asReversed()
        ).joinToString("  ›  ")
    val otherwise = stringResource(R.string.rule_else_name)
    val fallback = stringResource(R.string.rule_fallback_name)
    RouteParentPicker(node.id, node.parentId, path, editable = !node.isElseRule(), catalog = {
        nodes.map { other ->
            val conditions = other.shownConditions()
            val title = RulePreview.displayTitle(
                other.title, other.isElseRule(), otherwise, fallback,
                RulePreview.firstToken(conditions)?.second
            )
            RouteParent(
                other.id, other.parentId, other.sortIndex, title, other.isElseRule(),
                conditions, enabled = other.enabled
            )
        }
    }) { onIntent(RouteEditorIntent.Reparent(node.id, it)) }
}
