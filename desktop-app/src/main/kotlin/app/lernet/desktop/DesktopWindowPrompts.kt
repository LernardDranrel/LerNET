package app.lernet.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.config.update.UpdateMonitor
import app.lernet.ui.controls.ArchiveReviewDialog
import app.lernet.ui.controls.SubscriptionReviewHost
import app.lernet.ui.controls.WorkspaceExportDialog

/** A hidden window still checks the configured release feed, but cannot take user decisions. */
@Composable
internal fun DesktopWindowPrompts(
    controller: DesktopController,
    ui: DesktopUiState,
    visible: Boolean,
    foreground: Boolean,
    importWorkspace: (suspend (String, Boolean) -> Unit)?,
    monitor: UpdateMonitor = DesktopUpdates.monitor,
    host: DesktopUpdateHost = DesktopUpdates,
) {
    DesktopUpdatePrompt(monitor, host, available = visible && foreground && !ui.busy)
    if (!visible) return
    SubscriptionReviewHost(controller.subscriptions.approval)
    val offer = ui.archive ?: return
    ArchiveReviewDialog(offer.review, offer.expert, dismiss = { controller.archives.dismiss(offer) }) { links, replace ->
        controller.archives.accept(offer, links, replace, importWorkspace)
    }
}

/** Freeze the library and templates when the menu opens the review, before the file chooser. */
internal class DesktopWorkspaceExport {
    private var pending by mutableStateOf<DesktopArchiveOffer?>(null)

    fun review(offer: DesktopArchiveOffer) {
        if (pending == null) pending = offer
    }

    @Composable
    fun Dialog(choose: (DesktopArchiveOffer, ArchiveOptions) -> Unit) {
        val offer = pending ?: return
        WorkspaceExportDialog(requireNotNull(offer.contents), { if (pending === offer) pending = null }) { options ->
            if (pending === offer) {
                pending = null
                choose(offer, options)
            }
        }
    }
}
