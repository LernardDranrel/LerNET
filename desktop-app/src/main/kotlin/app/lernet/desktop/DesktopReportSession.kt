package app.lernet.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lernet.desktop.observation.ClientObservationContext
import app.lernet.desktop.observation.ObservationSnapshotHistory
import app.lernet.desktop.observation.ObservationTracePhase
import app.lernet.desktop.observation.withClientContext
import app.lernet.desktop.observation.writeObservationReport
import app.lernet.engine.net.observation.NetworkReportFile
import app.lernet.engine.net.observation.ReportContents
import app.lernet.engine.net.observation.ReportFileReader
import app.lernet.engine.text.UserText
import java.awt.Frame
import java.io.File
import java.nio.file.Files
import kotlin.concurrent.thread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/** Owned by one analysis window. The selected VPN and its lifetime belong to DesktopController. */
internal class DesktopReportSession(
    private val scope: CoroutineScope,
    private val access: DesktopObservationAccess,
) : AutoCloseable {
    val files = ReportFileReader(scope)
    val ip = DesktopIpCheck(scope, access)
    val trace = access.trace()
    var history by mutableStateOf(ObservationSnapshotHistory())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var exportNotice by mutableStateOf<String?>(null)
        private set
    var exporting by mutableStateOf(false)
        private set
    private var refreshJob: Job? = null

    fun refresh(readClientContext: () -> ClientObservationContext) {
        if (busy || refreshJob?.isActive == true) return
        ip.clear()
        exportNotice = null
        busy = true
        error = null
        refreshJob = scope.launch {
            try {
                val clientContext = readClientContext()
                val next = runInterruptible(Dispatchers.IO) { withClientContext(access.snapshot(), clientContext) }
                history = history.refreshed(next)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = UserText.of(failure, "Не удалось прочитать настройки Windows")
            } finally {
                busy = false
            }
        }
    }

    fun cancel() {
        refreshJob?.cancel()
    }

    fun pin() {
        history = history.toggleBaseline()
    }

    fun startTrace() {
        history = history.clearRecording()
        scope.launch { runInterruptible(Dispatchers.IO) { trace.start() } }
    }

    fun stopTrace() {
        scope.launch { runInterruptible(Dispatchers.IO) { trace.stop() } }
    }

    suspend fun readRecording(phase: ObservationTracePhase, file: File?) {
        if (phase == ObservationTracePhase.STARTING) history = history.clearRecording()
        if (phase != ObservationTracePhase.FINISHED || file == null) return
        try {
            val events = runInterruptible(Dispatchers.IO) { access.readEvents(file) }
            history = history.recorded(events)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = "Не удалось прочитать локальную запись событий. Снимок сети сохранён."
        }
    }

    fun open(owner: Frame?) {
        try {
            access.select(owner, null)?.let { path -> files.open { Files.newInputStream(path) } }
        } catch (_: Exception) {
            error = "Не удалось открыть окно выбора отчёта."
        }
    }

    fun export(
        captured: ObservationSnapshotHistory,
        selection: ReportContents,
        owner: Frame?,
        readDiagnosticLog: () -> List<String>,
    ) {
        if (captured !== history || busy) {
            error = "Снимок или сравнение изменились. Проверьте состав отчёта ещё раз."
            return
        }
        val current = captured.current ?: return
        if (exporting) return
        exporting = true
        exportNotice = null
        error = null
        scope.launch {
            try {
                val log = if (selection.includeLog) readDiagnosticLog() else emptyList()
                val prepared = withContext(Dispatchers.IO) {
                    val source = if (selection.comparison) captured else captured.copy(anchor = null, previous = null)
                    NetworkReportFile.prepare(selection.select(requireNotNull(source.exportReport(log))))
                }
                val path = access.select(owner, "LerNET-network-${current.finishedAt}.json") ?: return@launch
                withContext(Dispatchers.IO) { writeObservationReport(path, prepared) }
                exportNotice = "Отчёт сохранён · $path"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (invalid: NetworkReportFile.Invalid) {
                error = invalid.problem.exportHint
            } catch (failure: Exception) {
                error = UserText.withReason("Не удалось сохранить отчёт", failure)
            } finally {
                exporting = false
            }
        }
    }

    override fun close() {
        cancel()
        files.close()
        ip.close()
        thread(name = "LerNET-observation-cleanup", isDaemon = true) { trace.close() }
    }
}
