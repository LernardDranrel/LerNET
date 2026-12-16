package app.lernet.ui.importcfg

import android.content.Context
import android.net.Uri
import app.lernet.config.parse.ImportText
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.transfer.ArchiveReview
import app.lernet.engine.redact.LerNetLog
import app.lernet.settings.AppSettings
import app.lernet.settings.SettingsStore
import app.lernet.ui.expert.ExpertCoordinator
import app.lernet.ui.expert.ExpertExportOffer
import app.lernet.ui.isPickedDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first

/** File handles and configuration secrets never go into the back stack or the saved instance state. */
internal sealed interface ArchiveStage {
    class Reading : ArchiveStage
    class Reviewing(val review: ArchiveReview, val expert: Boolean, val approval: ExpertExportOffer?) : ArchiveStage
    data object Saving : ArchiveStage
}

internal suspend fun Context.readLocalArchive(uri: Uri): String {
    require(uri.isPickedDocument()) { "Нет доступа к файлу" }
    val stream = contentResolver.openInputStream(uri) ?: error("Нет доступа к файлу")
    val scope = currentCoroutineContext()
    return stream.use { input -> ImportText.read(input, ImportText.ARCHIVE_LIMIT) { scope.ensureActive() } }
}

internal suspend fun ArchiveReview.importInto(
    repository: ConfigRepository,
    settings: SettingsStore,
    coordinator: ExpertCoordinator,
    subscriptions: Boolean,
    expert: Boolean = false,
    replace: Boolean = false,
    approval: ExpertExportOffer? = null,
): String? {
    check(!empty && (!replace || expert))
    val before = settings.settings.first()
    var notice: String? = null
    if (expert || workspace) {
        val result = coordinator.importArchive(acceptedText(subscriptions, replace), replace, approval)
        if (result.selectSource) {
            val library = result.library
            val selected = library.selectedProfileId ?: library.profiles.firstOrNull()?.id
            notice = settings.selectImported(before, selected, library.selectedFolderId)
        }
    } else {
        val bundle = repository.importTransfer(accepted(subscriptions), before.defaultDnsPolicy) { id, folder ->
            notice = settings.selectImported(before, id, folder)
        }
        LerNetLog.i(
            "import",
            DiagnosticJournal.wire(
                DiagEvent.IMPORT_RESULT, DiagKind.EDGE,
                "outcome" to "ok", "code" to bundle.profiles.size.toString()
            )
        )
    }
    return notice
}

// Room has already committed. A preferences problem must never invite a second import.
private suspend fun SettingsStore.selectImported(before: AppSettings, id: String?, folder: String?): String? = try {
    reconcileSelection(before.activeProfileId, before.selectedFolderId, id, folder)
    null
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    "Библиотека сохранена. Выберите источник на пульте."
}
