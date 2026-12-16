package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.config.model.DnsPolicy
import app.lernet.config.parse.ImportText
import app.lernet.engine.text.ImportWords
import app.lernet.ui.controls.ArchiveReviewDialog
import app.lernet.ui.controls.DialogLayout
import app.lernet.ui.controls.DiscardImportDraft
import app.lernet.ui.controls.EmptyCassetteSlot
import app.lernet.ui.controls.ImportDestination
import app.lernet.ui.controls.ImportInput
import app.lernet.ui.controls.ImportModeKeys
import app.lernet.ui.controls.ImportName
import app.lernet.ui.controls.ImportReadout
import app.lernet.ui.controls.ImportSourceKeys
import app.lernet.ui.controls.ImportTapGuard
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.LightGuide
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val LocalWorkspaceImport = staticCompositionLocalOf<WorkspaceImport?> { null }

internal fun chooseInputFile(picture: Boolean): Path? = DesktopDocument.input(picture).choose()

internal suspend fun readDesktopInput(file: Path): String {
    val context = currentCoroutineContext()
    return Files.newInputStream(file).use { input ->
        ImportText.read(input, ImportText.ARCHIVE_LIMIT) { context.ensureActive() }
    }
}

internal fun readFailure(error: Exception, picture: Boolean): String = when (error) {
    is ImportText.TooLarge, is ImportText.Unreadable -> error.message.orEmpty()
    else -> if (picture) ImportWords.QR_FAIL else "Не удалось прочитать файл"
}

@Composable
internal fun FirstDesktopFile(
    receive: (String) -> Unit,
    choose: () -> Path? = { chooseInputFile(false) },
    read: suspend (Path) -> String = ::readDesktopInput,
) {
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf<Job?>(null) }
    fun pick() {
        if (reading != null) return
        problem = null
        val path = runCatching(choose).getOrElse {
            problem = "Не удалось открыть выбор файла"
            null
        } ?: return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val input = try {
                    withContext(Dispatchers.IO) { read(path) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    ensureActive()
                    problem = readFailure(failure, false)
                    return@launch
                }
                ensureActive()
                receive(input)
            } finally {
                if (reading === coroutineContext[Job]) reading = null
            }
        }
        reading = job
        job.start()
    }
    EmptyCassetteSlot(
        ::pick, error = problem,
        cancelRead = reading?.let { job ->
            {
                if (reading === job) {
                    reading = null
                    job.cancel()
                }
            }
        }
    )
}

/** A Compose-owned editor. Only validated, explicitly accepted drafts cross into the controller. */
@Composable
internal fun ImportDialog(
    saved: StoredState,
    onDismiss: () -> Unit,
    initial: String = "",
    initialFolder: String? = null,
    actions: DesktopImportActions,
) {
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val draft = remember { DesktopImportDraft(initial, initialFolder, scope) }
    val taps = remember { ImportTapGuard() }
    val folders = remember(saved.groups) {
        saved.groups.filter { it.subscriptionUrl.isNullOrBlank() }.map { it.id to it.name }
    }
    LaunchedEffect(draft.revision) { draft.inspect() }
    val review = DesktopImportReview(draft, saved, folders, actions, onDismiss) { scroll.scrollTo(scroll.maxValue) }
    InstrumentDialog(
        onDismissRequest = review::leave,
        layout = DialogLayout(modifier = taps.surface.testTag("import_dialog")),
        title = { Text(ImportWords.TITLE) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    review.InputFields()
                }
                review.error?.let { ImportProblem(it) }
            }
        },
        confirmButton = { review.SubmitKey(taps) },
        dismissButton = {
            val cancel = review.visible?.interruptible == true
            InstrumentAuxKey(review::leave, Modifier.testTag("import_cancel"), review.enabled || cancel) {
                Text(if (cancel) "Прервать" else "Отмена")
            }
        }
    )
    review.Confirmations()
}

@Composable
private fun DesktopImportReview.InputFields() {
    ImportDestination(checked, draft.destination, folders, enabled) {
        if (!draft.editing) return@ImportDestination
        draft.destination = it
        draft.issue = null
        draft.generation++
    }
    if (draft.value.isBlank()) Text(ImportWords.HINT, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
    val archive = checked?.inspection?.archive == true
    if (archive) {
        InstrumentAuxKey({ draft.edit("", false) }, Modifier.fillMaxWidth(), enabled) { Text("Убрать архив") }
    } else {
        ImportInput(
            draft.value, enabled, draft.concealed, error != null,
            draft.forced ?: checked?.guess?.mode, { draft.edit(it, false) }
        )
    }
    ImportSourceKeys(enabled, { read() }, { read(false) }, { read(true) })
    ImportReadout(
        checked?.inspection, draft.value, enabled, DnsPolicy.fromStorage(saved.defaultDnsPolicy),
        progress = visible?.progress,
        discard = if (checked?.inspection?.remote == true && checked.ready != null) ::discardResponse else null
    ) { draft.edit(it, draft.concealed) }
    if (!archive) {
        ImportModeKeys(draft.forced, enabled) { if (draft.forced != it) draft.edit(draft.value, draft.concealed, it) }
        ImportName(checked, draft.displayName, enabled) {
            if (!draft.editing) return@ImportName
            draft.displayName = it
            draft.issue = null
            draft.generation++
        }
    }
}

@Composable
private fun ImportProblem(error: String) {
    Text(
        error,
        Modifier.fillMaxWidth().heightIn(max = 92.dp)
            .verticalScroll(rememberScrollState()).testTag("import_error")
            .semantics { liveRegion = LiveRegionMode.Polite },
        color = LightGuide.problem,
        style = MaterialTheme.typography.bodySmall
    )
}

@Composable
private fun DesktopImportReview.SubmitKey(taps: ImportTapGuard) {
    val step = visible?.step
    key(shown, checked, visible) {
        InstrumentCommand({ submit() }, taps.submit.testTag("import_submit"), canSave()) {
            Text(
                when {
                    step == ImportStep.READING -> "Чтение…"
                    step == ImportStep.DOWNLOADING -> "Загружаем…"
                    step != null -> ImportWords.BUSY
                    checked?.inspection?.archive == true -> "Открыть архив"
                    checked?.needsDownload == true -> "Загрузить"
                    else -> ImportWords.ACTION
                }
            )
        }
    }
}

@Composable
private fun DesktopImportReview.Confirmations() {
    if (draft.confirmExit) {
        key(shown) {
            DiscardImportDraft(
                "Импорт не завершён", "При выходе удалим черновик, включая введённое имя.",
                "Остаться", "Выйти без сохранения", { draft.confirmExit = false },
                ::discard,
            )
        }
    }
    draft.preview?.let { offer ->
        ArchiveReviewDialog(offer.review, dismiss = {
            if (draft.preview === offer && draft.generation == shown) draft.preview = null
        }) { links, _ -> submit(offer, links) }
    }
}
