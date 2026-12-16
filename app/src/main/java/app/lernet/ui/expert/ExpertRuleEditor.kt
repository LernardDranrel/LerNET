package app.lernet.ui.expert

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.transfer.TransferBundle
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyEditing
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.ui.controls.DestinationRedirectEditor
import app.lernet.ui.controls.FieldContent
import app.lernet.ui.controls.FieldInput
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCheckLine
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.PolicyParentField
import app.lernet.ui.controls.rememberExpertDismiss
import app.lernet.ui.routes.ConditionsComposer
import app.lernet.ui.routes.RuleEditorDialog
import app.lernet.ui.routes.branchRuleCondition

@Composable
internal fun ExpertRuleEditor(
    initial: PolicyNode,
    scope: PolicyScope,
    bundle: TransferBundle,
    policy: NetworkPolicy,
    onCommit: suspend (PolicyNode, NetworkPolicy) -> String?,
    onDismiss: () -> Unit,
    formMemory: ExpertFormMemory = remember { ExpertFormMemory() },
) {
    val draft = rememberExpertRuleDraft(scope, initial, formMemory)
    val context = remember(policy, scope, bundle, initial) { ExpertRuleContext(scope, initial, policy, bundle) }
    val commitScope = rememberCoroutineScope()
    val close = rememberExpertDismiss(draft.changed(initial), draft.busy, onDismiss)
    LaunchedEffect(draft.edited, draft.redirect) { draft.errors = emptyList() }
    val missingCondition = stringResource(R.string.expert_otherwise_condition_required)
    RuleEditorDialog(
        stringResource(if (context.otherwise) R.string.expert_otherwise_title else R.string.expert_editor_heading),
        onDismiss = close, errors = {
            if (draft.errors.isNotEmpty()) {
                Column(Modifier.heightIn(max = 96.dp).verticalScroll(rememberScrollState())) {
                    draft.errors.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }, actions = {
            InstrumentAuxKey(close, Modifier.testTag("expert_rule_cancel"), enabled = !draft.busy) { Text(stringResource(R.string.cancel)) }
            InstrumentCommand(
                onClick = { draft.submit(commitScope, context, missingCondition, onCommit, onDismiss) },
                enabled = !draft.busy,
                modifier = Modifier.weight(1f).testTag("expert_rule_save_draft"),
            ) { Text(stringResource(R.string.expert_editor_save_draft)) }
        },
    ) {
        draft.ParentAndIdentity(context)
        val inherited = context.links.protected || PolicyBranchEditing.inheritedProtection(context.tree, draft.edited.parentId)
        draft.Protection(inherited)
        draft.MatchAndTarget(context, draft.edited.protected || inherited)
        HorizontalDivider()
        DestinationRedirectEditor(draft.redirect, draft::redirectTo, editable = !draft.busy)
    }
}

@Composable
private fun ExpertRuleDraft.ParentAndIdentity(context: ExpertRuleContext) {
    val tree = context.tree
    val parent = tree.nodes.firstOrNull { it.id == edited.parentId && !edited.detached }
    PolicyParentField(tree, edited, !busy) { if (!busy) edited = it }
    if (parent != null && !parent.otherwise) {
        Text(
            branchRuleCondition(parent),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    if (context.otherwise) {
        ExpertHint(R.string.expert_otherwise_hint)
        if (context.initial.parentId != null && context.isNew) {
            ExpertHint(R.string.expert_otherwise_new_path_hint)
        }
    } else {
        InstrumentField(
            edited.title,
            { if (!busy) edited = edited.copy(title = it) },
            modifier = Modifier.fillMaxWidth().testTag("expert_rule_title"),
            input = FieldInput(singleLine = true),
            content = FieldContent(label = { Text(stringResource(R.string.expert_rule_title)) }),
        )
        ExpertCheckRow(R.string.expert_rule_enabled, edited.enabled) {
            if (!busy) edited = edited.copy(enabled = it)
        }
    }
}

@Composable
private fun ExpertRuleDraft.Protection(inheritedProtection: Boolean) {
    val effectiveProtection = edited.protected || inheritedProtection
    ExpertCheckRow(R.string.expert_rule_protected, effectiveProtection, enabled = !inheritedProtection && !busy) { enabled ->
        if (!busy) {
            edited = edited.copy(
                protected = enabled,
                target =
                if (enabled) PolicyEditing.protectedTarget(edited.target) else edited.target
            )
        }
    }
    if (inheritedProtection) {
        ExpertHint(R.string.expert_protection_inherited)
    } else if (edited.protected) {
        ExpertHint(R.string.expert_protected_hint)
    }
}

@Composable
private fun ExpertRuleDraft.MatchAndTarget(context: ExpertRuleContext, effectiveProtection: Boolean) {
    val hasChildren = context.hasChildren
    val bundle = context.bundle
    val policy = context.policy
    if (!context.otherwise) {
        Text(stringResource(R.string.expert_editor_conditions), style = MaterialTheme.typography.titleMedium)
        ConditionsComposer(
            edited.conditions, {
                if (!busy) edited = edited.copy(conditions = it)
            }, includeProcess = true, requireBlocks = false,
            destination = if (hasChildren) "Дочерние правила" else targetTitle(edited.target, bundle, policy)
        )
    }
    HorizontalDivider()
    Text(stringResource(R.string.expert_path), style = MaterialTheme.typography.titleMedium)
    if (hasChildren) {
        ExpertHint(R.string.expert_otherwise_child_exit_hint)
    } else {
        ExpertTargetSelector(edited.target, context.scope, bundle, policy, effectiveProtection, links = context.links) {
            if (!busy) edited = edited.copy(target = it)
        }
    }
}

@Composable
internal fun ExpertCheckRow(label: Int, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    InstrumentCheckLine(stringResource(label), checked, enabled = enabled, change = onChange)
}

@Composable
internal fun ExpertHint(resource: Int) {
    Text(
        stringResource(resource),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
