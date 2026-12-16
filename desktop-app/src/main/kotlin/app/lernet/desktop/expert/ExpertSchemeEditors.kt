package app.lernet.desktop.expert

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyEditing
import app.lernet.routing.policy.PolicyScope

@Composable
internal fun ExpertScheme.Editors() {
    var writeError by remember(editingOpen) { mutableStateOf<String?>(null) }
    val visible = writeError?.let { state.copy(error = it) } ?: state
    val editState = if (editingOpen) {
        rememberExpertEditorState(
            visible, tree.scope, editing?.id, deleting?.node?.id,
            editingChannel?.id, folderSettings, profileSettings
        )
    } else {
        state
    }
    val editTree = remember(editState.draft, tree.scope) {
        if (editState.draft == state.draft) {
            tree
        } else {
            PolicyBranchEditing.displayTree(ExpertPolicyEditing.tree(editState.draft, tree.scope))
        }
    }
    fun commitEditor(updated: NetworkPolicy, onComplete: () -> Unit) {
        if (pendingPolicy != null || editState.busy) return
        if ((updated == state.draft || updated == editState.draft) && state.error == null && writeError == null) {
            onComplete()
            return
        }
        writeError = null
        val submission = ExpertDraftSubmission.capture(updated, editState)
        pendingPolicy = submission
        pendingCompletion = onComplete
        onIntent(submission.intent())
    }
    WatchExpertWrite(pendingPolicy, state) { error ->
        writeError = error
        if (error == null) pendingCompletion?.invoke()
        pendingPolicy = null
        pendingCompletion = null
    }
    editing?.let { node ->
        ExpertRuleEditor(node, editTree, editState, { editing = null }, pendingPolicy != null) { updated ->
            val policy = ExpertPolicyEditing.putNode(editState.draft, tree.scope, updated)
            commitEditor(policy) {
                selectedId = updated.id
                editing = null
            }
        }
    }
    DeleteRule(editState, ::commitEditor)
    ChannelAndOwner(editState, ::commitEditor)
}

@Composable
private fun ExpertScheme.DeleteRule(editState: ExpertUiState, commitEditor: (NetworkPolicy, () -> Unit) -> Unit) {
    deleting?.let { removal ->
        val node = removal.node
        val descendants = ExpertPolicyEditing.descendants(removal.tree, node.id).size - 1
        val stale = pendingPolicy == null && !removal.matches(state)
        val changed = "Схема изменилась. Отмените удаление и проверьте ветку ещё раз."
        ExpertConfirm(
            "Удалить ветку?",
            policyNodeTitle(node) + "\n\n" + if (stale) {
                changed
            } else {
                (
                    when {
                        descendants > 0 ->
                            "Дочерние правила тоже будут удалены ($descendants). " +
                                "Изменение останется в черновике до сохранения."
                        else -> "Изменение останется в черновике. Если это последнее дочернее правило, родитель снова станет конечным."
                    }
                    ) + editState.error?.let { "\n$it" }.orEmpty()
            },
            if (pendingPolicy != null) "Удаляем…" else "Удалить", {
                if (removal.matches(latestState) && !latestState.busy) {
                    commitEditor(
                        ExpertPolicyEditing.deleteNode(editState.draft, tree.scope, node.id)
                    ) {
                        selectedId = null
                        deleting = null
                    }
                }
            }, { if (pendingPolicy == null) deleting = null }, pending = pendingPolicy != null,
            enabled = !stale && !editState.busy,
        )
    }
}

@Composable
private fun ExpertScheme.ChannelAndOwner(editState: ExpertUiState, commitEditor: (NetworkPolicy, () -> Unit) -> Unit) {
    editingChannel?.let { channel ->
        ExpertChannelEditor(channel, editState, { editingChannel = null }, { changed ->
            commitEditor(ExpertPolicyEditing.putChannel(editState.draft, changed)) {
                editingChannel = null
            }
        }, {
            if (ExpertPolicyEditing.channelReferenceCount(editState.draft, channel.id) == 0) {
                commitEditor(ExpertPolicyEditing.deleteChannel(editState.draft, channel.id)) { editingChannel = null }
            }
        }, pendingPolicy != null, current = state.draft)
    }
    if (folderSettings) {
        (state.selectedScope as? PolicyScope.Folder)?.let { scope ->
            ExpertFolderEditor(scope.id, editState, { folderSettings = false }, pendingPolicy != null) { changed ->
                commitEditor(PolicyEditing.putFolder(editState.draft, changed)) { folderSettings = false }
            }
        }
    }
    if (profileSettings) {
        (state.selectedScope as? PolicyScope.Profile)?.let { scope ->
            ExpertProfileLifecycleEditor(scope.id, editState, { profileSettings = false }, pendingPolicy != null) { changed ->
                commitEditor(PolicyEditing.putProfile(editState.draft, changed)) { profileSettings = false }
            }
        }
    }
}
