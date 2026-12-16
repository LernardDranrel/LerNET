package app.lernet.ui.home

import android.content.Context
import android.net.Uri
import app.lernet.R
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.engine.redact.LerNetLog
import app.lernet.engine.text.UserText
import app.lernet.ui.expert.ExpertCoordinator
import app.lernet.ui.expert.ExpertExportOffer
import app.lernet.ui.importcfg.ArchiveStage
import app.lernet.ui.importcfg.importInto
import app.lernet.ui.importcfg.readLocalArchive
import app.lernet.ui.isPickedDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException

/** Capture an export choice once, or wait for explicit confirmation of the reviewed import. */
internal class HomeArchives(
    private val appContext: Context,
    private val library: HomeLibrary,
    private val expertCoordinator: ExpertCoordinator,
    private val notices: SendChannel<String>,
    private val scope: CoroutineScope,
    private val onReplaced: () -> Unit,
) {
    private val exportPicker = LibraryExportPicker()

    internal fun offerExport(groupId: String?, visible: HomeUiState): LibraryExportOffer? =
        LibraryExportOffer.capture(groupId, visible, library.monitor.inventory.value.latest, expertCoordinator.state.value)
            .also { if (it == null) notices.trySend(ArchiveOptions.CHANGED) }

    internal fun beginExport(
        offer: LibraryExportOffer,
        options: ArchiveOptions,
        launch: (String) -> Unit,
    ) {
        if (!exportPicker.launch(offer, options, launch)) {
            notices.trySend(appContext.getString(R.string.expert_picker_missing))
        }
    }

    internal fun finishExport(uri: Uri?) {
        val approval = exportPicker.take()
        if (uri == null) return
        scope.launch {
            if (approval == null) {
                notices.send(appContext.getString(R.string.expert_archive_stale))
                return@launch
            }
            try {
                withContext(Dispatchers.IO) {
                    val raw = approval.offer.encode(
                        approval.options, library.repository, library.settingsStore.settings.first(),
                        expertCoordinator::workspaceForExport
                    )
                    check(uri.isPickedDocument())
                    val stream = appContext.contentResolver.openOutputStream(uri, "wt") ?: error("Нет доступа к файлу")
                    stream.bufferedWriter(Charsets.UTF_8).use { it.write(raw) }
                }
                notices.send("Архив LerNET сохранён")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                notices.send(UserText.withReason("Экспорт не выполнен", error))
            }
        }
    }

    private val pending = MutableStateFlow<ArchiveStage?>(null)
    internal val stage: StateFlow<ArchiveStage?> = pending
    private var readingArchive: Job? = null

    fun importTransfer(uri: Uri, expert: Boolean = false) {
        val reading = ArchiveStage.Reading()
        if (!pending.compareAndSet(null, reading)) return
        val approval = if (expert) ExpertExportOffer(expertCoordinator.state.value) else null
        readingArchive = scope.launch {
            try {
                val review = withContext(Dispatchers.IO) { library.repository.archives.review(appContext.readLocalArchive(uri)) }
                pending.compareAndSet(reading, ArchiveStage.Reviewing(review, expert, approval))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (pending.compareAndSet(reading, null)) archiveFailed(failure)
            }
        }
    }

    internal fun dismissArchive(offer: ArchiveStage) {
        if (offer == ArchiveStage.Saving) return
        val job = readingArchive
        if (pending.compareAndSet(offer, null) && offer is ArchiveStage.Reading) job?.cancel()
    }

    internal fun acceptArchive(offer: ArchiveStage.Reviewing, subscriptions: Boolean, replace: Boolean) {
        if (offer.review.empty || (replace && !offer.expert) || !pending.compareAndSet(offer, ArchiveStage.Saving)) return
        scope.launch {
            try {
                val review = offer.review
                val notice = library.writes.withLock {
                    val saved = withContext(Dispatchers.IO) {
                        review.importInto(
                            library.repository, library.settingsStore, expertCoordinator, subscriptions,
                            offer.expert, replace, offer.approval,
                        )
                    }
                    if (replace) onReplaced()
                    saved
                }
                notices.send(
                    notice ?: if (review.workspace || offer.expert) {
                        appContext.getString(R.string.expert_import_saved)
                    } else {
                        appContext.getString(R.string.archive_counts, review.folders, review.profiles, review.rules)
                    }
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                archiveFailed(failure)
            } finally {
                pending.value = null
            }
        }
    }

    private suspend fun archiveFailed(failure: Exception) {
        LerNetLog.w(
            "import",
            DiagnosticJournal.wire(
                DiagEvent.IMPORT_RESULT, DiagKind.EDGE,
                "outcome" to "fail", "code" to failure.javaClass.simpleName
            )
        )
        val generic = appContext.getString(R.string.expert_import_invalid)
        notices.send(
            if (failure is SerializationException) {
                generic
            } else {
                UserText.of(failure, generic)
            }
        )
    }
}
