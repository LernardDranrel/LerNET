package app.lernet.desktop

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.engine.site.SiteObservation
import app.lernet.engine.site.SiteRoute as JournalRoute
import app.lernet.engine.text.JournalCopy
import app.lernet.engine.text.JournalWords
import app.lernet.ui.controls.ClearRequestHistory
import app.lernet.ui.controls.ConnectionTapePanel
import app.lernet.ui.controls.InstrumentAction
import app.lernet.ui.controls.InstrumentActions
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.JournalCopyOptions
import app.lernet.ui.controls.JournalRelation
import app.lernet.ui.controls.JournalSelection
import app.lernet.ui.controls.JournalTape
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.TechnicalJournal
import app.lernet.ui.controls.TrafficSummary
import app.lernet.ui.controls.rememberTrafficSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun relatedFields(row: LiveConnection) = JournalRelation.fields(
    row.siteObservation()?.address?.host, row.rule, row.observedExit, process = row.process,
)

/** Audit J7: the same filters as on the phone. */
internal enum class JournalKind(val label: String) {
    ALL(JournalWords.ALL),
    VPN(JournalWords.VPN),
    DIRECT(JournalWords.DIRECT),
    SILENT(JournalWords.SILENT)
}

internal fun journalMatches(row: LiveConnection, appLabel: String, query: String, kind: JournalKind): Boolean {
    val route = journalRoute(row)
    val byKind = when (kind) {
        JournalKind.ALL -> true
        JournalKind.VPN -> route == JournalRoute.VPN
        JournalKind.DIRECT -> route == JournalRoute.DIRECT
        JournalKind.SILENT -> journalSilent(row)
    }
    val q = query.trim()
    if (!byKind || q.isEmpty()) return byKind
    fun String?.containsQuery() = this?.contains(q, ignoreCase = true) == true
    return appLabel.containsQuery() ||
        row.host.containsQuery() ||
        row.destination.containsQuery() ||
        JournalWords.kernel(row.rule).containsQuery() ||
        row.process.containsQuery() ||
        row.network.containsQuery() ||
        row.observedExit.containsQuery() ||
        row.chains.any { JournalWords.kernel(it).containsQuery() }
}

internal class JournalScreenState(
    displayState: MutableState<String>,
    requestQuery: MutableState<String>,
    technicalQuery: MutableState<String>,
    kindState: MutableState<JournalKind>,
    val listState: LazyListState,
    val selection: JournalSelection<LiveConnection>,
) {
    var display by displayState
    var query by requestQuery
    var logQuery by technicalQuery
    var kind by kindState
    var copyOptions by mutableStateOf(false)
    var copyJob by mutableStateOf<Job?>(null)
    val journalModeFocus = FocusRequester()
    var clear by mutableStateOf(false)
    var related by mutableStateOf<JournalRelation?>(null)

    fun closeDetails() = selection.close()
}

internal class JournalFrame(
    val view: JournalScreenState,
    val controller: DesktopController,
    val tunnel: TunnelSnapshot,
    val deck: JournalTape,
    val onCheckSite: ((SiteObservation) -> Unit)?,
    val rows: List<LiveConnection>,
    val summary: TrafficSummary<LiveConnection>,
    val copySnapshot: (List<String>?, List<LiveConnection>?) -> Unit,
    val historyFull: Boolean,
) {
    fun showRelated(filter: JournalRelation) {
        with(view) {
            query = ""
            kind = JournalKind.ALL
            deck.focus(null)
            closeDetails()
            related = filter
        }
    }
}

/**
 * Audit J5–J8, J6, G4 (mockup 5): «Журнал запросов» on Windows — one list with search and the phone's filters,
 * details in a side panel. Status, speed and the path are on the main screen and in the strip, not repeated here.
 */
@Composable
internal fun Diagnostics(
    tunnel: TunnelSnapshot,
    diagnostics: CoreDiagnostics,
    history: List<LiveConnection>,
    controller: DesktopController,
    initialSelectedId: String? = null,
    onCheckSite: ((SiteObservation) -> Unit)? = null,
    deck: JournalTape = remember { JournalTape() },
) {
    val view = rememberJournalState(initialSelectedId)
    view.ApplyJump(deck)
    val selection = view.selection
    val summary = rememberTrafficSummary<LiveConnection> {
        selection.open(it.id, it, frozen = true)
    }
    val position = deck.position
    if (position != null) {
        ConnectionTapePanel(position, deck::close, onCheckSite)
        return
    }
    val rows = remember(history, diagnostics.connections) {
        (diagnostics.connections + history).distinctBy { it.id }.sortedByDescending {
            it.lastSeenAt.takeIf { t -> t > 0 } ?: Long.MAX_VALUE
        }
    }
    val frame = JournalFrame(
        view, controller, tunnel, deck, onCheckSite, rows, summary, view.copyAction(controller), history.size >= 500,
    )
    frame.Content(diagnostics)
}

@Composable
private fun rememberJournalState(initialSelectedId: String?): JournalScreenState {
    val selection = remember(initialSelectedId) {
        JournalSelection<LiveConnection>(initialSelectedId)
    }
    val display = rememberSaveable { mutableStateOf("requests") }
    val query = rememberSaveable { mutableStateOf("") }
    val logQuery = rememberSaveable { mutableStateOf("") }
    val kind = rememberSaveable { mutableStateOf(JournalKind.ALL) }
    val listState = rememberLazyListState()
    return remember(selection) { JournalScreenState(display, query, logQuery, kind, listState, selection) }
}

@Composable
private fun JournalScreenState.ApplyJump(deck: JournalTape) {
    LaunchedEffect(related) { if (related != null) listState.scrollToItem(0) }
    LaunchedEffect(deck.pendingJump) {
        if (deck.pendingJump) {
            clear = false
            copyOptions = false
            related = null
            query = ""
            kind = JournalKind.ALL
            display = "requests"
            closeDetails()
            listState.scrollToItem(0)
            deck.jumped()
        }
    }
}

@Composable
private fun JournalScreenState.copyAction(controller: DesktopController): (List<String>?, List<LiveConnection>?) -> Unit {
    val copy = LocalUserCopy.current
    val scope = rememberCoroutineScope()
    fun copySnapshot(log: List<String>?, requests: List<LiveConnection>?) {
        copyJob?.cancel()
        copyJob = scope.launch {
            val text = withContext(Dispatchers.Default) {
                controller.journal.forClipboard(log, requests)
            }
            val message = when {
                text.isBlank() -> "В журнале пока нет записей"
                !copy(text) -> "Буфер обмена недоступен. Повторите попытку."
                log == null -> "Список запросов скопирован"
                requests == null -> "Строки технического журнала скопированы"
                else -> "Сводный отчёт скопирован"
            }
            controller.showMessage(message)
        }
    }
    return ::copySnapshot
}

@Composable
private fun JournalFrame.Content(diagnostics: CoreDiagnostics) {
    with(view) {
        val lines = remember(tunnel.logs, logQuery) { JournalCopy.matching(tunnel.logs, logQuery) }
        Column(Modifier.fillMaxSize()) {
            Header(lines)
            Spacer(Modifier.height(10.dp))
            if (diagnostics.error.isNotBlank() && tunnel.status == TunnelStatus.RUNNING) {
                Text(diagnostics.error, color = desktopColors.error, fontSize = 12.sp)
            }
            if (display == "log") {
                TechnicalJournal(lines, logQuery, { logQuery = it }, Modifier.weight(1f))
                return@Column
            }
            Filters()
            Spacer(Modifier.height(8.dp))
            val requests = filterRequests()
            RequestsDialogs(requests.visible)
            Summary(requests)
            RequestList(requests, Modifier.weight(1f).fillMaxWidth())
        }
    }
}

@Composable
private fun JournalFrame.Header(lines: List<String>) {
    with(view) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val modes: @Composable () -> Unit = {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        if (display == "log") JournalWords.TECHNICAL else "Запросы", Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold
                    )
                    InstrumentAuxKey(
                        {
                            closeDetails()
                            display = if (display == "log") "requests" else "log"
                        },
                        Modifier.focusRequester(journalModeFocus).testTag(if (display == "log") "journal_requests" else "journal_log")
                    ) {
                        Text(if (display == "log") "К запросам" else JournalWords.TECHNICAL)
                    }
                }
            }
            val actions = listOf(
                InstrumentAction(if (logQuery.isBlank()) "Скопировать журнал" else "Копировать · " + lines.size, {
                    copySnapshot(lines, null)
                }, lines.isNotEmpty(), "technical_copy"),
                InstrumentAction(if (logQuery.isBlank()) "Сохранить журнал" else "Сохранить весь журнал", {
                    chooseJournalTarget(controller)
                }, true, "technical_save"),
            )
            if (display == "log" && maxWidth >= 740.dp * scale) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(Modifier.weight(1f)) { modes() }
                    Box(Modifier.width(340.dp * scale)) { InstrumentActions(actions) }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    modes()
                    if (display == "log") InstrumentActions(actions)
                }
            }
        }
    }
}

@Composable
private fun JournalFrame.Filters() {
    with(view) {
        if (rows.isNotEmpty() || query.isNotEmpty() || kind != JournalKind.ALL) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    InstrumentSearch(
                        query,
                        { query = it },
                        JournalWords.SEARCH,
                        Modifier.weight(1f),
                        inputModifier = Modifier.testTag("journal_search")
                    )
                    if (rows.isNotEmpty()) {
                        InstrumentIconKey({ copyOptions = true }, Modifier.testTag("journal_copy")) {
                            KeyIcon(KeyGlyph.Copy, description = "Что скопировать")
                        }
                    }
                    if (rows.any { !it.active }) InstrumentAuxKey({ clear = true }, Modifier.testTag("journal_clear")) { Text("Очистить") }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    JournalKind.entries.forEach { option ->
                        InstrumentChoice(
                            kind == option, onClick = { kind = option }, label = { Text(option.label) },
                            modifier = Modifier.testTag("journal_filter_${option.name.lowercase()}")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun JournalFrame.RequestsDialogs(visible: List<LiveConnection>) {
    with(view) {
        if (copyOptions) {
            val selectedRows = remember { visible }
            val total = remember { rows.size }
            JournalCopyOptions(
                selectedRows.size, total, recorded = false,
                dismiss = { copyOptions = false }, selection = {
                    copyOptions = false
                    copySnapshot(null, selectedRows)
                }, combined = {
                    copyOptions = false
                    copySnapshot(tunnel.logs, rows)
                }
            )
        }
        if (clear) {
            ClearRequestHistory(
                rows, visible, { !it.active },
                dismiss = { clear = false }
            ) { requests, _ ->
                copyJob?.cancel()
                controller.trafficLog.clear(requests)
                closeDetails()
                clear = false
            }
        }
    }
}
