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
import androidx.compose.runtime.mutableLongStateOf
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
import app.lernet.config.net.SourceProgress
import app.lernet.config.parse.GuessedMode
import app.lernet.config.parse.ImportPlan
import app.lernet.config.parse.ImportText
import app.lernet.engine.text.ImportWords
import app.lernet.ui.controls.ArchiveReviewDialog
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
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val LocalWorkspaceImport = staticCompositionLocalOf<WorkspaceImport?> { null }

private fun chooseInputFile(picture: Boolean): Path? = DesktopDocument.input(picture).choose()

internal suspend fun readDesktopInput(file: Path): String {
    val context = currentCoroutineContext()
    return Files.newInputStream(file).use { input ->
        ImportText.read(input, ImportText.ARCHIVE_LIMIT) { context.ensureActive() }
    }
}

private fun readFailure(error: Exception, picture: Boolean): String = when (error) {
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

private enum class ImportStep { READING, DOWNLOADING, SAVING }

private class ImportWork(val step: ImportStep, val job: Job, val progress: SourceProgress?) {
    val interruptible get() = step != ImportStep.SAVING
}

/** A Compose-owned editor. Only validated, explicitly accepted drafts cross into the controller. */
@Composable
internal fun ImportDialog(
    saved: StoredState,
    onDismiss: () -> Unit,
    initial: String = "",
    initialFolder: String? = null,
    download: suspend (ImportPlan) -> ImportPlan,
    save: (ImportPlan, String?, String) -> DesktopImportResult,
    restore: suspend (DesktopArchive, Boolean) -> DesktopImportResult,
    choose: (Boolean) -> Path? = ::chooseInputFile,
    paste: () -> String? = { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String },
) {
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    var value by remember { mutableStateOf(initial) }
    var concealed by remember { mutableStateOf(initial.isNotEmpty()) }
    var displayName by remember { mutableStateOf("") }
    var destination by remember { mutableStateOf(initialFolder) }
    var forced by remember { mutableStateOf<GuessedMode?>(null) }
    var plan by remember { mutableStateOf<ImportPlan?>(null) }
    var preview by remember { mutableStateOf<DesktopArchive?>(null) }
    var issue by remember { mutableStateOf<String?>(null) }
    var work by remember { mutableStateOf<ImportWork?>(null) }
    var confirmExit by remember { mutableStateOf(false) }
    var revision by remember { mutableLongStateOf(0L) }
    // A fast failure or download can finish between two events from the same rendered key.
    var generation by remember { mutableLongStateOf(0L) }
    val taps = remember { ImportTapGuard() }
    val shown = generation
    val checked = plan
    val visible = work
    val folders = remember(saved.groups) {
        saved.groups.filter { it.subscriptionUrl.isNullOrBlank() }.map { it.id to it.name }
    }
    fun edit(input: String, hide: Boolean, mode: GuessedMode? = forced) {
        if (work != null || confirmExit || preview != null) return
        value = input
        concealed = hide
        forced = mode
        issue = null
        plan = null
        revision++
        generation++
    }
    LaunchedEffect(revision) {
        val token = revision
        val input = value
        val mode = forced
        if (input.isNotBlank()) {
            delay(180)
            try {
                val checked = withContext(Dispatchers.Default) { ImportPlan.review(input, mode) }
                if (token == revision) plan = checked
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (token == revision) issue = "Не удалось проверить формат."
            }
        }
    }
    fun begin(step: ImportStep, operation: suspend CoroutineScope.() -> Unit) {
        if (work != null || generation != shown) return
        generation++
        val progress = if (step == ImportStep.DOWNLOADING) SourceProgress() else null
        val job = scope.launch(progress ?: EmptyCoroutineContext, start = CoroutineStart.LAZY) {
            try {
                operation()
            } finally {
                if (work?.job === coroutineContext[Job]) work = null
            }
        }
        work = ImportWork(step, job, progress)
        job.start()
    }
    fun read(picture: Boolean? = null) {
        if (work != null || confirmExit || preview != null || generation != shown) return
        issue = null
        val file = if (picture == null) {
            null
        } else {
            try {
                choose(picture) ?: return
            } catch (_: Exception) {
                issue = "Не удалось открыть выбор файла"
                return
            }
        }
        begin(ImportStep.READING) {
            try {
                val input = withContext(Dispatchers.IO) {
                    when {
                        file == null -> paste()
                        picture == true -> DesktopQr.readFile(file) { ensureActive() }
                        else -> readDesktopInput(file)
                    }
                }
                ensureActive()
                work = null
                if (input.isNullOrBlank()) {
                    issue = if (file == null) "В буфере обмена нет текста" else ImportWords.QR_NONE
                } else {
                    edit(input, true, null)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ensureActive()
                issue = if (file == null) "Не удалось прочитать буфер обмена" else readFailure(failure, picture == true)
            }
        }
    }
    fun leave() {
        if (confirmExit || preview != null || work !== visible || generation != shown) return
        when {
            visible?.interruptible == true -> {
                work = null
                visible.job.cancel()
            }
            visible != null -> Unit
            value.isNotBlank() || displayName.isNotBlank() -> confirmExit = true
            else -> onDismiss()
        }
    }
    fun canSave(review: ImportPlan?) = work == null &&
        review != null &&
        review.canSubmit &&
        (!review.canName || displayName.none(Char::isISOControl)) &&
        (review.inspection.remote || review.inspection.archive || destination == null || folders.any { it.first == destination })

    fun submit(offer: DesktopArchive? = null, subscriptions: Boolean = false) {
        val current = checked ?: return
        if (generation != shown || visible != null || plan !== current || confirmExit) return
        if (!canSave(current) || preview !== offer) return
        val input = value
        val name = displayName
        val folder = destination
        preview = null
        issue = null
        if (current.needsDownload) concealed = true
        begin(if (current.needsDownload) ImportStep.DOWNLOADING else ImportStep.SAVING) {
            try {
                val result = when {
                    offer != null -> restore(offer, subscriptions)
                    current.inspection.archive -> {
                        preview = withContext(Dispatchers.IO) { DesktopArchive(DesktopTransfer.review(saved, input), false) }
                        return@begin
                    }
                    current.needsDownload -> {
                        val response = withContext(Dispatchers.IO) { download(current) }
                        ensureActive()
                        plan = response
                        work = null
                        scroll.scrollTo(scroll.maxValue)
                        return@begin
                    }
                    else -> withContext(Dispatchers.IO) { save(current, folder, name) }
                }
                when (result) {
                    DesktopImportResult.Saved -> onDismiss()
                    is DesktopImportResult.Refused -> {
                        if (result.refreshReview) plan = current.discardResponse()
                        issue = result.reason
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ensureActive()
                issue = "Не удалось завершить импорт. Черновик остался на экране."
            }
        }
    }
    val step = visible?.step
    val enabled = step == null
    val error = if (visible?.progress != null) {
        null
    } else {
        issue ?: checked?.errors?.joinToString("\n") { it.message }?.ifBlank { null }
    }
    InstrumentDialog(onDismissRequest = ::leave, modifier = taps.surface.testTag("import_dialog"), title = {
        Text(ImportWords.TITLE)
    }, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ImportDestination(checked, destination, folders, enabled) {
                    if (confirmExit || preview != null) return@ImportDestination
                    destination = it
                    issue = null
                    generation++
                }
                if (value.isBlank()) Text(ImportWords.HINT, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                if (checked?.inspection?.archive == true) {
                    InstrumentAuxKey({ edit("", false) }, Modifier.fillMaxWidth(), enabled) { Text("Убрать архив") }
                } else {
                    ImportInput(value, enabled, concealed, error != null, forced ?: checked?.guess?.mode, { edit(it, false) })
                }
                ImportSourceKeys(enabled, { read() }, { read(false) }, { read(true) })
                ImportReadout(
                    checked?.inspection, value, enabled, DnsPolicy.fromStorage(saved.defaultDnsPolicy),
                    progress = visible?.progress,
                    discard = if (checked?.inspection?.remote == true && checked.ready != null) {
                        {
                            if (!confirmExit && preview == null && generation == shown && plan === checked && work == null) {
                                issue = null
                                plan = checked.discardResponse()
                                generation++
                            }
                        }
                    } else {
                        null
                    }
                ) { edit(it, concealed) }
                if (checked?.inspection?.archive != true) {
                    ImportModeKeys(forced, enabled) { if (forced != it) edit(value, concealed, it) }
                    ImportName(checked, displayName, enabled) {
                        if (confirmExit || preview != null) return@ImportName
                        displayName = it
                        issue = null
                        generation++
                    }
                }
            }
            if (error != null) {
                Text(
                    error,
                    Modifier.fillMaxWidth().heightIn(max = 92.dp)
                        .verticalScroll(rememberScrollState()).testTag("import_error")
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    color = LightGuide.problem,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }, confirmButton = {
        key(shown, checked, visible) {
            InstrumentCommand({ submit() }, taps.submit.testTag("import_submit"), canSave(checked)) {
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
    }, dismissButton = {
        InstrumentAuxKey(::leave, Modifier.testTag("import_cancel"), enabled || visible.interruptible) {
            Text(if (visible?.interruptible == true) "Прервать" else "Отмена")
        }
    })
    if (confirmExit) {
        key(shown) {
            DiscardImportDraft(
                "Импорт не завершён", "При выходе удалим черновик, включая введённое имя.",
                "Остаться", "Выйти без сохранения", { confirmExit = false },
            ) {
                if (confirmExit && work == null && generation == shown) onDismiss()
            }
        }
    }
    preview?.let { offer ->
        ArchiveReviewDialog(offer.review, dismiss = {
            if (preview === offer && generation == shown) preview = null
        }) { links, _ -> submit(offer, links) }
    }
}
