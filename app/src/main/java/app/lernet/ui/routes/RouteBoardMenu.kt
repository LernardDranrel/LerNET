package app.lernet.ui.routes

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.routing.RouteStep
import app.lernet.routing.policy.PolicyNode
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.expert.ExpertNodeActions
import app.lernet.ui.expert.ExpertNodeCommands
import app.lernet.ui.nav.LocalWorkspaceSpace

internal fun RouteEditorSession.branchCommands(rules: RouteBoardRules): BranchCommands {
    val index = rules.index
    fun edit(node: PolicyNode?) {
        val id = node?.id ?: index.children(null).firstOrNull { it.otherwise }?.id
        if (id == null) {
            onIntent(RouteEditorIntent.AddChild(null, elseRule = true))
        } else {
            onIntent(RouteEditorIntent.Edit(id))
        }
    }
    return BranchCommands(
        canAdd = { !state.saving },
        onAdd = { onIntent(RouteEditorIntent.AddChild(it?.id)) },
        onEdit = { edit(it) },
        nodeMenu = { node, close -> NodeMenu(node, rules, { edit(node) }, close) },
        onReorder = { node, delta -> onIntent(RouteEditorIntent.Move(node.id, delta)) },
    )
}

@Composable
private fun RouteEditorSession.NodeMenu(node: PolicyNode?, rules: RouteBoardRules, edit: () -> Unit, close: () -> Unit) {
    val rule = rules.byId[node?.id]
    val pipe = rule?.pipeName?.takeIf { it.isNotBlank() }
    ExpertNodeActions(
        node, rules.tree,
        actions = ExpertNodeCommands(
            onAdd = { onIntent(RouteEditorIntent.AddChild(node?.id)) },
            onOtherwise = { onIntent(RouteEditorIntent.AddChild(node?.id, elseRule = true)) },
            onMove = { delta -> node?.let { onIntent(RouteEditorIntent.Move(it.id, delta)) } },
            onDelete = { node?.let { onIntent(RouteEditorIntent.RequestDelete(it.id)) } },
            onEdit = edit,
            onChannel = pipe?.let { { overlays.openChannel = it } },
        ),
        canAdd = !state.saving,
        showOtherwise = rules.index.children(node?.id).none { it.otherwise },
        close = close,
    ) { dismiss ->
        if (rule != null && !rule.isElseRule()) RuleActions(rule, rule.id !in rules.inactive, dismiss)
    }
}

@Composable
private fun RouteEditorSession.RuleActions(rule: RuleNodeRecord, enabled: Boolean, close: () -> Unit) {
    InstrumentMenuItem(
        text = {
            val resource = if (rule.enabled) R.string.vpn_disable_rule else R.string.vpn_enable_rule
            Text(stringResource(resource))
        },
        enabled = enabled, onClick = {
            close()
            onIntent(RouteEditorIntent.Toggle(rule.id))
        }
    )
    InstrumentMenuItem(
        text = { Text(stringResource(R.string.duplicate)) },
        onClick = {
            close()
            onIntent(RouteEditorIntent.Duplicate(rule.id))
        }
    )
    InstrumentMenuItem(
        text = { Text(stringResource(R.string.route_detach)) },
        modifier = Modifier.testTag("route_detach"),
        onClick = {
            close()
            onIntent(RouteEditorIntent.Detach(rule.id))
        }
    )
}

@Composable
internal fun RouteEditorSession.HistoryMenu(close: () -> Unit) {
    val space = LocalWorkspaceSpace.current
    if (space.short && state.steps.available) {
        InstrumentMenuItem(
            { Text(stringResource(R.string.routes_history_undo)) },
            {
                close()
                change(RouteStep.UNDO)
            }, Modifier.testTag("routes_undo"), enabled = state.steps.undo > 0
        )
        InstrumentMenuItem(
            { Text(stringResource(R.string.routes_history_redo)) },
            {
                close()
                change(RouteStep.REDO)
            }, Modifier.testTag("routes_redo"), enabled = state.steps.redo > 0
        )
    }
}

@Composable
internal fun RouteEditorSession.BoardNotices(hasMisplaced: Boolean) {
    ElseRepairNotice(state.fieldErrors, onIntent, Modifier.padding(horizontal = 16.dp))
    state.saveNote?.takeIf { state.saved }?.let { note ->
        val message = when (note) {
            RouteSaveNote.NETWORK_UNAVAILABLE -> R.string.apply_routes_offline
            RouteSaveNote.SOURCE_CHANGED -> R.string.apply_routes_changed
            RouteSaveNote.VERIFICATION_FAILED -> R.string.apply_routes_unverified
        }
        Text(
            stringResource(message),
            Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                .testTag("routes_saved_later"),
            color = LightGuide.muted, style = MaterialTheme.typography.bodyMedium
        )
    }
    if (state.terminalRejected || hasMisplaced) {
        Text(
            stringResource(R.string.route_terminal),
            Modifier.padding(horizontal = 16.dp),
            color = MaterialTheme.colorScheme.error
        )
    }
}
