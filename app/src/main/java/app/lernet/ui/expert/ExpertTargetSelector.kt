package app.lernet.ui.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.transfer.TransferBundle
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyLinkRules
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.UnavailableFallback
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentRadioLine
import app.lernet.ui.controls.PatchBayDialog
import app.lernet.ui.controls.PolicyOwners
import app.lernet.ui.controls.portId
import app.lernet.ui.icons.LerNetSymbols

@Composable
internal fun ExpertTargetSelector(
    target: PolicyTarget,
    scope: PolicyScope,
    bundle: TransferBundle,
    policy: NetworkPolicy,
    protected: Boolean,
    links: PolicyLinkRules = remember(policy, scope) { PolicyLinkRules(policy, scope) },
    onChange: (PolicyTarget) -> Unit,
) {
    val directory = remember(bundle.groups, bundle.profiles, bundle.rules) { PolicyOwners.library(bundle) }
    val choices = remember(directory, policy.channels, scope, links) { directory.targets(policy, scope, links) }
    val selected = remember(choices, target) { choices.firstOrNull { portId(it.first) == portId(target) } }
    var open by remember(target, choices, protected) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InstrumentKey(onClick = { open = true }, modifier = Modifier.fillMaxWidth().testTag("expert_target")) {
            Text(selected?.second ?: targetTitle(target, bundle, policy), Modifier.weight(1f))
            Icon(LerNetSymbols.expandMore(), contentDescription = null)
        }
        if (target == PolicyTarget.Direct) {
            ExpertHint(if (protected) R.string.expert_direct_forbidden else R.string.expert_direct_route_hint)
        }
        if (protected && target == PolicyTarget.Block) ExpertHint(R.string.expert_protected_block_target)
        TreeSelection(target, protected, directory, links, onChange)
    }
    if (open) {
        PatchBayDialog(
            stringResource(R.string.expert_path), choices, selected?.first,
            { !protected || it != PolicyTarget.Direct }, { open = false }
        ) {
            if (portId(it) != portId(target)) onChange(it)
            open = false
        }
    }
}

@Composable
private fun ChildTreeKey(routeScope: PolicyScope?, protected: Boolean, directory: PolicyOwners, open: () -> Unit) {
    Text(stringResource(R.string.expert_use_target_tree), style = MaterialTheme.typography.labelLarge)
    InstrumentKey(open, Modifier.fillMaxWidth().testTag("expert_subtree")) {
        Text(routeScope?.let { directory.name(it) } ?: stringResource(R.string.expert_no_child_tree), Modifier.weight(1f))
        Icon(LerNetSymbols.expandMore(), contentDescription = null)
    }
    if (routeScope != null) {
        ExpertHint(if (protected) R.string.expert_protected_child_tree_hint else R.string.expert_target_tree_hint)
    } else {
        ExpertHint(R.string.expert_only_selected_exit_hint)
    }
}

@Composable
private fun TreePicker(
    target: PolicyTarget,
    routeScope: PolicyScope?,
    directory: PolicyOwners,
    links: PolicyLinkRules,
    close: () -> Unit,
    select: (PolicyScope?) -> Unit,
) {
    val scopes = directory.childScopes(target)
    InstrumentDialog(
        onDismissRequest = close, title = { Text(stringResource(R.string.expert_use_target_tree)) },
        scroll = rememberScrollState(), text = {
            Column(Modifier.fillMaxWidth()) {
                val safe = scopes.filter(links::mayEnter)
                (listOf<PolicyScope?>(null) + safe).forEach { owner ->
                    val tag = when (owner) {
                        null -> "none"
                        is PolicyScope.Profile -> "profile"
                        is PolicyScope.Folder -> "folder"
                        PolicyScope.Device -> "device"
                    }
                    InstrumentRadioLine(
                        owner == routeScope,
                        owner?.let { directory.name(it) } ?: stringResource(R.string.expert_no_child_tree),
                        onClick = {
                            close()
                            select(owner)
                        }, modifier = Modifier.testTag("expert_subtree_" + tag)
                    )
                }
                if (safe.size != scopes.size) {
                    Text(
                        stringResource(R.string.expert_tree_cycle_explanation),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }, confirmButton = { InstrumentAuxKey(close) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
private fun TargetFallback(target: PolicyTarget, protected: Boolean, onChange: (PolicyTarget) -> Unit) {
    if (target !is PolicyTarget.Profile && target !is PolicyTarget.Folder) return
    val fallback = when (target) {
        is PolicyTarget.Profile -> target.fallback
        is PolicyTarget.Folder -> target.fallback
    }
    fun selectFallback(choice: UnavailableFallback) {
        onChange(
            when (target) {
                is PolicyTarget.Profile -> target.copy(fallback = choice)
                is PolicyTarget.Folder -> target.copy(fallback = choice)
            }
        )
    }
    if (protected) {
        if (fallback == UnavailableFallback.BLOCK) {
            ExpertHint(R.string.expert_fallback_locked)
        } else {
            ExpertHint(R.string.expert_fallback_conflict)
            InstrumentAuxKey({ selectFallback(UnavailableFallback.BLOCK) }, Modifier.testTag("expert_fallback_fix")) {
                Text(stringResource(R.string.expert_fix_fallback))
            }
        }
    } else {
        Text(stringResource(R.string.expert_fallback), style = MaterialTheme.typography.labelLarge)
        UnavailableFallback.entries.forEach { choice ->
            val title = if (choice == UnavailableFallback.BLOCK) R.string.expert_fallback_block else R.string.expert_fallback_direct
            InstrumentRadioLine(
                fallback == choice, stringResource(title), { selectFallback(choice) },
                Modifier.testTag("expert_fallback_" + choice.name)
            )
        }
        if (fallback == UnavailableFallback.DIRECT) ExpertHint(R.string.expert_fallback_direct_hint)
    }
}

@Composable
private fun TreeSelection(
    target: PolicyTarget,
    protected: Boolean,
    directory: PolicyOwners,
    links: PolicyLinkRules,
    onChange: (PolicyTarget) -> Unit,
) {
    if (target !is PolicyTarget.Profile && target !is PolicyTarget.Folder) return
    var chooseTree by remember(target, directory, protected, links) { mutableStateOf(false) }
    val routeScope = when (target) {
        is PolicyTarget.Profile -> target.routeScope
        is PolicyTarget.Folder -> target.routeScope
    }
    ChildTreeKey(routeScope, protected, directory) { chooseTree = true }
    val changeScope: (PolicyScope?) -> Unit = { owner ->
        if (owner != routeScope) {
            onChange(
                when (target) {
                    is PolicyTarget.Profile -> target.copy(routeScope = owner)
                    is PolicyTarget.Folder -> target.copy(routeScope = owner)
                }
            )
        }
    }
    if (routeScope != null) {
        InstrumentAuxKey({ changeScope(null) }, Modifier.testTag("expert_subtree_clear")) {
            Text(stringResource(R.string.expert_skip_child_tree))
        }
    }
    if (chooseTree) {
        TreePicker(target, routeScope, directory, links, { chooseTree = false }, changeScope)
    }
    TargetFallback(target, protected, onChange)
}
