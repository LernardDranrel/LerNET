package app.lernet.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.lernet.ui.controls.LaunchModeDialog
import app.lernet.ui.controls.LaunchTarget

/** The console, tray and Retry key all ask about the same resolved member. */
@Composable
internal fun WindowsStartReview(offer: WindowsSelection, controller: DesktopController, elevate: () -> Unit) {
    val ui by controller.state.collectAsState()
    val pending by controller.startRequest.collectAsState()
    val tunnel by controller.tunnel.state.collectAsState()
    if (pending !== offer || offer.before != ui.saved || tunnel.attemptId != offer.attempt) return
    LaunchModeDialog(
        LaunchTarget(
            offer.profile.name,
            folder = offer.folder?.name,
            mode = offer.mode,
            boost = offer.target.boost,
        ),
        dismiss = { controller.cancelStart(offer) },
        confirm = { controller.confirmStart(offer) },
        modifier = Modifier.testTag("folder_start_mode"),
        requestRights = if (offer.needsElevation) {
            (
                {
                    if (controller.approveElevation(offer)) elevate()
                }
                )
        } else {
            null
        },
    )
}
