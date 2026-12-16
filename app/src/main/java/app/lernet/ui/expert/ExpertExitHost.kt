package app.lernet.ui.expert

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.policy.ExpertExitState
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class ExpertExitHost(
    val runtime: ExpertRuntimeState,
    val bundle: TransferBundle,
    val edits: ExpertWorkspaceEdits,
    val formMemory: ExpertFormMemory,
    val links: ExpertExitLinks,
    val onIntent: (ExpertIntent) -> Unit,
    val unsupportedProfiles: Set<String>,
    val dialogs: ExpertExitDialogs,
    val writes: ExitWrites,
) {
    val policy get() = runtime.draft
}

internal class ExpertExitDialogs(
    editingChannelState: MutableState<PolicyChannel?>,
    chooseOwnerState: MutableState<Boolean>,
    lifecycleOwnerState: MutableState<PolicyScope?>,
    externalEditorState: MutableState<Boolean>,
    externalProfileState: MutableState<TransferProfile?>,
    externalDetailsState: MutableState<TransferProfile?>,
    liveDetailsState: MutableState<ExpertExitState?>,
    folderSettingsIdState: MutableState<String?>,
    profileDetailsState: MutableState<String?>,
) {
    var editingChannel by editingChannelState
    var chooseOwner by chooseOwnerState
    var lifecycleOwner by lifecycleOwnerState
    var externalEditor by externalEditorState
    var externalProfile by externalProfileState
    var externalDetails by externalDetailsState
    var liveDetails by liveDetailsState
    var folderSettingsId by folderSettingsIdState
    var profileDetails by profileDetailsState
}

/** Keep library writes alive while a dialog closes or its originating list row is recycled. */
internal class ExitWrites(val jobs: CoroutineScope, copied: MutableState<String?>) {
    var copiedId by copied
    var editingLibrary by mutableStateOf(false)
        private set

    fun writeLibrary(onFailure: () -> Unit, operation: suspend () -> Unit) {
        if (editingLibrary) return
        editingLibrary = true
        jobs.launch {
            try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                onFailure()
            } finally {
                editingLibrary = false
            }
        }
    }
}
