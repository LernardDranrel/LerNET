package app.lernet.desktop.expert

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.lernet.ui.controls.ExpertDnsDialog

@Composable
internal fun ExpertDnsSettings(state: ExpertUiState, onIntent: (ExpertIntent) -> Unit, onDismiss: () -> Unit) {
    val original = remember { state.draft.dns }
    var draft by remember { mutableStateOf(original) }
    var pending by remember { mutableStateOf<ExpertDraftSubmission?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val chosen = draft.copy(server = draft.server.trim())
    val changedElsewhere = state.draft.dns != original && state.draft.dns != chosen
    LaunchedEffect(state.draft, state.error, state.events.lastOrNull()?.id, pending) {
        when (pending?.response(state)) {
            ExpertDraftResponse.CONFIRMED -> {
                pending = null
                onDismiss()
            }
            ExpertDraftResponse.FAILED -> {
                pending = null
                failure = state.error
            }
            ExpertDraftResponse.WAITING, null -> Unit
        }
    }
    ExpertDnsDialog(
        draft = draft,
        onChange = {
            draft = it
            failure = null
        },
        onSave = { settings ->
            val updated = state.draft.copy(dns = settings)
            if (updated == state.draft && state.error == null) {
                onDismiss()
            } else {
                failure = null
                pending = ExpertDraftSubmission.capture(updated, state)
                onIntent(ExpertIntent.EditPolicy(updated))
            }
        },
        onDismiss = onDismiss,
        networkNote = "Используется DNS текущего подключения к сети. При смене подключения учитываются его настройки.",
        saving = pending != null,
        editable = !state.busy && !changedElsewhere,
        failure = if (changedElsewhere) "DNS уже изменён в другом окне. Закрой форму и открой её снова." else failure,
        reducedMotion = state.reducedMotion,
    )
}
