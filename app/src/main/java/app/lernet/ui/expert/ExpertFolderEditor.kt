package app.lernet.ui.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.model.FolderRemoval
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.config.transfer.TransferGroup
import app.lernet.engine.policy.ExpertIntent
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.PolicyEditing
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.normalized
import app.lernet.ui.controls.DialogLayout
import app.lernet.ui.controls.DialogList
import app.lernet.ui.controls.FieldContent
import app.lernet.ui.controls.FieldInput
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.RemoveLibraryFolder
import app.lernet.ui.controls.rememberExpertDismiss
import kotlinx.coroutines.launch

private class FolderDraft(title: MutableState<String>, preferred: MutableState<Boolean>) {
    var name by title
    var preferredOpen by preferred
    var confirmDelete by mutableStateOf<FolderRemoval?>(null)
    var refreshMessage by mutableStateOf<String?>(null)
    var saving by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
}

@Composable
internal fun ExpertExitHost.FolderEditor() {
    val folderId = dialogs.folderSettingsId ?: return
    val folder = bundle.groups.firstOrNull { it.id == folderId }
    if (folder == null) {
        SideEffect { dialogs.folderSettingsId = null }
        return
    }
    val name = formMemory.rememberField(folder.id, folder.name) { folder.name }
    val preferred = rememberSaveable(folder.id) { mutableStateOf(false) }
    val draft = remember(folder.id, name, preferred) { FolderDraft(name, preferred) }
    val settings = policy.folderPolicies.firstOrNull { it.folderId == folder.id } ?: FolderPolicy(folder.id)
    val subscription = SubscriptionFolders.owned(folder.subscriptionUrl)
    val close = rememberExpertDismiss(subscription && draft.name != folder.name, draft.saving || writes.editingLibrary) {
        dialogs.folderSettingsId = null
    }
    val update: (FolderPolicy) -> Unit = { updateFolder(settings, it, draft) }
    InstrumentDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.expert_folder_settings)) },
        scroll = rememberScrollState(), layout = DialogLayout(viewport = Modifier.heightIn(max = 420.dp)),
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(folder.name, style = MaterialTheme.typography.titleSmall)
                draft.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (subscription) SubscriptionEditor(folder, draft)
                FolderRules(folder, settings, draft, update)
            }
        },
        confirmButton = {
            InstrumentAuxKey(close, enabled = !draft.saving && !writes.editingLibrary) { Text(stringResource(R.string.expert_node_accept)) }
        },
    )
    val target = draft.confirmDelete
    if (target != null && edits.onDeleteFolder != null) {
        RemoveLibraryFolder(target, { draft.confirmDelete = null }) {
            draft.confirmDelete = null
            writes.writeLibrary({ draft.refreshMessage = "Не удалось удалить подписку." }) {
                draft.refreshMessage = edits.onDeleteFolder(target)
                if (draft.refreshMessage == null && dialogs.folderSettingsId == target.id) dialogs.folderSettingsId = null
            }
        }
    }
    if (draft.preferredOpen) PreferredProfile(folder, settings, draft, update)
}

private fun ExpertExitHost.updateFolder(settings: FolderPolicy, next: FolderPolicy, draft: FolderDraft) {
    if (draft.saving || writes.editingLibrary || next == settings) return
    val changed = PolicyEditing.putFolder(policy, next)
    if (edits.onSaveDraft == null) {
        onIntent(ExpertIntent.EditChecked(policy, changed))
        return
    }
    draft.saving = true
    writes.jobs.launch {
        try {
            draft.error = edits.onSaveDraft(policy, changed)
        } finally {
            draft.saving = false
        }
    }
}

@Composable
private fun ExpertExitHost.SubscriptionEditor(folder: TransferGroup, draft: FolderDraft) {
    if (edits.onRenameFolder != null) SubscriptionName(folder, draft, edits.onRenameFolder)
    val subscriptionUrl = folder.subscriptionUrl
    if (edits.onRefreshSubscription != null && !subscriptionUrl.isNullOrBlank()) {
        val refresh = edits.onRefreshSubscription
        InstrumentKey(
            {
                draft.refreshMessage = null
                writes.writeLibrary({ draft.refreshMessage = "Не удалось обновить список. Повторите попытку." }) {
                    draft.refreshMessage = refresh(subscriptionUrl)
                }
            },
            Modifier.fillMaxWidth().testTag("expert_subscription_refresh"), enabled = !writes.editingLibrary,
        ) { Text(if (writes.editingLibrary) "Подождите…" else stringResource(R.string.expert_subscription_refresh)) }
    }
    draft.refreshMessage?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (edits.onDeleteFolder != null) {
        InstrumentAuxKey(
            {
                draft.confirmDelete = FolderRemoval(
                    folder.id, folder.name, folder.profileIds, folder.subscriptionUrl
                )
            },
            Modifier.testTag("expert_subscription_delete"), enabled = !writes.editingLibrary,
        ) {
            Text(
                stringResource(R.string.expert_subscription_delete),
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun ExpertExitHost.SubscriptionName(
    folder: TransferGroup,
    draft: FolderDraft,
    rename: suspend (String, String) -> Unit,
) {
    InstrumentField(
        draft.name,
        { if (!writes.editingLibrary) draft.name = it },
        Modifier.fillMaxWidth().testTag("expert_subscription_rename"),
        input = FieldInput(singleLine = true),
        content = FieldContent(
            label = { Text(stringResource(R.string.expert_subscription_rename)) },
        ),
    )
    val trimmed = draft.name.trim()
    if (trimmed.isNotEmpty() && trimmed.none(Char::isISOControl) && trimmed != folder.name) {
        InstrumentAuxKey(
            {
                writes.writeLibrary({ draft.refreshMessage = "Не удалось изменить имя. Попробуйте ещё раз." }) {
                    rename(folder.id, trimmed)
                    draft.refreshMessage = "Имя сохранено"
                }
            },
            Modifier.testTag("expert_subscription_rename_apply"), enabled = !writes.editingLibrary && !draft.saving,
        ) { Text(stringResource(R.string.rename)) }
    }
    if (draft.name != folder.name) {
        InstrumentAuxKey({ draft.name = folder.name }, enabled = !writes.editingLibrary) {
            Text("Вернуть имя")
        }
    }
}

@Composable
private fun ExpertExitHost.FolderRules(
    folder: TransferGroup,
    settings: FolderPolicy,
    draft: FolderDraft,
    update: (FolderPolicy) -> Unit,
) {
    Text(
        stringResource(
            when (settings.selection.normalized()) {
                FolderSelection.PREFERRED -> R.string.expert_folder_preferred_hint
                FolderSelection.LATENCY_AT_SELECTION -> R.string.expert_folder_latency_hint
                FolderSelection.STABLE, FolderSelection.LOWEST_LATENCY -> R.string.expert_folder_stable_hint
            },
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(stringResource(R.string.expert_folder_preferred), style = MaterialTheme.typography.labelLarge)
    InstrumentKey(
        { draft.preferredOpen = true },
        Modifier.fillMaxWidth().testTag("expert_folder_preferred_pick"), enabled = !draft.saving && !writes.editingLibrary,
    ) {
        Text(
            bundle.profiles.firstOrNull { it.id == settings.preferredProfileId && it.id in folder.profileIds }?.name
                ?: stringResource(R.string.expert_folder_preferred_none),
        )
    }
    ExpertCheckRow(R.string.expert_folder_swap, settings.autoSwap, enabled = !draft.saving && !writes.editingLibrary) {
        update(settings.copy(autoSwap = it))
    }
    LifecycleSummary(settings.lifecycle) {
        if (!draft.saving && !writes.editingLibrary) dialogs.lifecycleOwner = PolicyScope.Folder(folder.id)
    }
    runtime.evidence.member(folder.id)?.let { selected ->
        Text(
            stringResource(
                R.string.expert_exit_choice_named,
                bundle.profiles.firstOrNull { it.id == selected.profileId }?.name
                    ?: stringResource(R.string.expert_session_profile)
            ),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun ExpertExitHost.PreferredProfile(
    folder: TransferGroup,
    settings: FolderPolicy,
    draft: FolderDraft,
    update: (FolderPolicy) -> Unit,
) {
    InstrumentDialog(
        onDismissRequest = { draft.preferredOpen = false },
        title = { Text(stringResource(R.string.expert_folder_preferred)) },
        text = {
            val members = remember(bundle.profiles, folder.profileIds) {
                val byId = bundle.profiles.associateBy { it.id }
                folder.profileIds.mapNotNull(byId::get)
            }
            var query by formMemory.rememberField(folder.id) { "" }
            val matches = remember(members, query) { members.filter { it.name.contains(query.trim(), true) } }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (members.size > 8 || query.isNotEmpty()) {
                    InstrumentSearch(
                        query, { query = it }, "Найти конфиг",
                        Modifier.fillMaxWidth(), inputModifier = Modifier.testTag("expert_preferred_search")
                    )
                }
                val state = key(query) { rememberLazyListState() }
                DialogList(
                    Modifier.fillMaxWidth().heightIn(max = 360.dp), state = state,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    item("automatic") {
                        InstrumentChoice(
                            settings.preferredProfileId == null, {
                                update(settings.copy(preferredProfileId = null))
                                draft.preferredOpen = false
                            }, { Text(stringResource(R.string.expert_folder_preferred_none)) },
                            Modifier.fillMaxWidth().testTag("expert_preferred_auto")
                        )
                    }
                    items(matches, key = { "config/" + it.id }) { profile ->
                        InstrumentChoice(settings.preferredProfileId == profile.id, {
                            update(settings.copy(preferredProfileId = profile.id))
                            draft.preferredOpen = false
                        }, { Text(profile.name) }, Modifier.fillMaxWidth().testTag("expert_prefer_" + profile.id))
                    }
                    if (matches.isEmpty()) item { Text(if (query.isBlank()) "В папке пока нет конфигов" else "Совпадений нет") }
                }
            }
        },
        confirmButton = { InstrumentAuxKey({ draft.preferredOpen = false }) { Text(stringResource(R.string.cancel)) } },
    )
}
