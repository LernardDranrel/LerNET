package app.lernet.ui.diag

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lernet.config.net.AppTraffic
import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.live.DestPing
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveConnFormat
import app.lernet.engine.live.LiveRecorder
import app.lernet.engine.redact.LerNetLog
import app.lernet.engine.text.JournalCopy
import app.lernet.ui.controls.JournalTape
import dagger.hilt.android.lifecycle.HiltViewModel
import java.net.InetSocketAddress
import java.net.Socket
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DiagUiState(
    val snapshot: ConnectionSnapshot = ConnectionSnapshot.idle(),
    val rows: List<LiveConn> = emptyList(),
    val recording: Boolean = false,
    val probePath: JournalPath? = null,
    val ping: JournalPing? = null,
    val vpnUp: Boolean = false,
    val dnsOk: Boolean = false,
    val recorded: LiveRecorder.Window? = null,
    val restoringFeed: Boolean = false,
)

sealed class DiagIntent {
    data class SetRecording(val on: Boolean) : DiagIntent()

    data class Ping(val probe: JournalProbe) : DiagIntent()

    class CopyTechnical(val entries: List<String>) : DiagIntent()
    class CopyRequests(val rows: List<LiveConn>, val full: Boolean) : DiagIntent()

    data object ShareLogs : DiagIntent()

    data object ExportRecording : DiagIntent()
    class ClearRequests(val requests: Set<LiveConn>, val recording: LiveRecorder.Window?) : DiagIntent()
}

sealed class DiagEvent {
    class Copied(val text: String) : DiagEvent()

    data object ShareLogs : DiagEvent()

    class ShareRecording(val text: String) : DiagEvent()

    data class Message(val text: String) : DiagEvent()
}

@HiltViewModel
class DiagViewModel @Inject constructor(
    private val controller: ConnectionController,
) : ViewModel() {
    private val feed = controller.liveFeed
    val tape = JournalTape()
    private val pings = JournalPings(viewModelScope, ::currentPath, ::measure)

    val events = MutableSharedFlow<DiagEvent>(extraBufferCapacity = 4)

    private val live = combine(
        controller.snapshot,
        feed.journal,
        feed.recording,
        pings.reading,
        AppTraffic.bindings,
    ) { snapshot, rows, recording, ping, binding ->
        LiveSlice(snapshot, rows, recording, snapshot.journalPath(controller.intentEpoch, binding), ping)
    }

    // Audit J2: one endless list, newest first; the LazyColumn draws only what is on screen.
    val state: StateFlow<DiagUiState> = combine(live, feed.recorded, feed.recovering) { slice, recorded, restoring ->
        DiagUiState(
            snapshot = slice.snapshot,
            rows = newestPage(slice.rows, 0, slice.rows.size.coerceAtLeast(1)),
            recording = slice.recording,
            probePath = slice.path,
            ping = slice.ping,
            vpnUp = slice.snapshot.state == ConnectionState.CONNECTED ||
                slice.snapshot.state == ConnectionState.CONNECTING ||
                slice.snapshot.state == ConnectionState.RECONNECTING,
            dnsOk = slice.snapshot.dnsOk,
            recorded = recorded,
            restoringFeed = restoring,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DiagUiState())

    fun onIntent(intent: DiagIntent) {
        when (intent) {
            is DiagIntent.SetRecording -> feed.setRecording(intent.on)
            is DiagIntent.Ping -> pings.start(intent.probe)
            is DiagIntent.CopyTechnical -> prepareCopy { JournalCopy.text(technical = intent.entries) }
            is DiagIntent.CopyRequests -> {
                val recording = if (intent.full) feed.recordedText() else null
                val session = if (intent.full) LerNetLog.buffer.snapshotLines() else null
                prepareCopy { JournalCopy.text(intent.rows.asReversed().map(LiveConnFormat::line), recording, session) }
            }
            DiagIntent.ShareLogs -> {
                events.tryEmit(DiagEvent.ShareLogs)
                Unit
            }
            DiagIntent.ExportRecording -> exportRecording()
            is DiagIntent.ClearRequests -> {
                copyJob?.cancel()
                if (intent.recording != null) exportJob?.cancel()
                if (intent.requests.isNotEmpty()) pings.clear()
                feed.clearJournal(intent.requests, intent.recording)
            }
        }
    }

    private var copyJob: Job? = null
    private var exportJob: Job? = null

    private fun prepareCopy(make: () -> String) {
        copyJob?.cancel()
        copyJob = viewModelScope.launch {
            val text = withContext(Dispatchers.Default) { make() }
            if (text.isNotBlank()) {
                events.emit(DiagEvent.Copied(text))
            } else {
                events.emit(DiagEvent.Message("В журнале пока нет записей."))
            }
        }
    }

    suspend fun sessionJournal(): List<String> = withContext(Dispatchers.Default) { LerNetLog.buffer.snapshotLines() }

    private fun exportRecording() {
        exportJob?.cancel()
        exportJob = viewModelScope.launch(Dispatchers.Default) {
            val text = feed.recordedText()
            if (text.isBlank()) {
                events.emit(DiagEvent.Message(if (state.value.recording) "idle" else "empty"))
            } else {
                events.emit(DiagEvent.ShareRecording(text))
            }
        }
    }

    private fun currentPath(): JournalPath? =
        controller.snapshot.value.journalPath(controller.intentEpoch, AppTraffic.bind())

    private suspend fun measure(probe: JournalProbe): Long? = withContext(Dispatchers.IO) {
        val binding = AppTraffic.bind()
        val (host, port) = probe.owner.endpoint.tcpTarget() ?: return@withContext null
        if (probe.path != controller.snapshot.value.journalPath(controller.intentEpoch, binding)) return@withContext null
        DestPing.tcp(
            host, port, 3_000, nowMs = SystemClock::elapsedRealtime,
            connect = { target, targetPort, timeout ->
                binding.tcpConnect(target, targetPort, timeout) { directHost, directPort, directTimeout ->
                    val address = InetSocketAddress(directHost, directPort)
                    binding.requireCurrent()
                    if (currentPath() != probe.path) throw AppTraffic.PathChangedException()
                    Socket().use { it.connect(address, directTimeout) }
                }
            },
        ).getOrNull()
    }
}

private data class LiveSlice(
    val snapshot: ConnectionSnapshot,
    val rows: List<LiveConn>,
    val recording: Boolean,
    val path: JournalPath?,
    val ping: JournalPing?,
)
