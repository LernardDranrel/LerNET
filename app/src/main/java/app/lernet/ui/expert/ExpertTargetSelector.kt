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
    var chooseTree by remember(target, choices, protected, scope) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InstrumentKey(onClick = { open = true }, modifier = Modifier.fillMaxWidth().testTag("expert_target")) {
            Text(selected?.second ?: targetTitle(target, bundle, policy), Modifier.weight(1f))
            Icon(LerNetSymbols.expandMore(), contentDescription = null)
        }
        if (target == PolicyTarget.Direct) {
            ExpertHint(if (protected) R.string.expert_direct_forbidden else R.string.expert_direct_route_hint)
        }
        if (protected && target == PolicyTarget.Block) ExpertHint(R.string.expert_protected_block_target)
        val routeScope = when (target) {
            is PolicyTarget.Profile -> target.routeScope
            is PolicyTarget.Folder -> target.routeScope
            PolicyTarget.Direct, PolicyTarget.Block, PolicyTarget.CurrentExit, is PolicyTarget.Channel -> null
        }
        if (target is PolicyTarget.Profile || target is PolicyTarget.Folder) {
            Text(stringResource(R.string.expert_use_target_tree), style = MaterialTheme.typography.labelLarge)
            InstrumentKey({ chooseTree = true }, Modifier.fillMaxWidth().testTag("expert_subtree")) {
                Text(routeScope?.let { directory.name(it) } ?: stringResource(R.string.expert_no_child_tree), Modifier.weight(1f))
                Icon(LerNetSymbols.expandMore(), contentDescription = null)
            }
            if (routeScope != null) {
                ExpertHint(if (protected) R.string.expert_protected_child_tree_hint else R.string.expert_target_tree_hint)
                InstrumentAuxKey(onClick = {
                    onChange(
                        when (target) {
                            is PolicyTarget.Profile -> target.copy(routeScope = null)
                            is PolicyTarget.Folder -> target.copy(routeScope = null)
                        }
                    )
                }, modifier = Modifier.testTag("expert_subtree_clear")) { Text(stringResource(R.string.expert_skip_child_tree)) }
            } else {
                ExpertHint(R.string.expert_only_selected_exit_hint)
            }
            if (chooseTree) {
                val scopes = directory.childScopes(target)
                InstrumentDialog(
                    onDismissRequest = { chooseTree = false }, title = { Text(stringResource(R.string.expert_use_target_tree)) },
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
                                        chooseTree = false
                                        if (owner != routeScope) {
                                            onChange(
                                                when (target) {
                                                    is PolicyTarget.Profile -> target.copy(routeScope = owner)
                                                    is PolicyTarget.Folder -> target.copy(routeScope = owner)
                                                }
                                            )
                                        }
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
                    }, confirmButton = { InstrumentAuxKey({ chooseTree = false }) { Text(stringResource(R.string.cancel)) } }
                )
            }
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
