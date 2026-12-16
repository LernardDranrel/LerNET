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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.transfer.TransferBundle
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.PolicyReviewKey

internal fun ExpertRuntimeState.hasPendingPolicy() = appliedRevision != saved.revision ||
    (appliedPolicy != null && appliedPolicy != saved)

@Composable
internal fun ExpertReviewKey(runtime: ExpertRuntimeState, bundle: TransferBundle, modifier: Modifier = Modifier) {
    PolicyReviewKey(
        runtime.appliedPolicy, runtime.saved, runtime.draft,
        profiles = remember(bundle.profiles) { bundle.profiles.associate { it.id to it.name } },
        folders = remember(bundle.groups) { bundle.groups.associate { it.id to it.name } },
        modifier = modifier
    )
}

@Composable
internal fun ExpertDraftActions(runtime: ExpertRuntimeState, onIntent: (ExpertIntent) -> Unit, bundle: TransferBundle) {
    var replacement by remember(runtime.saved, runtime.draft, runtime.appliedPolicy, runtime.tun, bundle) {
        mutableStateOf<ExpertIntent?>(null)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val editingBusy = runtime.workspaceBusy
        if (runtime.hasDraftChanges || runtime.appliedPolicy != null && runtime.hasPendingPolicy()) {
            ExpertReviewKey(runtime, bundle, Modifier.fillMaxWidth())
        }
        if (runtime.hasDraftChanges) {
            ExpertHint(R.string.expert_draft_hint)
            InstrumentCommand(
                { onIntent(ExpertIntent.SaveDraft) },
                Modifier.fillMaxWidth(),
                enabled = !editingBusy && runtime.draftErrors.isEmpty()
            ) {
                Text(stringResource(R.string.expert_save))
            }
            InstrumentKey(
                { replacement = ExpertIntent.DiscardDraft },
                Modifier.fillMaxWidth().testTag("expert_discard"),
                enabled = !editingBusy
            ) {
                Text(stringResource(R.string.expert_discard))
            }
        }
        if (runtime.phase == ExpertSessionPhase.RUNNING && runtime.hasPendingPolicy()) {
            ApplySavedDraft(runtime, onIntent)
        }
        if (runtime.appliedPolicy != null && runtime.draft != runtime.appliedPolicy) {
            InstrumentKey(
                { replacement = ExpertIntent.RestoreAppliedToDraft },
                Modifier.fillMaxWidth().testTag("expert_restore"), enabled = !editingBusy
            ) {
                Text(stringResource(R.string.expert_restore_applied))
            }
        }
        (runtime.errors + runtime.draftErrors).distinct().forEach {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
    replacement?.let { action ->
        ReplaceDraft(runtime, action, { replacement = null }, onIntent)
    }
}

@Composable
private fun ApplySavedDraft(runtime: ExpertRuntimeState, onIntent: (ExpertIntent) -> Unit) {
    val capabilities = runtime.capabilities
    val live = capabilities.preservesTun && capabilities.atomicRules && capabilities.independentExits
    InstrumentCommand(
        { onIntent(ExpertIntent.ApplySaved) }, Modifier.fillMaxWidth(),
        enabled = live && !runtime.applying && !runtime.hasDraftChanges,
    ) {
        Text(stringResource(if (runtime.applying) R.string.expert_applying else R.string.expert_apply))
    }
    if (!live) ExpertHint(R.string.expert_hot_unavailable)
}

@Composable
private fun ReplaceDraft(
    runtime: ExpertRuntimeState,
    action: ExpertIntent,
    close: () -> Unit,
    onIntent: (ExpertIntent) -> Unit,
) {
    val discard = action == ExpertIntent.DiscardDraft
    InstrumentDialog(
        onDismissRequest = close,
        title = { Text(stringResource(if (discard) R.string.expert_discard_title else R.string.expert_restore_applied)) },
        scroll = rememberScrollState(),
        text = { Text(stringResource(if (discard) R.string.expert_discard_body else R.string.expert_restore_applied_body)) },
        confirmButton = {
            InstrumentCommand(
                {
                    close()
                    onIntent(action)
                }, Modifier.testTag("expert_replace_draft"),
                enabled = !runtime.workspaceBusy
            ) {
                Text(stringResource(if (discard) R.string.expert_discard else R.string.expert_restore_applied))
            }
        },
        dismissButton = { InstrumentAuxKey(close) { Text(stringResource(R.string.cancel)) } },
    )
}
