package app.lernet.desktop

import app.lernet.config.parse.ImportText
import app.lernet.config.policy.ImportSourceChanged
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.engine.text.UserText
import java.nio.file.Files
import java.nio.file.Path
import kotlin.concurrent.thread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException

internal class DesktopArchives(
    private val shelf: DesktopShelf,
    private val tunnel: WindowsBoxProcess,
    private val replaced: () -> Unit,
) {
    private val mutable = shelf.mutable
    private val state = shelf.state

    /** A file picker can outlive the shelf that opened it. Claim the current operation atomically. */
    private fun beginArchive(message: String, preview: DesktopArchive? = null, reading: Boolean = false): Boolean {
        while (true) {
            val current = state.value
            if (current.archive !== preview) return false
            if (current.archiveBusy || (reading && current.changingConnection)) {
                if (preview == null) {
                    shelf.showMessage(
                        if (current.archiveBusy) {
                            "Дождитесь окончания работы с первым архивом."
                        } else {
                            "Идёт переключение подключения. Откройте архив после него."
                        }
                    )
                }
                return false
            }
            if (mutable.compareAndSet(current, current.copy(archive = null, archiveBusy = true).report(message))) return true
        }
    }

    internal fun exportTo(path: Path, offer: DesktopArchiveOffer, options: ArchiveOptions) {
        if (!beginArchive("Создаём архив LerNET")) return
        thread(name = "lernet-windows-export", isDaemon = true) {
            runCatching {
                runBlocking { offer.write(path, options) { state.value.saved } }
            }.onSuccess { mutable.update { it.copy(archiveBusy = false).report("Архив сохранён: $path") } }
                .onFailure { error ->
                    mutable.update {
                        it.copy(archiveBusy = false).report(UserText.withReason("Экспорт не выполнен", error))
                    }
                }
        }
    }

    fun importFrom(path: Path) = open(path, expert = false)

    internal fun open(path: Path, expert: Boolean, approval: DesktopArchiveOffer? = null) {
        if (!beginArchive("Проверяем архив", reading = true)) return
        thread(name = "lernet-windows-read-transfer", isDaemon = true) {
            prepareArchive(expert, approval) {
                Files.newInputStream(path).use { ImportText.read(it, ImportText.ARCHIVE_LIMIT) }
            }
        }
    }

    private fun prepareArchive(expert: Boolean, approval: DesktopArchiveOffer?, read: () -> String) {
        runCatching {
            val raw = read()
            DesktopArchive(DesktopTransfer.review(state.value.saved, raw), expert, approval)
        }.onSuccess { offer ->
            mutable.update { it.copy(archiveBusy = false, archive = offer).report("") }
        }.onFailure { error ->
            val failure = if (error is SerializationException) {
                "Не удалось прочитать архив. Выберите файл экспорта LerNET до 20 МБ."
            } else {
                UserText.of(error, "Не удалось прочитать архив LerNET")
            }
            mutable.update { it.copy(archiveBusy = false).report(failure) }
        }
    }

    fun dismiss(offer: DesktopArchive) {
        mutable.update { if (it.archive === offer) it.copy(archive = null) else it }
    }

    fun accept(
        offer: DesktopArchive,
        subscriptions: Boolean,
        replace: Boolean,
        workspace: (suspend (String, Boolean) -> Unit)? = null
    ) {
        val review = offer.review
        if (review.empty || (replace && !offer.expert)) return
        if (!beginArchive("Сохраняем библиотеку", preview = offer)) return
        thread(name = "lernet-windows-transfer", isDaemon = true) {
            val result = try {
                runBlocking { save(offer, subscriptions, replace, workspace) }
            } catch (_: CancellationException) {
                DesktopImportResult.Refused("Импорт отменён. Чтобы повторить, откройте архив ещё раз.")
            } catch (problem: Exception) {
                DesktopImportResult.Refused(UserText.withReason("Импорт не выполнен", problem))
            }
            val reason = (result as? DesktopImportResult.Refused)?.reason
            mutable.update { ui ->
                val idle = ui.copy(archiveBusy = false)
                if (reason == null) idle else idle.report(reason)
            }
        }
    }

    /** Do not release the importer until the workspace has acknowledged its storage transaction. */
    internal suspend fun save(
        offer: DesktopArchive,
        subscriptions: Boolean,
        replace: Boolean,
        workspace: WorkspaceImport?
    ): DesktopImportResult = withContext(Dispatchers.IO) {
        try {
            val review = offer.review
            check(!review.empty && (!replace || offer.expert))
            if (replace && offer.approval?.matchesLibrary(state.value.saved) != true) throw ImportSourceChanged()
            if (offer.expert || review.workspace) {
                checkNotNull(workspace) { "Откройте рабочую область в режиме «Эксперт»" }
                workspace(review.acceptedText(subscriptions, replace), replace)
                if (replace) replaced()
            } else {
                val bundle = review.accepted(subscriptions)
                check(shelf.change { DesktopTransfer.merge(it, bundle) }) { "Не удалось сохранить импортированные данные" }
            }
            val outcome = if (replace) "Рабочая область заменена" else "Добавлено"
            shelf.showMessage("$outcome · папок ${review.folders}, кассет ${review.profiles}, правил ${review.rules}")
            runCatching {
                tunnel.logDiagnostic(
                    DiagnosticJournal.wire(
                        DiagEvent.IMPORT_RESULT,
                        DiagKind.EDGE, "outcome" to "ok", "code" to review.profiles.toString()
                    )
                )
            }
            DesktopImportResult.Saved
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            runCatching { tunnel.logDiagnostic(DiagnosticJournal.wire(DiagEvent.IMPORT_RESULT, DiagKind.EDGE, "outcome" to "fail")) }
            DesktopImportResult.Refused(UserText.withReason("Импорт не выполнен", error))
        }
    }
}
