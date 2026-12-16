package app.lernet.ui.diag

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lernet.R
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveConnStatus
import app.lernet.engine.site.SiteObservation
import app.lernet.engine.text.JournalCopy
import app.lernet.log.PendingRecordingExport
import app.lernet.log.rememberJournalExport
import app.lernet.log.rememberRecordingExport
import app.lernet.ui.components.InstrumentSheet
import app.lernet.ui.components.copyUserText
import app.lernet.ui.controls.ClearRequestHistory
import app.lernet.ui.controls.ConnectionTapePanel
import app.lernet.ui.controls.JournalCopyOptions
import app.lernet.ui.controls.JournalTape
import app.lernet.ui.controls.TechnicalJournal
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.layout.rememberCompactMetrics
import kotlinx.coroutines.flow.Flow

/** Export, live requests and technical logs share one lifetime even when a replay covers the page. */
@Composable
internal fun DiagScreen(
    state: DiagUiState,
    onIntent: (DiagIntent) -> Unit,
    navigation: DiagNavigation,
    source: JournalSource,
    deck: JournalTape = remember { JournalTape() },
) {
    val session = rememberJournalSession(deck)
    val recordingExport: PendingRecordingExport = viewModel()
    ObserveDiagEvents(source.events, recordingExport)
    val position = deck.position
    if (position != null) {
        BackHandler(onBack = deck::close)
        ConnectionTapePanel(position, deck::close, navigation.onCheckSite)
    } else {
        session.JournalPage(state, onIntent, navigation, source, recordingExport)
    }
}

@Composable
private fun JournalSession.JournalPage(
    state: DiagUiState,
    onIntent: (DiagIntent) -> Unit,
    navigation: DiagNavigation,
    source: JournalSource,
    recordingExport: PendingRecordingExport,
) {
    val metrics = rememberCompactMetrics()
    var entries by remember(technical, refresh) { mutableStateOf<List<String>?>(null) }
    if (technical) LaunchedEffect(refresh) { entries = source.readSessionJournal() }
    val lines = remember(entries, logQuery) { JournalCopy.matching(entries.orEmpty(), logQuery) }
    Scaffold(
        modifier = Modifier.instrumentDesk(), containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground,
        topBar = { JournalBar(state, navigation, lines, onIntent) },
    ) { padding ->
        if (technical) {
            TechnicalJournal(
                lines, logQuery, { logQuery = it },
                Modifier.padding(padding).padding(metrics.gutter), loading = entries == null
            )
            return@Scaffold
        }
        val rows = state.rows
        val reading = selection.reading(rows.firstOrNull { it.id == selection.id }) { last, next ->
            last.journalIdentity() == next.journalIdentity()
        }
        val page = rememberRows(rows, reading?.row)
        ExportChoices(state, page.visible, recordingExport, onIntent)
        RequestList(state, page, navigation, source, Modifier.padding(padding).fillMaxSize().padding(horizontal = metrics.gutter))
        if (reading != null) {
            val row = reading.row
            val entry = JournalEntry(row, page.faces.face(row), page.title(row), reading.frozen)
            SelectedRequest(entry, state, navigation.onCheckSite, onIntent)
        }
    }
}

@Composable
private fun JournalSession.ExportChoices(
    state: DiagUiState,
    visible: List<LiveConn>,
    recordingExport: PendingRecordingExport,
    onIntent: (DiagIntent) -> Unit,
) {
    val rows = state.rows
    if (copyOptions) {
        val selectedRows = remember { visible }
        val total = remember { rows.size }
        JournalCopyOptions(
            selectedRows.size, total, state.recorded != null || state.recording,
            dismiss = { copyOptions = false }, selection = {
                copyOptions = false
                onIntent(DiagIntent.CopyRequests(selectedRows, full = false))
            }, combined = {
                copyOptions = false
                onIntent(DiagIntent.CopyRequests(rows, full = true))
            }
        )
    }
    if (clear) {
        val recorded = remember { state.recorded }
        ClearRequestHistory(
            rows, visible, { it.status != LiveConnStatus.OPEN },
            recorded?.count ?: 0, dismiss = { clear = false }
        ) { requests, eraseRecording ->
            if (eraseRecording) recordingExport.forget()
            onIntent(DiagIntent.ClearRequests(requests, recorded?.takeIf { eraseRecording }))
            if (requests.isNotEmpty()) selection.close()
            clear = false
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JournalSession.SelectedRequest(
    entry: JournalEntry,
    state: DiagUiState,
    onCheckSite: ((SiteObservation) -> Unit)?,
    onIntent: (DiagIntent) -> Unit,
) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    InstrumentSheet(
        onDismissRequest = selection::close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        val observation = entry.row.siteObservation()
        val check = if (observation != null && onCheckSite != null) {
            {
                selection.close()
                onCheckSite(observation)
            }
        } else {
            null
        }
        JournalDetails(entry, state, check, selection::close, { onIntent(DiagIntent.Ping(it)) }) { match ->
            selection.close()
            focus.clearFocus()
            keyboard?.hide()
            show(match)
        }
    }
}

@Composable
private fun ObserveDiagEvents(events: Flow<DiagEvent>, pending: PendingRecordingExport) {
    val context = LocalContext.current
    val copyFailed = stringResource(R.string.clipboard_write_failed)
    val copied = stringResource(R.string.copied)
    val emptyRec = stringResource(R.string.diag_recording_empty)
    val idleRec = stringResource(R.string.diag_recording_idle)
    val saveJournal = rememberJournalExport()
    val saveRecording = rememberRecordingExport(pending)
    LaunchedEffect(events, copied, copyFailed, emptyRec, idleRec) {
        events.collect { event ->
            when (event) {
                is DiagEvent.Copied -> {
                    val result = if (context.copyUserText(event.text)) copied else copyFailed
                    Toast.makeText(context, result, Toast.LENGTH_SHORT).show()
                }
                DiagEvent.ShareLogs -> saveJournal(false)
                is DiagEvent.ShareRecording -> saveRecording(event.text)
                is DiagEvent.Message -> {
                    val text = when (event.text) {
                        "empty" -> emptyRec
                        "idle" -> idleRec
                        else -> event.text
                    }
                    Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
