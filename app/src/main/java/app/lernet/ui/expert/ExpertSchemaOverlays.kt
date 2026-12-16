package app.lernet.ui.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.transfer.InvalidScheme
import app.lernet.config.transfer.RouteScheme
import app.lernet.config.transfer.SchemeIssue
import app.lernet.engine.policy.ExpertIntent
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyChannelLinks
import app.lernet.routing.policy.PolicyNode
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.PolicyChannelInputs
import app.lernet.ui.controls.PolicyScopePicker
import app.lernet.ui.controls.RouteSchemeDialog
import app.lernet.ui.controls.SchemeTarget
import app.lernet.ui.routes.RuleBranchHelp
import app.lernet.ui.routes.rememberSchemeFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ExpertSchemaSession.Overlays(version: ExpertBoardVersion) {
    if (dialogs.transferOpen) TransferScheme()
    if (dialogs.changes) ChangesDialog(version)
    if (dialogs.help) RuleBranchHelp(navigation.view) { dialogs.help = false }
    if (dialogs.chooseScope) {
        PolicyScopePicker(stringResource(R.string.expert_choose_scope), owners, scope, { dialogs.chooseScope = false }, ::selectOwner)
    }
    dialogs.editing?.takeIf { scope in owners.scopes }?.let { EditRule(it) }
    dialogs.deleting?.let { ConfirmRemoval(it) }
    dialogs.channelDetail?.let { IncomingChannels(it) }
}

@Composable
private fun ExpertSchemaSession.TransferScheme() {
    val onSaveDraft = commands.onSaveDraft
    val choices = owners.choices
    RouteSchemeDialog(
        SchemeTarget(scope, title = owners.name(scope), sources = choices, expert = true),
        read = { id ->
            RouteScheme.expert(owners.name(id), ExpertEdits.tree(policy, id), policy)
        },
        apply = { document ->
            val owner = scope
            val next = withContext(Dispatchers.Default) {
                document.forExpertScope(policy, owner, PolicyMigration.inventory(bundle))
            }
            if (onSaveDraft != null) {
                onSaveDraft(policy, next)?.let {
                    throw InvalidScheme(SchemeIssue.WRITE)
                }
            } else {
                commands.onIntent(ExpertIntent.EditChecked(policy, next))
            }
        },
        close = { dialogs.transferOpen = false },
    ) { rememberSchemeFiles(it) }
}

@Composable
private fun ExpertSchemaSession.ChangesDialog(version: ExpertBoardVersion) {
    InstrumentDialog(
        onDismissRequest = { dialogs.changes = false },
        title = {
            Text(
                when {
                    version.errorCount > 0 -> stringResource(R.string.expert_branch_changes_errors, version.errorCount)
                    version.hasActions -> stringResource(R.string.expert_branch_changes)
                    else -> "О схеме"
                }
            )
        },
        scroll = rememberScrollState(),
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                version.selected?.let { Text("На плате · $it", style = MaterialTheme.typography.titleMedium) }
                version.details?.let { Text(it) }
                if (version.hasActions) {
                    ExpertDraftActions(runtime, commands.onIntent, bundle)
                } else {
                    Text("Выбрать другой шаблон можно на пульте.")
                }
            }
        },
        confirmButton = {
            InstrumentAuxKey({ dialogs.changes = false }, Modifier.testTag("expert_schema_done")) {
                Text(stringResource(R.string.expert_node_accept))
            }
        }
    )
}

@Composable
private fun ExpertSchemaSession.EditRule(node: PolicyNode) {
    val formMemory = commands.formMemory
    val onSaveDraft = commands.onSaveDraft
    val base by formMemory.rememberField(scope, node.id) { policy }
    ExpertRuleEditor(node, scope, bundle, base, onCommit = { next, candidate ->
        if (onSaveDraft == null) return@ExpertRuleEditor "Сохранение недоступно"
        val error = onSaveDraft(base, candidate)
        if (error == null) revealIfMoved(next)
        error
    }, onDismiss = { dialogs.editing = null }, formMemory = formMemory)
}

@Composable
private fun ExpertSchemaSession.IncomingChannels(id: String) {
    val channel = policy.channels.firstOrNull { it.id == id } ?: return
    val links = remember(policy, id) { PolicyChannelLinks(policy, id) }
    val back = { dialogs.channelTrail = dialogs.channelTrail.dropLast(1) }
    InstrumentDialog(
        onDismissRequest = back, title = { Text(stringResource(R.string.expert_channel_incoming)) },
        text = {
            key(id) {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text(
                        stringResource(R.string.expert_channel, channel.name), Modifier.testTag("expert_channel_title"),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(targetTitle(channel.target, bundle, policy), style = MaterialTheme.typography.titleSmall)
                    PolicyChannelInputs(links, owners) { input ->
                        val source = input.channel
                        if (source != null) {
                            dialogs.openChannel(source.id)
                        } else {
                            val ownerTree = PolicyBranchEditing.displayTree(ExpertEdits.tree(policy, input.owner))
                            selectOwner(input.owner)
                            dialogs.editing = ownerTree.nodes.firstOrNull { candidate ->
                                if (input.branch != null) {
                                    candidate.id == input.branch?.id
                                } else {
                                    candidate.otherwise && candidate.parentId == null && !candidate.detached
                                }
                            }
                            dialogs.channelTrail = emptyList()
                        }
                    }
                }
            }
        },
        confirmButton = {
            InstrumentAuxKey(back, Modifier.testTag("expert_channel_up")) {
                Text(stringResource(if (dialogs.channelTrail.size > 1) R.string.expert_channel_previous else R.string.expert_close))
            }
        },
    )
}
