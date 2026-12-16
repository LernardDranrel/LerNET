package app.lernet.ui.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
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
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.routes.branchRuleTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ExpertSchemaSession.ConfirmRemoval(offer: BranchRemoval) {
    val onSaveDraft = commands.onSaveDraft
    val id = offer.node.id
    val current = offer.current(this)
    var busy by remember(offer) { mutableStateOf(false) }
    var error by remember(offer) { mutableStateOf<String?>(null) }
    val jobs = rememberCoroutineScope()
    val failure = stringResource(R.string.expert_storage_error)
    val blocked = runtime.workspaceBusy
    val canCommit = current && !blocked && onSaveDraft != null
    val close = { if (!busy) dialogs.deleting = null }
    fun confirm() {
        if (busy || !canCommit || dialogs.deleting !== offer) return
        busy = true
        error = null
        val parent = index.parentId(id)
        jobs.launch {
            try {
                error = onSaveDraft(offer.base, offer.result)
                if (error == null) finishRemoval(offer, parent)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = failure
            } finally {
                busy = false
            }
        }
    }
    InstrumentDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.expert_branch_delete_title)) },
        scroll = rememberScrollState(), text = {
            BranchRemovalSummary(offer, current, busy, blocked, error)
        },
        confirmButton = {
            InstrumentAuxKey(::confirm, Modifier.testTag("expert_delete_confirm"), enabled = canCommit && !busy) {
                Text(stringResource(R.string.expert_remove))
            }
        },
        dismissButton = {
            InstrumentAuxKey(close, Modifier.testTag("expert_delete_cancel"), enabled = !busy) { Text(stringResource(R.string.cancel)) }
        },
    )
}

private fun ExpertSchemaSession.finishRemoval(offer: BranchRemoval, parent: String?) {
    if (dialogs.deleting !== offer) return
    if (navigation.parentId == offer.node.id) navigation.level(parent, index)
    dialogs.deleting = null
}

@Composable
private fun BranchRemovalSummary(offer: BranchRemoval, current: Boolean, busy: Boolean, blocked: Boolean, error: String?) {
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            branchRuleTitle(offer.node), Modifier.testTag("expert_delete_name"),
            style = MaterialTheme.typography.titleMedium
        )
        Text(scopeTitle(offer.scope, offer.inventory))
        if (offer.descendants > 0) Text(stringResource(R.string.expert_delete_children, offer.descendants))
        Text(stringResource(R.string.expert_remove_body))
        if (!current && !busy) {
            Text(stringResource(R.string.expert_edit_conflict), color = MaterialTheme.colorScheme.error)
        } else if (blocked) {
            Text(stringResource(R.string.expert_external_busy))
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
