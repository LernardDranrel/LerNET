package app.lernet.desktop.expert

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.lernet.ui.controls.ExpertDnsDialog
import app.lernet.ui.controls.ExpertDnsState
import app.lernet.ui.controls.rememberExpertDismiss

@Composable
internal fun ExpertDnsSettings(state: ExpertUiState, onIntent: (ExpertIntent) -> Unit, onDismiss: () -> Unit) {
    val editor = rememberExpertEditorState(state)
    val original = editor.draft.dns
    var draft by remember { mutableStateOf(original) }
    var pending by remember { mutableStateOf<ExpertDraftSubmission?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val chosen = draft.copy(server = draft.server.trim())
    val changedElsewhere = state.selectedTemplateId != editor.selectedTemplateId ||
        state.saved.revision != editor.draft.revision ||
        state.draft.dns != original &&
        state.draft.dns != chosen
    WatchExpertWrite(pending, state) { error ->
        pending = null
        failure = error
        if (error == null) onDismiss()
    }
    ExpertDnsDialog(
        ExpertDnsState(
            draft,
            networkNote = "Используется DNS текущего подключения к сети. При смене подключения учитываются его настройки.",
            saving = pending != null,
            editable = !state.busy && !changedElsewhere,
            failure = if (changedElsewhere) "DNS уже изменён в другом окне. Закрой форму и открой её снова." else failure,
            reducedMotion = state.reducedMotion,
        ),
        onChange = {
            draft = it
            failure = null
        },
        onSave = { settings ->
            val updated = editor.draft.copy(dns = settings)
            if (updated == state.draft && state.error == null && failure == null) {
                onDismiss()
            } else {
                failure = null
                val submission = ExpertDraftSubmission.capture(updated, editor)
                pending = submission
                onIntent(submission.intent())
            }
        },
        onDismiss = rememberExpertDismiss(draft != original, pending != null, onDismiss),
    )
}
