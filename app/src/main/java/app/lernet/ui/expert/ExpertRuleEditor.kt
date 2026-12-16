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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.transfer.TransferBundle
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyEditing
import app.lernet.routing.policy.PolicyLinkRules
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.routing.policy.PolicyProgramCompiler
import app.lernet.routing.policy.PolicyScope
import app.lernet.ui.controls.DestinationEdit
import app.lernet.ui.controls.DestinationRedirectEditor
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCheckLine
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.PolicyParentField
import app.lernet.ui.controls.rememberExpertDismiss
import app.lernet.ui.routes.ConditionsComposer
import app.lernet.ui.routes.RuleEditorDialog
import app.lernet.ui.routes.branchRuleCondition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    var edited by formMemory.rememberField(scope, initial.id) { initial }
    var address by formMemory.rememberField(scope, initial.id) { initial.redirect?.address.orEmpty() }
    var port by formMemory.rememberField(scope, initial.id) { initial.redirect?.port?.toString().orEmpty() }
    var errors by remember(initial.id) { mutableStateOf(emptyList<String>()) }
    var busy by remember(initial.id) { mutableStateOf(false) }
    val commitScope = rememberCoroutineScope()
    val otherwise = PolicyOtherwise.isOtherwise(initial)
    val tree = remember(policy, scope) { PolicyBranchEditing.displayTree(ExpertEdits.tree(policy, scope)) }
    val links = remember(policy, scope) { PolicyLinkRules(policy, scope) }
    val parent = tree.nodes.firstOrNull { it.id == edited.parentId && !edited.detached }
    val inheritedProtection = links.protected || PolicyBranchEditing.inheritedProtection(tree, edited.parentId)
    val effectiveProtection = edited.protected || inheritedProtection
    val hasChildren = tree.nodes.any { it.parentId == initial.id && it.enabled && !it.detached }
    var redirectEnabled by formMemory.rememberField(scope, initial.id) { initial.redirect != null }
    val redirect = DestinationEdit(redirectEnabled, address, port)
    val dirty = edited != initial ||
        redirectEnabled != (initial.redirect != null) ||
        address != initial.redirect?.address.orEmpty() ||
        port != initial.redirect?.port?.toString().orEmpty()
    val close = rememberExpertDismiss(dirty, busy, onDismiss)
    LaunchedEffect(edited, redirect) { errors = emptyList() }
    val missingCondition = stringResource(R.string.expert_otherwise_condition_required)
    RuleEditorDialog(
        stringResource(if (otherwise) R.string.expert_otherwise_title else R.string.expert_editor_heading),
        onDismiss = close, errors = {
            if (errors.isNotEmpty()) {
                Column(Modifier.heightIn(max = 96.dp).verticalScroll(rememberScrollState())) {
                    errors.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }, actions = {
            InstrumentAuxKey(close, Modifier.testTag("expert_rule_cancel"), enabled = !busy) { Text(stringResource(R.string.cancel)) }
            InstrumentCommand(
                onClick = {
                    if (busy) return@InstrumentCommand
                    val issue = redirect.error
                    if (issue != null) {
                        errors = listOf(issue)
                    } else {
                        val clean = edited.copy(
                            title = edited.title.trim(),
                            conditions = edited.conditions.copy(
                                blocks = edited.conditions.blocks.map { block ->
                                    block.copy(
                                        values = block.values.map(String::trim)
                                            .filter(String::isNotEmpty).distinct(),
                                    )
                                },
                            ),
                            redirect = redirect.redirect(),
                        )
                        if (!otherwise &&
                            clean.conditions.blocks.isEmpty() &&
                            (initial.conditions.blocks.isNotEmpty() || tree.nodes.none { it.id == initial.id })
                        ) {
                            errors = listOf(missingCondition)
                        } else {
                            busy = true
                            commitScope.launch {
                                try {
                                    val (candidate, problems) = withContext(Dispatchers.Default) {
                                        val next = ExpertEdits.putNode(policy, scope, clean)
                                        next to PolicyProgramCompiler.compile(
                                            next, PolicyMigration.inventory(bundle), RoutePlatform.ANDROID,
                                        ).errors.map { it.message }.distinct()
                                    }
                                    if (problems.isNotEmpty()) {
                                        errors = problems
                                    } else {
                                        val failure = onCommit(clean, candidate)
                                        if (failure == null) onDismiss() else errors = listOf(failure)
                                    }
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier.weight(1f).testTag("expert_rule_save_draft"),
            ) { Text(stringResource(R.string.expert_editor_save_draft)) }
        },
    ) {
        PolicyParentField(tree, edited, !busy) { if (!busy) edited = it }
        if (parent != null && !parent.otherwise) {
            Text(
                branchRuleCondition(parent),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (otherwise) {
            ExpertHint(R.string.expert_otherwise_hint)
            if (initial.parentId != null && tree.nodes.none { it.id == initial.id }) {
                ExpertHint(R.string.expert_otherwise_new_path_hint)
            }
        } else {
            InstrumentField(
                edited.title,
                { if (!busy) edited = edited.copy(title = it) },
                label = { Text(stringResource(R.string.expert_rule_title)) },
                modifier = Modifier.fillMaxWidth().testTag("expert_rule_title"), singleLine = true,
            )
            ExpertCheckRow(R.string.expert_rule_enabled, edited.enabled) {
                if (!busy) edited = edited.copy(enabled = it)
            }
        }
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
        if (!otherwise) {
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
            ExpertTargetSelector(edited.target, scope, bundle, policy, effectiveProtection, links = links) {
                if (!busy) edited = edited.copy(target = it)
            }
        }
        HorizontalDivider()
        DestinationRedirectEditor(redirect, { draft ->
            if (!busy) {
                redirectEnabled = draft.enabled
                address = draft.address
                port = draft.port
            }
        }, editable = !busy)
    }
}

@Composable
internal fun ExpertCheckRow(label: Int, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    InstrumentCheckLine(stringResource(label), checked, enabled, change = onChange)
}

@Composable
internal fun ExpertHint(resource: Int) {
    Text(
        stringResource(resource),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
