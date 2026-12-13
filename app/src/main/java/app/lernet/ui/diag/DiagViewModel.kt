package app.lernet.ui.diag

import app.lernet.config.net.AppTraffic

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lernet.LerNetApp
import app.lernet.R
import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.live.DestPing
import app.lernet.engine.live.LiveConn
import app.lernet.engine.log.JournalCeiling
import app.lernet.engine.redact.LerNetLog
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.net.InetSocketAddress
import java.net.Socket
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DiagUiState(
    val snapshot: ConnectionSnapshot = ConnectionSnapshot.idle(),
    val rows: List<LiveConn> = emptyList(),
    val recording: Boolean = false,
    val pingId: String? = null,
    val pingText: String? = null,
    val vpnUp: Boolean = false,
    val dnsOk: Boolean = false,
    val expandedId: String? = null,
)

sealed class DiagIntent {
    data class SetRecording(val on: Boolean) : DiagIntent()

    data class Ping(val row: LiveConn) : DiagIntent()

    data object CopyLogs : DiagIntent()

    data object ShareLogs : DiagIntent()

    data object ExportRecording : DiagIntent()

    data class ToggleRow(val id: String) : DiagIntent()
}

sealed class DiagEvent {
    data class Copied(val text: String) : DiagEvent()

    data object ShareLogs : DiagEvent()

    data class ShareRecording(val text: String) : DiagEvent()

    data class Message(val text: String) : DiagEvent()
}

@HiltViewModel
class DiagViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    controller: ConnectionController,
) : ViewModel() {
    private val feed = controller.liveFeed
    val tape = app.lernet.ui.controls.JournalTape()
    private val pings = JournalPings(viewModelScope, ::measure)
    private val expandedId = MutableStateFlow<String?>(null)

    val events = MutableSharedFlow<DiagEvent>(extraBufferCapacity = 4)

    private val live = combine(
        controller.snapshot,
        feed.rows,
        feed.recording,
        pings.reading,
    ) { snapshot, rows, recording, ping ->
        LiveSlice(snapshot, rows, recording, ping?.id, ping?.value)
    }

    // Audit J2: one endless list, newest first; the LazyColumn draws only what is on screen.
    val state: StateFlow<DiagUiState> = combine(live, expandedId) { slice, expanded ->
        DiagUiState(
            snapshot = slice.snapshot,
            rows = newestPage(slice.rows, 0, slice.rows.size.coerceAtLeast(1)),
            recording = slice.recording,
            pingId = slice.pingId,
            pingText = slice.ping,
            vpnUp = slice.snapshot.state == ConnectionState.CONNECTED ||
                slice.snapshot.state == ConnectionState.CONNECTING ||
                slice.snapshot.state == ConnectionState.RECONNECTING,
            dnsOk = slice.snapshot.dnsOk,
            expandedId = expanded,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DiagUiState())

    fun onIntent(intent: DiagIntent) {
        when (intent) {
            is DiagIntent.SetRecording -> feed.setRecording(intent.on)
            is DiagIntent.Ping -> pings.start(intent.row)
            DiagIntent.CopyLogs -> copyLogs()
            DiagIntent.ShareLogs -> {
                events.tryEmit(DiagEvent.ShareLogs)
                Unit
            }
            is DiagIntent.ToggleRow -> expandedId.update { current -> if (current == intent.id) null else intent.id }
            DiagIntent.ExportRecording -> exportRecording()
        }
    }

    private fun copyLogs() {
        viewModelScope.launch(Dispatchers.Default) {
            val live = feed.liveText()
            val recorded = feed.recordedText()
            val full = buildString {
                appendLine("=== LIVE ===")
                appendLine(live.ifBlank { "empty" })
                if (recorded.isNotBlank()) {
                    appendLine()
                    appendLine("=== RECORDING ===")
                    appendLine(recorded)
                }
                appendLine()
                appendLine("=== SESSION ===")
                append(LerNetLog.buffer.snapshot())
            }
            val clipped = if (full.length > COPY_MAX_CHARS) {
                "[Последние $COPY_MAX_CHARS символов; полный журнал — через «Поделиться».]\n" +
                    full.takeLast(COPY_MAX_CHARS)
            } else {
                full
            }
            events.emit(DiagEvent.Copied(clipped))
        }
    }

    suspend fun sessionJournal(): List<String> = withContext(Dispatchers.Default) { LerNetLog.buffer.snapshotLines() }

    private fun exportRecording() {
        viewModelScope.launch(Dispatchers.Default) {
            val text = feed.recordedText().ifBlank { feed.liveText() }
            if (text.isBlank()) {
                events.emit(DiagEvent.Message(if (state.value.recording) "idle" else "empty"))
            } else {
                events.emit(DiagEvent.ShareRecording(text))
            }
        }
    }

    private suspend fun measure(row: LiveConn): String = withContext(Dispatchers.IO) {
        val failure = appContext.getString(R.string.diag_ping_fail)
        val (host, port) = DestPing.parseHostPort(row.dest) ?: return@withContext failure
        DestPing.tcp(host, port, 3_000, nowMs = System::currentTimeMillis,
            connect = { target, targetPort, timeout ->
                AppTraffic.tcpConnect(target, targetPort, timeout) { directHost, directPort, directTimeout ->
                    Socket().use { it.connect(InetSocketAddress(directHost, directPort), directTimeout) }
                }
            },
        ).fold(onSuccess = { "$it мс" }, onFailure = { failure })
    }

    private companion object {
        const val COPY_MAX_CHARS = 250_000
    }
}

internal data class JournalPing(val id: String, val value: String)

/** UI scope owns all writes. An old TCP completion cannot be shown against a newer selection. */
internal class JournalPings(private val scope: CoroutineScope, private val measure: suspend (LiveConn) -> String) {
    private val current = MutableStateFlow<JournalPing?>(null)
    val reading: StateFlow<JournalPing?> = current
    private var running: Job? = null

    fun start(row: LiveConn) {
        running?.cancel()
        val pending = JournalPing(row.id, "…")
        current.value = pending
        running = scope.launch {
            val text = measure(row)
            if (kotlin.coroutines.coroutineContext[Job]?.isActive == true) current.value = pending.copy(value = text)
        }
    }
}

private data class LiveSlice(
    val snapshot: ConnectionSnapshot,
    val rows: List<LiveConn>,
    val recording: Boolean,
    val pingId: String?,
    val ping: String?,
)
