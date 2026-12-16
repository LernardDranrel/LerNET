package app.lernet.desktop

import app.lernet.config.parse.ImportPlan
import app.lernet.engine.text.ImportWords
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * A button is bound to the exact plan and operation visible in its frame. An older Cancel
 * cannot interrupt a newer download, and a double tap cannot skip the downloaded review.
 */
internal class DesktopImportReview(
    val draft: DesktopImportDraft,
    val saved: StoredState,
    val folders: List<Pair<String, String>>,
    private val actions: DesktopImportActions,
    private val onDismiss: () -> Unit,
    private val revealResponse: suspend () -> Unit,
) {
    val shown = draft.generation
    val checked = draft.plan
    val visible = draft.work
    val enabled = visible == null
    val error = if (visible?.progress != null) {
        null
    } else {
        draft.issue ?: checked?.errors?.joinToString("\n") { it.message }?.ifBlank { null }
    }

    private val current get() = draft.generation == shown && draft.work === visible

    fun leave() {
        if (draft.confirmExit || draft.preview != null || !current) return
        when {
            visible?.interruptible == true -> {
                draft.work = null
                visible.job.cancel()
            }
            visible != null -> Unit
            draft.value.isNotBlank() || draft.displayName.isNotBlank() -> draft.confirmExit = true
            else -> onDismiss()
        }
    }

    fun discard() {
        if (draft.confirmExit && draft.work == null && current) onDismiss()
    }

    fun discardResponse() {
        if (!draft.editing || !current || checked == null || draft.plan !== checked) return
        draft.issue = null
        draft.plan = checked.discardResponse()
        draft.generation++
    }

    fun read(picture: Boolean? = null) {
        if (!draft.editing || !current) return
        draft.issue = null
        val file = if (picture == null) {
            null
        } else {
            try {
                actions.choose(picture) ?: return
            } catch (_: Exception) {
                draft.issue = "Не удалось открыть выбор файла"
                return
            }
        }
        draft.begin(shown, ImportStep.READING) {
            try {
                val input = withContext(Dispatchers.IO) {
                    when {
                        file == null -> actions.paste()
                        picture == true -> DesktopQr.readFile(file) { ensureActive() }
                        else -> readDesktopInput(file)
                    }
                }
                ensureActive()
                draft.work = null
                if (input.isNullOrBlank()) {
                    draft.issue = if (file == null) "В буфере обмена нет текста" else ImportWords.QR_NONE
                } else {
                    draft.edit(input, true, null)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ensureActive()
                draft.issue = if (file == null) "Не удалось прочитать буфер обмена" else readFailure(failure, picture == true)
            }
        }
    }

    fun canSave(): Boolean {
        val review = checked ?: return false
        if (!enabled || !review.canSubmit) return false
        if (review.canName && draft.displayName.any(Char::isISOControl)) return false
        return review.inspection.remote ||
            review.inspection.archive ||
            draft.destination == null ||
            folders.any { it.first == draft.destination }
    }

    fun submit(offer: DesktopArchive? = null, subscriptions: Boolean = false) {
        val review = checked ?: return
        if (!current || draft.plan !== review || draft.confirmExit) return
        if (!canSave() || draft.preview !== offer) return
        val input = draft.value
        val name = draft.displayName
        val folder = draft.destination
        draft.preview = null
        draft.issue = null
        if (review.needsDownload) draft.concealed = true
        draft.begin(shown, if (review.needsDownload) ImportStep.DOWNLOADING else ImportStep.SAVING) {
            try {
                val result = when {
                    offer != null -> actions.restore(offer, subscriptions)
                    review.inspection.archive -> {
                        draft.preview = withContext(Dispatchers.IO) { DesktopArchive(DesktopTransfer.review(saved, input), false) }
                        return@begin
                    }
                    review.needsDownload -> {
                        val response = withContext(Dispatchers.IO) { actions.download(review) }
                        ensureActive()
                        draft.plan = response
                        draft.work = null
                        revealResponse()
                        return@begin
                    }
                    else -> withContext(Dispatchers.IO) { actions.save(review, folder, name) }
                }
                finish(result, review)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ensureActive()
                draft.issue = "Не удалось завершить импорт. Черновик остался на экране."
            }
        }
    }

    private fun finish(result: DesktopImportResult, review: ImportPlan) {
        when (result) {
            DesktopImportResult.Saved -> onDismiss()
            is DesktopImportResult.Refused -> {
                if (result.refreshReview) draft.plan = review.discardResponse()
                draft.issue = result.reason
            }
        }
    }
}
