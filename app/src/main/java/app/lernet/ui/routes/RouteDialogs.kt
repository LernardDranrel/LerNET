package app.lernet.ui.routes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.repo.RouteOwners
import app.lernet.engine.RunMode
import app.lernet.engine.text.SchemaWords
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.RouteOutcomeDialog

@Composable
internal fun RouteDialogs(state: RouteEditorUiState, onIntent: (RouteEditorIntent) -> Unit) {
    val editing = state.nodes.firstOrNull { it.id == state.editingId }
    if (editing != null) key(editing.id) { RuleEditorSheet(editing, state, onIntent) }
    when (val question = state.question) {
        is RouteQuestion.Apply -> ApplyDialog(state, question, onIntent)
        is RouteQuestion.Join -> JoinDialog(state, question, onIntent)
        is RouteQuestion.Outcome -> OutcomeDialog(state, question, onIntent)
        is RouteQuestion.Delete -> DeleteNodeDialog(state, question, onIntent)
        is RouteQuestion.Unplug -> EdgeBreakDialog(state, question, onIntent)
        null -> Unit
    }
}

@Composable
private fun ApplyDialog(
    state: RouteEditorUiState,
    question: RouteQuestion.Apply,
    onIntent: (RouteEditorIntent) -> Unit,
) {
    val target = question.target
    InstrumentDialog(
        onDismissRequest = { onIntent(question.dismiss()) },
        title = { Text(stringResource(R.string.apply_routes_title)) },
        scroll = rememberScrollState(), text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val mode = stringResource(
                    if (target.mode == RunMode.PROXY) R.string.mode_proxy else R.string.mode_vpn
                )
                Text(stringResource(R.string.apply_routes_target, mode, target.name), style = MaterialTheme.typography.titleMedium)
                if (RouteOwners.isGroup(state.ownerId)) {
                    Text(stringResource(R.string.apply_routes_folder, state.profileName))
                }
                Text(stringResource(R.string.apply_routes_body))
            }
        },
        confirmButton = {
            InstrumentCommand(onClick = { onIntent(question.accept()) }) {
                Text(stringResource(R.string.apply_routes_now))
            }
        },
        dismissButton = {
            InstrumentAuxKey(onClick = { onIntent(question.dismiss()) }) {
                Text(stringResource(R.string.apply_routes_later))
            }
        },
    )
}

@Composable
private fun JoinDialog(
    state: RouteEditorUiState,
    question: RouteQuestion.Join,
    onIntent: (RouteEditorIntent) -> Unit,
) {
    val wire = question.wire
    val before = wire.before
    val source = wireSourcePath(before, state.nodes)
    InstrumentDialog(
        onDismissRequest = { onIntent(question.dismiss()) },
        title = { Text(stringResource(R.string.wire_title)) },
        scroll = rememberScrollState(), text = {
            Text(
                stringResource(
                    R.string.wire_detail, source,
                    outcomeCaption(before.action, before.pipeName), wire.channel
                ),
                Modifier.testTag("wire_confirmation")
            )
        },
        dismissButton = {
            InstrumentAuxKey({ onIntent(question.dismiss()) }, Modifier.testTag("wire_stay")) {
                Text(stringResource(R.string.cancel))
            }
        },
        confirmButton = {
            InstrumentCommand({ onIntent(question.accept()) }, Modifier.testTag("wire_place")) {
                Text(stringResource(R.string.wire_place))
            }
        }
    )
}

@Composable
private fun OutcomeDialog(
    state: RouteEditorUiState,
    question: RouteQuestion.Outcome,
    onIntent: (RouteEditorIntent) -> Unit,
) {
    val pending = question.change
    val rule = state.nodes.firstOrNull { it.id == pending.nodeId }
    if (rule != null) {
        val destination = when (pending.choice) {
            OutcomeChoice.AUTO -> stringResource(R.string.action_proxy)
            OutcomeChoice.DIRECT -> stringResource(R.string.action_direct)
            OutcomeChoice.BLOCK -> stringResource(R.string.action_block)
            OutcomeChoice.NAMED -> stringResource(R.string.mode_named)
            OutcomeChoice.FORK -> stringResource(R.string.route_branch)
        }
        RouteOutcomeDialog(
            ruleHeadline(rule), destination, pending.children, pending.channel,
            dismiss = { onIntent(question.dismiss()) }
        ) { keep ->
            onIntent(if (keep) question.keepBranch() else question.accept())
        }
    }
}

@Composable
private fun DeleteNodeDialog(
    state: RouteEditorUiState,
    question: RouteQuestion.Delete,
    onIntent: (RouteEditorIntent) -> Unit,
) {
    val id = question.id
    val item = state.nodes.firstOrNull { it.id == id } ?: return
    val count = descendants(state.nodes, id).size
    InstrumentDialog(
        onDismissRequest = { onIntent(question.dismiss()) },
        title = {
            Text(stringResource(if (item.isElseRule()) R.string.delete_else_title else R.string.delete_rule_title))
        },
        text = {
            val name = ruleHeadline(item)
            Text(
                when {
                    count > 0 -> stringResource(R.string.rule_remove_subtree, name, count)
                    !item.isElseRule() || item.parentId == RouteFolders.ORPHAN -> stringResource(R.string.rule_remove_leaf, name)
                    !RouteFolders.deleteNeedsConfirm(state.nodes, id) -> stringResource(R.string.rule_remove_last_else)
                    else -> stringResource(R.string.delete_else_body)
                },
                Modifier.verticalScroll(rememberScrollState())
            )
        },
        confirmButton = {
            InstrumentAuxKey(onClick = { onIntent(question.accept()) }, Modifier.testTag("route_delete_confirm")) {
                Text(stringResource(R.string.delete))
            }
        },
        dismissButton = {
            InstrumentAuxKey(onClick = { onIntent(question.dismiss()) }, Modifier.testTag("route_delete_stay")) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun EdgeBreakDialog(
    state: RouteEditorUiState,
    question: RouteQuestion.Unplug,
    onIntent: (RouteEditorIntent) -> Unit,
) {
    val edge = question.edge
    val sourceId = edge.fromId.takeIf(CanvasIds::isRule)?.let(CanvasIds::ruleKey)
    val source = state.nodes.firstOrNull { it.id == sourceId }
    val label = source?.let { wireSourcePath(it, state.nodes) }
        ?: SchemaWords.ROOT_TITLE
    val elseEdge = edge.kind == SchemaEdgeKind.TREE
    InstrumentDialog(
        onDismissRequest = { onIntent(question.dismiss()) },
        title = {
            Text(stringResource(if (elseEdge) R.string.edge_else_title else R.string.edge_pipe_title))
        },
        text = {
            val explanation = if (elseEdge) {
                val next = outcomeCaption(source?.action ?: "proxy", "")
                stringResource(R.string.edge_else_body, next)
            } else {
                stringResource(R.string.edge_pipe_body, source?.pipeName.orEmpty())
            }
            Text("$label\n\n$explanation", Modifier.testTag("edge_explanation").verticalScroll(rememberScrollState()))
        },
        confirmButton = {
            InstrumentAuxKey({ onIntent(question.accept()) }, Modifier.testTag("edge_confirm")) {
                Text(stringResource(R.string.edge_break))
            }
        },
        dismissButton = {
            InstrumentAuxKey({ onIntent(question.dismiss()) }, Modifier.testTag("edge_stay")) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
