package app.lernet.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lernet.config.net.SourceProgress
import app.lernet.config.parse.GuessedMode
import app.lernet.config.parse.ImportPlan
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.nio.file.Path
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class ImportStep { READING, DOWNLOADING, SAVING }

internal class ImportWork(val step: ImportStep, val job: Job, val progress: SourceProgress?) {
    val interruptible get() = step != ImportStep.SAVING
}

/** revision debounces parsing, generation also changes on edits that affect only the destination. */
internal class DesktopImportDraft(
    initial: String,
    initialFolder: String?,
    private val scope: CoroutineScope,
) {
    var value by mutableStateOf(initial)
    var concealed by mutableStateOf(initial.isNotEmpty())
    var displayName by mutableStateOf("")
    var destination by mutableStateOf(initialFolder)
    var forced by mutableStateOf<GuessedMode?>(null)
    var plan by mutableStateOf<ImportPlan?>(null)
    var preview by mutableStateOf<DesktopArchive?>(null)
    var issue by mutableStateOf<String?>(null)
    var work by mutableStateOf<ImportWork?>(null)
    var confirmExit by mutableStateOf(false)
    var revision by mutableLongStateOf(0L)

    // A fast failure or download can finish between two events from the same rendered key.
    var generation by mutableLongStateOf(0L)

    val editing get() = work == null && !confirmExit && preview == null

    fun edit(input: String, hide: Boolean, mode: GuessedMode? = forced) {
        if (!editing) return
        value = input
        concealed = hide
        forced = mode
        issue = null
        plan = null
        revision++
        generation++
    }

    suspend fun inspect() {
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

    fun begin(shown: Long, step: ImportStep, operation: suspend CoroutineScope.() -> Unit) {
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
}

internal class DesktopImportActions(
    val download: suspend (ImportPlan) -> ImportPlan,
    val save: (ImportPlan, String?, String) -> DesktopImportResult,
    val restore: suspend (DesktopArchive, Boolean) -> DesktopImportResult,
    val choose: (Boolean) -> Path? = ::chooseInputFile,
    val paste: () -> String? = { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String },
)
