package app.lernet.ui.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyChannelLinks
import app.lernet.routing.policy.PolicyEditing
import app.lernet.routing.policy.PolicyProgramCompiler
import app.lernet.ui.controls.ExitTimingEditor
import app.lernet.ui.controls.FieldContent
import app.lernet.ui.controls.FieldInput
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.PolicyChannelInputs
import app.lernet.ui.controls.PolicyOwners
import app.lernet.ui.controls.RemovePolicyChannel
import app.lernet.ui.controls.rememberExitTiming
import app.lernet.ui.controls.rememberExpertDismiss
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class ChannelWrite(private val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

    fun save(success: () -> Unit, commit: suspend () -> String?) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                error = commit()
                if (error == null) success()
            } finally {
                busy = false
            }
        }
    }
}

private fun removableChannel(initial: PolicyChannel, base: NetworkPolicy, current: NetworkPolicy, links: PolicyChannelLinks) =
    links.inputs.isEmpty() && current.revision == base.revision && current.channels.singleOrNull { it.id == initial.id } == initial

@Composable
internal fun ExpertChannelEditor(
    initial: PolicyChannel,
    base: NetworkPolicy,
    bundle: TransferBundle,
    formMemory: ExpertFormMemory,
    onDismiss: () -> Unit,
    current: NetworkPolicy = base,
    onSaveDraft: (suspend (NetworkPolicy, NetworkPolicy) -> String?)?,
) {
    var channel by formMemory.rememberField(initial.id) { initial }
    val commitScope = rememberCoroutineScope()
    val write = remember(initial.id, commitScope) { ChannelWrite(commitScope) }
    val busy = write.busy
    var deleting by remember(initial.id) { mutableStateOf(false) }
    val timing = rememberExitTiming(initial.lifecycle, initial.id)
    val existing = base.channels.any { it.id == initial.id }
    val links = remember(current, initial.id) { PolicyChannelLinks(current, initial.id) }
    val removable = !busy && removableChannel(initial, base, current, links)
    val close = rememberExpertDismiss(channel != initial || timing.modified, busy, onDismiss)
    fun persist(value: PolicyChannel?) = write.save(onDismiss) {
        val (candidate, problem) = changeChannel(base, bundle, initial.id, value)
        problem ?: if (onSaveDraft == null) "Сохранение недоступно" else onSaveDraft(base, candidate)
    }
    InstrumentDialog(close, title = {
        Text(stringResource(if (existing) R.string.expert_channel_edit else R.string.expert_channel_add))
    }, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            write.error?.let {
                Text(
                    it, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.heightIn(max = 94.dp).verticalScroll(rememberScrollState())
                )
            }
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ChannelProperties(channel, base, bundle, links, existing, busy) {
                    channel = it
                    write.error = null
                }
                ExitTimingEditor(timing, enabled = !busy)
                if (existing && links.inputs.isEmpty()) {
                    InstrumentAuxKey({ deleting = true }, Modifier.testTag("expert_channel_delete"), enabled = removable) {
                        Text(stringResource(R.string.expert_channel_remove), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }, confirmButton = {
        InstrumentCommand(onClick = {
            val life = timing.value() ?: return@InstrumentCommand
            persist(channel.copy(name = channel.name.trim(), lifecycle = life))
        }, modifier = Modifier.testTag("expert_channel_save"), enabled = !busy && channel.name.isNotBlank() && timing.value() != null) {
            Text(stringResource(R.string.expert_node_accept))
        }
    }, dismissButton = {
        InstrumentAuxKey(close, Modifier.testTag("expert_channel_cancel"), enabled = !busy) { Text(stringResource(R.string.cancel)) }
    })
    if (deleting) {
        RemovePolicyChannel(initial.name, { deleting = false }, removable) {
            deleting = false
            if (removable) persist(null)
        }
    }
}

private suspend fun changeChannel(base: NetworkPolicy, bundle: TransferBundle, id: String, value: PolicyChannel?) =
    withContext(Dispatchers.Default) {
        val next = if (value == null) {
            PolicyEditing.deleteChannel(base, id)
        } else {
            PolicyEditing.putChannel(base, value)
        }
        val issues = if (value == null) {
            emptyList()
        } else {
            PolicyProgramCompiler.compile(
                next, PolicyMigration.inventory(bundle), RoutePlatform.ANDROID
            ).errors
        }
        next to issues.firstOrNull()?.message
    }

@Composable
private fun ChannelProperties(
    channel: PolicyChannel,
    base: NetworkPolicy,
    bundle: TransferBundle,
    links: PolicyChannelLinks,
    existing: Boolean,
    busy: Boolean,
    update: (PolicyChannel) -> Unit,
) {
    val owners = remember(bundle.groups, bundle.profiles, bundle.rules) { PolicyOwners.library(bundle) }
    Text(owners.name(channel.owner), style = MaterialTheme.typography.labelLarge)
    InstrumentField(
        channel.name,
        { if (!busy) update(channel.copy(name = it)) },
        modifier = Modifier.fillMaxWidth().testTag("expert_channel_name"),
        input = FieldInput(singleLine = true),
        content = FieldContent(label = { Text(stringResource(R.string.expert_channel_name)) }),
    )
    ExpertHint(R.string.expert_channel_hint)
    if (existing) {
        Text(stringResource(R.string.expert_channel_incoming), style = MaterialTheme.typography.labelLarge)
        PolicyChannelInputs(links, owners)
    }
    ExpertTargetSelector(channel.target, channel.owner, bundle, base, links.protected, links.rules) {
        if (!busy) update(channel.copy(target = it))
    }
}
