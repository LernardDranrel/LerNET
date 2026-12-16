package app.lernet.ui.routes

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.lernet.R
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.ui.controls.FieldContent
import app.lernet.ui.controls.FieldFeedback
import app.lernet.ui.controls.FieldInput
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.expert.ExpertCheckRow
import app.lernet.ui.icons.LerNetSymbols

@Composable
internal fun RuleEditorSheet(
    node: RuleNodeRecord,
    state: RouteEditorUiState,
    onIntent: (RouteEditorIntent) -> Unit,
) {
    val isNewDraft = node.id in state.draftNodeIds
    val changed = state.editorChanged
    var confirmDiscard by rememberSaveable(node.id) { mutableStateOf(false) }
    val incomplete = !node.isElseRule() && RuleSheetDismiss.shouldDiscardDraft(node.shownConditions(), isNewDraft)
    val requestClose: () -> Unit = {
        if (changed || incomplete) confirmDiscard = true else onIntent(RouteEditorIntent.CloseEditor)
    }
    RuleEditorDialog(
        stringResource(if (node.isElseRule()) R.string.expert_otherwise_title else R.string.expert_editor_heading),
        onDismiss = requestClose,
        errors = { SheetFieldErrors(state.fieldErrors) },
        actions = {
            InstrumentAuxKey(onClick = requestClose, modifier = Modifier.weight(1f).testTag("route_cancel")) {
                Text(stringResource(if (changed || isNewDraft) R.string.cancel else R.string.close))
            }
            if (!isNewDraft) {
                InstrumentIconKey(
                    onClick = { onIntent(RouteEditorIntent.RequestDelete(node.id)) },
                    modifier = Modifier.testTag("route_delete"),
                ) {
                    Icon(
                        LerNetSymbols.delete(),
                        contentDescription = stringResource(R.string.delete),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
            InstrumentCommand(
                onClick = { onIntent(RouteEditorIntent.DoneEditor) },
                modifier = Modifier.weight(1f).testTag("route_done")
            ) {
                Text(stringResource(R.string.done))
            }
        },
    ) {
        RuleFields(node, state, onIntent)
    }
    if (confirmDiscard) {
        DiscardRule(incomplete, isNewDraft, { confirmDiscard = false }) { onIntent(RouteEditorIntent.CancelEditor) }
    }
}

@Composable
private fun RuleFields(node: RuleNodeRecord, state: RouteEditorUiState, onIntent: (RouteEditorIntent) -> Unit) {
    val nodes = state.nodes
    val locked = state.routesLocked
    val inactive = remember(nodes) { androidInactiveRuleIds(nodes) }
    val rank = RouteFolders.priorityRank(nodes, node)
    RuleTitleField(node, onIntent)
    if (!node.isElseRule()) {
        ExpertCheckRow(
            R.string.expert_rule_enabled,
            node.enabled,
            enabled = !locked && node.id !in inactive
        ) {
            onIntent(RouteEditorIntent.Toggle(node.id))
        }
    }
    if (node.id in inactive) {
        Text(
            stringResource(R.string.route_windows_only_explanation),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    PriorityControls(
        rank = rank,
        maxRank = nodes.count { it.parentId == node.parentId && !it.isElseRule() },
        nodeId = node.id,
        onIntent = onIntent,
        locked = locked || node.isElseRule(),
    )
    if (node.isElseRule()) {
        Text(stringResource(R.string.rule_else_locked))
    } else {
        RuleComposer(node, nodes.any { it.parentId == node.id }, onIntent)
    }
    HorizontalDivider()
    Text(stringResource(R.string.expert_path), style = MaterialTheme.typography.titleMedium)
    ActionChips(node, nodes, state.namingNodeId, onIntent)
    RouteRuleExtras(node, nodes, state.namingNodeId, state.extraPipes, onIntent)
}

@Composable
private fun DiscardRule(incomplete: Boolean, isNewDraft: Boolean, close: () -> Unit, discard: () -> Unit) {
    InstrumentDialog(
        onDismissRequest = close,
        title = { Text(stringResource(if (incomplete) R.string.rule_discard_title else R.string.rule_undo_title)) },
        scroll = rememberScrollState(), text = {
            Text(
                stringResource(
                    when {
                        incomplete -> R.string.rule_discard_body
                        isNewDraft -> R.string.rule_undo_new
                        else -> R.string.rule_undo_hint
                    }
                )
            )
        },
        confirmButton = {
            InstrumentAuxKey(onClick = {
                close()
                discard()
            }, modifier = Modifier.testTag("route_undo_confirm")) {
                Text(stringResource(if (isNewDraft) R.string.rule_discard else R.string.rule_undo_accept))
            }
        },
        dismissButton = {
            InstrumentAuxKey(onClick = close, modifier = Modifier.testTag("route_undo_stay")) {
                Text(stringResource(R.string.rule_stay))
            }
        },
    )
}

@Composable
private fun SheetFieldErrors(errors: List<String>) {
    if (errors.isEmpty()) return
    val more = if (errors.size > 1) " · " + stringResource(R.string.rule_more_errors, errors.size - 1) else ""
    Text(
        routeFieldErrorText(errors.first()) + more,
        modifier = Modifier.fillMaxWidth().testTag("route_editor_error").semantics {
            liveRegion = LiveRegionMode.Polite
        },
        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall
    )
}

@Composable
private fun RuleTitleField(node: RuleNodeRecord, onIntent: (RouteEditorIntent) -> Unit) {
    if (node.isElseRule()) {
        Text(stringResource(R.string.rule_else_name), style = MaterialTheme.typography.titleMedium)
        InstrumentField(
            value = node.title,
            onValueChange = { onIntent(RouteEditorIntent.Update(node.copy(title = it))) },
            modifier = Modifier.fillMaxWidth().testTag("route_title"),
            input = FieldInput(singleLine = true),
            content = FieldContent(label = { Text(stringResource(R.string.field_rule_subtitle)) }),
            feedback = FieldFeedback(supportingText = { Text(stringResource(R.string.field_rule_subtitle_hint)) }),
        )
        return
    }
    InstrumentField(
        value = node.title,
        onValueChange = { onIntent(RouteEditorIntent.Update(node.copy(title = it))) },
        modifier = Modifier.fillMaxWidth().testTag("route_title"),
        input = FieldInput(singleLine = true),
        content = FieldContent(label = { Text(stringResource(R.string.field_rule_title)) }),
        feedback = FieldFeedback(supportingText = { Text(stringResource(R.string.field_rule_title_hint)) }),
    )
}
