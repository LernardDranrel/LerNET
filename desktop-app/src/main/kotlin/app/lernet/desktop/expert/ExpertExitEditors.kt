package app.lernet.desktop.expert

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.desktop.RouteCommit
import app.lernet.desktop.RouteEditorModal
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyEditing
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.PolicyScopePicker
import java.util.UUID

@Composable
internal fun ExitFrame.OpenEditors() {
    var writeError by remember(editingChannel, editingProfile, editingFolder) { mutableStateOf<String?>(null) }
    val editState = rememberEditingState(writeError)
    fun commit(policy: NetworkPolicy) {
        if (pendingPolicy != null || editState.busy) return
        if ((policy == editState.draft || policy == state.draft) && state.error == null && writeError == null) {
            closeEditors()
            return
        }
        writeError = null
        val submission = ExpertDraftSubmission.capture(policy, editState)
        pendingPolicy = submission
        onIntent(submission.intent())
    }
    WatchExpertWrite(pendingPolicy, state) { error ->
        writeError = error
        if (error == null) closeEditors()
        pendingPolicy = null
    }
    if (chooseOwner) ChooseOwner()
    editingChannel?.let { channel ->
        EditChannel(channel, editState, ::commit)
    }
    editingProfile?.let { EditProfile(it, editState, ::commit) }
    editingFolder?.let { EditFolder(it, editState, ::commit) }
}

@Composable
internal fun ExitFrame.ExternalEditors() {
    if (externalEditor) {
        ExpertExternalExitEditor(editingExternal, state, onIntent, {
            externalEditor = false
            editingExternal = null
        })
    }
    externalDetails?.let { profile ->
        ExpertExternalExitDetails(profile, state, { externalDetails = null }, {
            editingExternal = profile
            externalDetails = null
            externalEditor = true
        }, { scope ->
            onIntent(ExpertIntent.SelectScope(scope))
            externalDetails = null
            navigation.openRoutes()
        }, copyProfile = duplicate)
    }
    importedInterfaceDetails?.let { profile ->
        ExpertImportedInterfaceDetails(profile, state, { importedInterfaceDetails = null }, { scope ->
            onIntent(ExpertIntent.SelectScope(scope))
            importedInterfaceDetails = null
            navigation.openRoutes()
        })
    }
}

@Composable
private fun ExitFrame.EditChannel(channel: PolicyChannel, editState: ExpertUiState, commit: (NetworkPolicy) -> Unit) {
    ExpertChannelEditor(channel, editState, { editingChannel = null }, { changed ->
        commit(ExpertPolicyEditing.putChannel(editState.draft, changed))
    }, {
        if (ExpertPolicyEditing.channelReferenceCount(editState.draft, channel.id) == 0) {
            commit(ExpertPolicyEditing.deleteChannel(editState.draft, channel.id))
        }
    }, pendingPolicy != null, current = state.draft)
}

@Composable
private fun ExitFrame.EditProfile(id: String, editState: ExpertUiState, commit: (NetworkPolicy) -> Unit) {
    val profile = state.profiles.firstOrNull { it.id == id }
    if (profile == null) {
        SideEffect { editingProfile = null }
    } else if (SubscriptionFolders.owned(profile.subscriptionUrl)) {
        RouteEditorModal(
            "Конфиг подписки",
            { editingProfile = null },
            RouteCommit({ editingProfile = null }, canSave = true, saveText = "Закрыть"),
            showCancel = false,
        ) {
            Text(profile.name, color = ExpertColors.text, fontWeight = FontWeight.SemiBold)
            Text(
                "Оригинал обновляется по подписке. Настройки отдельной копии можно менять независимо от подписки.",
                color = ExpertColors.muted
            )
            if (state.folders.any { it.id == profile.folderId }) {
                InstrumentKey({
                    editingProfile = null
                    editingFolder = profile.folderId
                }) { Text("Настройки папки") }
            }
            if (duplicate != null) {
                InstrumentKey(
                    {
                        duplicate(id)
                        editingProfile = null
                    },
                    Modifier.testTag("expert_subscription_copy"),
                    enabled = !state.busy && !duplication.writing
                ) { Text("Скопировать себе") }
            }
        }
    } else {
        ExpertProfileLifecycleEditor(id, editState, { editingProfile = null }, pendingPolicy != null) { changed ->
            commit(PolicyEditing.putProfile(editState.draft, changed))
        }
    }
}

@Composable
private fun ExitFrame.EditFolder(id: String, editState: ExpertUiState, commit: (NetworkPolicy) -> Unit) {
    val folder = state.folders.firstOrNull { it.id == id }
    if (folder == null) {
        SideEffect { editingFolder = null }
        return
    }
    val subscriptionUrl = folder.subscriptionUrl?.takeIf { SubscriptionFolders.owned(it) }
    ExpertFolderEditor(
        id,
        editState,
        { editingFolder = null },
        pendingPolicy != null,
        commands = SubscriptionCommands(
            onRename = library.onRenameFolder?.let { rename -> { name -> rename(id, name) } },
            onDelete = library.onDeleteFolder,
            onRefresh = if (library.onRefreshSubscription != null && subscriptionUrl != null) {
                { library.onRefreshSubscription(subscriptionUrl) }
            } else {
                null
            },
        ),
    ) { changed ->
        commit(PolicyEditing.putFolder(editState.draft, changed))
    }
}

@Composable
private fun ExitFrame.ChooseOwner() {
    PolicyScopePicker(
        "Чья схема?", rememberPolicyOwners(state), null,
        { chooseOwner = false }
    ) { owner ->
        editingChannel = PolicyChannel(
            UUID.randomUUID().toString(), "", owner,
            if (owner == PolicyScope.Device) {
                PolicyTarget.Block
            } else {
                PolicyTarget.CurrentExit
            }
        )
        chooseOwner = false
    }
}

@Composable
private fun ExitFrame.rememberEditingState(writeError: String?): ExpertUiState {
    val visible = writeError?.let { state.copy(error = it) } ?: state
    return if (editingChannel != null || editingProfile != null || editingFolder != null) {
        rememberExpertEditorState(visible, editingChannel, editingProfile, editingFolder)
    } else {
        state
    }
}
