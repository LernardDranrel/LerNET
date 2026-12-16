package app.lernet.ui.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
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
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyEditing
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.ProfileExitPolicy
import app.lernet.ui.controls.DialogLayout
import app.lernet.ui.controls.ExitTimingEditor
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.rememberExitTiming
import app.lernet.ui.controls.rememberExpertDismiss
import kotlinx.coroutines.launch

@Composable
internal fun ExpertExitHost.Lifecycle() {
    dialogs.lifecycleOwner?.let { owner ->
        val base by formMemory.rememberField(owner) { policy }
        val initial = when (owner) {
            is PolicyScope.Profile -> base.profilePolicies.firstOrNull { it.profileId == owner.id }?.lifecycle
            is PolicyScope.Folder -> base.folderPolicies.firstOrNull { it.folderId == owner.id }?.lifecycle
            PolicyScope.Device -> null
        } ?: ExitLifecyclePolicy()
        val ownerName = when (owner) {
            is PolicyScope.Profile -> bundle.profiles.firstOrNull {
                it.id == owner.id && !SubscriptionFolders.owned(it.subscriptionUrl)
            }?.name
            is PolicyScope.Folder -> bundle.groups.firstOrNull { it.id == owner.id }?.name
            PolicyScope.Device -> null
        }
        val unavailable = if (ownerName != null) {
            null
        } else {
            stringResource(
                if (owner is PolicyScope.Profile) R.string.exit_profile_gone else R.string.exit_folder_gone
            )
        }
        val target = ownerName?.let { name ->
            stringResource(
                if (owner is PolicyScope.Profile) R.string.exit_profile_name else R.string.exit_folder_name, name
            )
        }
        ExpertLifecycleEditor(
            initial, onDismiss = { dialogs.lifecycleOwner = null },
            target = target, unavailable = unavailable, onCommit = { lifecycle ->
                val updated = withLifecycle(base, owner, lifecycle)
                if (edits.onSaveDraft == null) "Сохранение недоступно" else edits.onSaveDraft(base, updated)
            }
        )
    }
}

private fun withLifecycle(base: NetworkPolicy, owner: PolicyScope, lifecycle: ExitLifecyclePolicy): NetworkPolicy =
    when (owner) {
        is PolicyScope.Profile -> PolicyEditing.putProfile(base, ProfileExitPolicy(owner.id, lifecycle))
        is PolicyScope.Folder -> {
            val settings = base.folderPolicies.firstOrNull { it.folderId == owner.id } ?: FolderPolicy(owner.id)
            PolicyEditing.putFolder(base, settings.copy(lifecycle = lifecycle))
        }
        PolicyScope.Device -> base
    }

@Composable
internal fun LifecycleSummary(lifecycle: ExitLifecyclePolicy, onEdit: () -> Unit) {
    Text(
        stringResource(if (lifecycle.coldStart) R.string.expert_cold_start else R.string.expert_lifecycle_warm),
        style = MaterialTheme.typography.bodySmall
    )
    if (lifecycle.coldStart) {
        Text(
            stringResource(R.string.expert_lifecycle_cold, idleDurationTitle(lifecycle.idleTimeoutMs)),
            style = MaterialTheme.typography.bodySmall
        )
    }
    InstrumentKey(onEdit, Modifier.fillMaxWidth().testTag("exit_timing_open")) {
        Text(stringResource(R.string.expert_lifecycle))
    }
}

@Composable
internal fun ExpertLifecycleEditor(
    initial: ExitLifecyclePolicy,
    onDismiss: () -> Unit,
    onCommit: suspend (ExitLifecyclePolicy) -> String?,
    target: String? = null,
    unavailable: String? = null,
) {
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val commitScope = rememberCoroutineScope()
    val timing = rememberExitTiming(initial)
    val scroll = rememberScrollState()
    val notice = unavailable ?: error
    LaunchedEffect(notice) {
        if (notice != null) scroll.scrollTo(0)
    }
    val close = rememberExpertDismiss(timing.modified, busy, onDismiss)
    InstrumentDialog(
        onDismissRequest = close, title = { Text(stringResource(R.string.expert_lifecycle)) },
        scroll = scroll, layout = DialogLayout(viewport = Modifier.heightIn(max = 400.dp)),
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                target?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
                ExitTimingEditor(timing, enabled = !busy && unavailable == null)
                if (target != null) ExpertHint(R.string.expert_lifecycle_priority)
            }
        }, confirmButton = {
            InstrumentCommand(
                onClick = {
                    if (busy || unavailable != null) return@InstrumentCommand
                    val next = timing.value() ?: return@InstrumentCommand
                    busy = true
                    error = null
                    commitScope.launch {
                        try {
                            error = onCommit(next)
                            if (error == null) onDismiss()
                        } finally {
                            busy = false
                        }
                    }
                }, enabled = !busy && unavailable == null && timing.value() != null,
                modifier = Modifier.testTag("exit_timing_save")
            ) { Text(stringResource(R.string.expert_node_accept)) }
        },
        dismissButton = { InstrumentAuxKey(close, enabled = !busy) { Text(stringResource(R.string.cancel)) } }
    )
}
