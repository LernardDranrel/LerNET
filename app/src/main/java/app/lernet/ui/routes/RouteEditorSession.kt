package app.lernet.ui.routes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.lernet.routing.RouteStep
import app.lernet.ui.controls.RouteOwnerDirectory

internal class RouteOverlays(
    pickerState: MutableState<Boolean>,
    transferOpenState: MutableState<Boolean>,
    confirmLeaveState: MutableState<Boolean>,
    leaveToState: MutableState<String?>,
    helpOpenState: MutableState<Boolean>,
    openChannelState: MutableState<String?>,
) {
    var picker by pickerState
    var transferOpen by transferOpenState
    var confirmLeave by confirmLeaveState
    var leaveTo by leaveToState
    var helpOpen by helpOpenState
    var openChannel by openChannelState

    val open get() = picker || confirmLeave || helpOpen || openChannel != null || transferOpen
}

@Composable
internal fun rememberRouteOverlays(owner: String) = RouteOverlays(
    rememberSaveable(owner) { mutableStateOf(false) },
    rememberSaveable(owner) { mutableStateOf(false) },
    rememberSaveable(owner) { mutableStateOf(false) },
    rememberSaveable(owner) { mutableStateOf<String?>(null) },
    rememberSaveable(owner) { mutableStateOf(false) },
    rememberSaveable(owner) { mutableStateOf<String?>(null) },
)

internal class RouteEditorSession(
    val state: RouteEditorUiState,
    val onIntent: (RouteEditorIntent) -> Unit,
    val onBack: () -> Unit,
    val sources: RouteEditorSources,
    val directory: RouteOwnerDirectory,
    val navigation: BranchNavigation,
    val overlays: RouteOverlays,
    val capture: LayoutCapture,
) {
    val heading = directory[state.ownerId]?.let(directory::name) ?: state.profileName
    val needsSave = !state.routesLocked && !state.loading && !state.saved
    val blocked get() = state.editingId != null || state.question != null || state.busy || state.orphansOpen || overlays.open
    val transfer: (() -> Unit)? = if (sources.canTransfer && !state.routesLocked && !state.busy) {
        { overlays.transferOpen = true }
    } else {
        null
    }

    fun change(step: RouteStep) {
        if (!blocked) onIntent(RouteEditorIntent.History(step))
    }

    fun save(open: String? = null) {
        if (state.busy || state.routesLocked || state.question != null) return
        if (capture.latest.isNotEmpty()) onIntent(RouteEditorIntent.SetLayout(capture.latest))
        onIntent(if (open == null) RouteEditorIntent.Save else RouteEditorIntent.SaveAndOpen(open))
    }

    fun leave(target: String?) {
        if (target != null) sources.onOwner(target) else onBack()
    }

    fun requestLeave(target: String?) {
        if (overlays.confirmLeave || target == state.ownerId || state.saving || state.question != null) return
        if (needsSave) {
            overlays.leaveTo = target
            overlays.confirmLeave = true
        } else {
            leave(target)
        }
    }
}
