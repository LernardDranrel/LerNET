package app.lernet.ui.diag

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lernet.R
import app.lernet.engine.TrafficDisplay
import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveConnStatus
import app.lernet.engine.live.LiveFeed
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.engine.site.ConnectionTape
import app.lernet.engine.site.SiteExitNames
import app.lernet.engine.site.SiteObservation
import app.lernet.engine.site.SiteRoute
import app.lernet.engine.site.TrafficEntry
import app.lernet.engine.text.JournalCopy
import app.lernet.engine.text.JournalWords
import app.lernet.log.PendingRecordingExport
import app.lernet.log.rememberJournalExport
import app.lernet.log.rememberRecordingExport
import app.lernet.ui.components.InstrumentPageBar
import app.lernet.ui.components.InstrumentSheet
import app.lernet.ui.components.copyUserText
import app.lernet.ui.controls.ClearRequestHistory
import app.lernet.ui.controls.ConnectionTapePanel
import app.lernet.ui.controls.InstrumentAction
import app.lernet.ui.controls.InstrumentActions
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCard
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.JournalCopyOptions
import app.lernet.ui.controls.JournalFocus
import app.lernet.ui.controls.JournalReadingStamp
import app.lernet.ui.controls.JournalRelation
import app.lernet.ui.controls.JournalRelationBar
import app.lernet.ui.controls.JournalRequestLabel
import app.lernet.ui.controls.JournalSelection
import app.lernet.ui.controls.JournalTape
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.RelatedRequestsKey
import app.lernet.ui.controls.SiteCheckKey
import app.lernet.ui.controls.TapeKey
import app.lernet.ui.controls.TechnicalJournal
import app.lernet.ui.controls.TrafficSummaryKey
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.controls.rememberDialogDecision
import app.lernet.ui.controls.rememberTrafficSummary
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.layout.rememberCompactMetrics
import app.lernet.ui.status.silenceBanner
import app.lernet.ui.theme.LerNetDimens
import app.lernet.ui.theme.LerNetOk
import kotlinx.coroutines.flow.Flow

/** Audit J7 (mockup m5): what the user filters by — through the VPN, direct, no reply. */
internal enum class JournalFilter(val label: Int) {
    ALL(R.string.journal_all),
    VPN(R.string.journal_vpn),
    DIRECT(R.string.journal_direct),
    SILENT(R.string.journal_silent),
}

private fun relatedFields(row: LiveConn) = JournalRelation.fields(
    row.siteObservation()?.address?.host, row.rule, row.observedExit, uid = row.uid,
)

internal fun journalMatches(row: LiveConn, title: String, query: String, filter: JournalFilter): Boolean {
    val kind = when (filter) {
        JournalFilter.ALL -> true
        JournalFilter.VPN -> row.journalRoute() == SiteRoute.VPN
        JournalFilter.DIRECT -> row.journalRoute() == SiteRoute.DIRECT
        JournalFilter.SILENT -> row.journalSilent()
    }
    val q = query.trim()
    if (!kind || q.isEmpty()) return kind
    fun String?.containsQuery() = this?.contains(q, ignoreCase = true) == true
    return title.containsQuery() ||
        row.domain.containsQuery() ||
        row.dest.containsQuery() ||
        row.app.containsQuery() ||
        row.rule?.let(JournalWords::kernel).containsQuery() ||
        row.uid?.let { "uid $it" }.containsQuery() ||
        row.pid?.let { "pid $it" }.containsQuery() ||
        row.transport.containsQuery() ||
        row.protocol.containsQuery() ||
        row.ipVersion?.let { "IPv$it" }.containsQuery() ||
        row.observedExit.containsQuery() ||
        JournalWords.kernel(row.outbound).containsQuery() ||
        row.routeChain.any { JournalWords.kernel(it).containsQuery() }
}

/**
 * Audit J1–J8 (mockup m5): «Журнал запросов» — search and filter chips instead of pages and wide buttons,
 * ⏸ for the live record, actions in ⋮, details in a bottom sheet. Status is the strip above (G1).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagScreen(
    state: DiagUiState,
    onIntent: (DiagIntent) -> Unit,
    onBack: () -> Unit,
    events: Flow<DiagEvent>,
    onOpenNetwork: () -> Unit = {},
    readSessionJournal: suspend () -> List<String> = { emptyList() },
    onOpenTrace: (() -> Unit)? = null,
    onCheckSite: ((SiteObservation) -> Unit)? = null,
    deck: JournalTape = remember { JournalTape() },
    exitNames: () -> SiteExitNames? = { null },
) {
    val metrics = rememberCompactMetrics()
    var menu by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(JournalFilter.ALL) }
    val selection = remember { JournalSelection<LiveConn>() }
    var technical by rememberSaveable { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    var copyOptions by remember { mutableStateOf(false) }
    var logQuery by rememberSaveable { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    BackHandler(enabled = technical) { technical = false }
    val recordingExport: PendingRecordingExport = viewModel()
    ObserveDiagEvents(events, recordingExport)
    val listState = rememberLazyListState()
    val moment = deck.moment
    var related by remember { mutableStateOf<JournalRelation?>(null) }
    LaunchedEffect(related) { if (related != null) listState.scrollToItem(0) }
    LaunchedEffect(deck.pendingJump) {
        if (deck.pendingJump) {
            clear = false
            copyOptions = false
            related = null
            query = ""
            filter = JournalFilter.ALL
            selection.close()
            technical = false
            listState.scrollToItem(0)
            deck.jumped()
        }
    }
    val position = deck.position
    if (position != null) {
        BackHandler(onBack = deck::close)
        ConnectionTapePanel(position, deck::close, onCheckSite)
        return
    }
    var entries by remember(technical, refresh) { mutableStateOf<List<String>?>(null) }
    if (technical) LaunchedEffect(refresh) { entries = readSessionJournal() }
    val lines = remember(entries, logQuery) { JournalCopy.matching(entries.orEmpty(), logQuery) }
    Scaffold(
        modifier = Modifier.instrumentDesk(), containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground,
        topBar = {
            InstrumentPageBar(
                title = { Text(if (technical) JournalWords.TECHNICAL else stringResource(R.string.diag_title)) },
                navigationIcon = {
                    InstrumentIconKey(onClick = { if (technical) technical = false else onBack() }) {
                        Icon(LerNetSymbols.arrowBack(), contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    if (!technical) {
                        InstrumentIconKey(
                            onClick = { onIntent(DiagIntent.SetRecording(!state.recording)) },
                            Modifier.testTag("journal_live")
                        ) {
                            Icon(
                                if (state.recording) LerNetSymbols.pause() else LerNetSymbols.record(),
                                contentDescription = stringResource(
                                    if (state.recording) R.string.journal_live_pause else R.string.journal_live_resume
                                ),
                                tint =
                                if (state.recording) {
                                    MaterialTheme.colorScheme.tertiary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                    InstrumentIconKey(onClick = { menu = true }, Modifier.testTag("journal_more")) {
                        Icon(LerNetSymbols.more(), contentDescription = stringResource(R.string.journal_more))
                    }
                    InstrumentMenu(menu, onDismissRequest = { menu = false }) {
                        if (technical) {
                            InstrumentMenuItem(text = { Text("Обновить журнал") }, onClick = {
                                menu = false
                                refresh++
                            })
                        } else {
                            InstrumentMenuItem(text = { Text(JournalWords.TECHNICAL) }, onClick = {
                                menu = false
                                technical = true
                            })
                        }
                        InstrumentMenuItem(text = {
                            Text(
                                when {
                                    !technical -> stringResource(R.string.journal_copy_choice)
                                    logQuery.isNotBlank() -> stringResource(R.string.journal_copy_matches, lines.size)
                                    else -> stringResource(R.string.journal_copy)
                                }
                            )
                        }, enabled = !technical || lines.isNotEmpty(), onClick = {
                            menu = false
                            if (technical) onIntent(DiagIntent.CopyTechnical(lines)) else copyOptions = true
                        })
                        InstrumentMenuItem(text = {
                            Text(
                                stringResource(
                                    if (technical && logQuery.isNotBlank()) R.string.journal_save_all else R.string.journal_share
                                )
                            )
                        }, onClick = {
                            menu = false
                            onIntent(DiagIntent.ShareLogs)
                        })
                        if (!technical) {
                            InstrumentMenuItem(
                                text = { Text(stringResource(R.string.journal_save_record)) },
                                onClick = {
                                    menu = false
                                    onIntent(DiagIntent.ExportRecording)
                                }
                            )
                        }
                        if (!technical && (state.recorded != null || state.rows.any { it.status != LiveConnStatus.OPEN })) {
                            InstrumentMenuItem(
                                text = { Text(stringResource(R.string.journal_clear)) },
                                onClick = {
                                    menu = false
                                    clear = true
                                }
                            )
                        }
                        if (technical || onOpenTrace == null) {
                            HorizontalDivider()
                            InstrumentMenuItem(
                                text = { Text(stringResource(R.string.expert_device_network)) },
                                onClick = {
                                    menu = false
                                    onOpenNetwork()
                                }
                            )
                        }
                    }
                },

            )
        },
    ) { padding ->
        if (technical) {
            TechnicalJournal(
                lines, logQuery, { logQuery = it },
                Modifier.padding(padding).padding(metrics.gutter), loading = entries == null
            )
            return@Scaffold
        }
        val rows = state.rows
        val summary = rememberTrafficSummary<LiveConn> {
            selection.open(it.id, it, frozen = true)
        }
        val reading = selection.reading(rows.firstOrNull { it.id == selection.id }) { last, next ->
            last.journalIdentity() == next.journalIdentity()
        }
        val owners = rememberJournalFaces(rows, reading?.row)
        val system = stringResource(R.string.diag_system)
        val shared = stringResource(R.string.journal_shared_uid)
        fun title(row: LiveConn): String = when (val face = owners.face(row)) {
            is AppFace.Installed -> face.label
            AppFace.System -> system
            AppFace.Unknown -> JournalWords.UNKNOWN_APP
            is AppFace.Shared -> shared.format(face.uid)
            is AppFace.Uid -> JournalWords.uidLabeled(face.uid)
            is AppFace.Pid -> "pid ${face.pid}"
        }
        fun searchTitle(row: LiveConn): String = when (val face = owners.face(row)) {
            is AppFace.Installed -> "${face.label} ${face.packageName}"
            is AppFace.Shared -> title(row) + face.candidates.joinToString(" ") { " ${it.label} ${it.packageName}" }
            else -> title(row)
        }
        val visible = remember(rows, query, filter, moment, owners, system, shared, related) {
            rows.filter {
                moment?.includes(it.createdAt) != false &&
                    related?.matches(relatedFields(it)) != false &&
                    journalMatches(it, if (query.isBlank()) "" else searchTitle(it), query, filter)
            }
        }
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
        val tape = remember(visible) {
            val names = exitNames()
            ConnectionTape.capture(
                visible.mapNotNull { row ->
                    row.siteObservation()?.let { names?.apply(it) ?: it }
                }
            )
        }
        val filtering = query.isNotEmpty() || filter != JournalFilter.ALL || moment != null || related != null
        val showTools = rows.isNotEmpty() || filtering
        val focus = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        LazyColumn(
            Modifier.padding(padding).fillMaxSize().padding(horizontal = metrics.gutter).testTag("journal_list"),
            state = listState,
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            related?.let { active ->
                item(key = "related") {
                    JournalRelationBar(active, visible.size) { related = null }
                }
            }
            if (state.vpnUp && state.restoringFeed) {
                item(key = "restoring") {
                    Text(
                        stringResource(R.string.connections_restoring), Modifier.padding(vertical = 6.dp).testTag("journal_restoring"),
                        style = MaterialTheme.typography.bodyMedium, color = LightGuide.warning
                    )
                }
            }
            if (moment != null) {
                item(key = "moment") {
                    JournalFocus(moment) { deck.focus(null) }
                }
            }
            if (onOpenTrace != null) {
                item(key = "trace-and-network") {
                    InstrumentActions(
                        listOf(
                            InstrumentAction("Трасса", onOpenTrace, tag = "diagnostics_trace"),
                            InstrumentAction(
                                stringResource(R.string.expert_device_network),
                                onOpenNetwork,
                                tag = "diagnostics_network"
                            ),
                        )
                    )
                }
            }
            if (showTools) {
                item(key = "search") {
                    Row(
                        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        InstrumentSearch(
                            query, { query = it }, stringResource(R.string.journal_search),
                            Modifier.weight(1f), wellHeight = 46.dp, inputModifier = Modifier.testTag("journal_search")
                        )
                        TrafficSummaryKey(summary, visible, { row ->
                            row.siteObservation()?.let { TrafficEntry.from(it, title(row)) }
                        }, partial = rows.size >= LiveFeed.DEFAULT_MAX_ROWS)
                    }
                }
            }
            if (showTools) {
                item(key = "filter") {
                    // Scrolls sideways on a narrow phone instead of breaking «Без ответа» into letters.
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        JournalFilter.entries.forEach { option ->
                            InstrumentChoice(
                                filter == option, { filter = option }, label = { Text(stringResource(option.label)) },
                                modifier = Modifier.testTag("journal_filter_${option.name.lowercase()}")
                            )
                        }
                    }
                }
            }
            item { SilenceNote(state) }
            if (tape != null || !filtering && rows.isEmpty()) {
                item(key = "connections-tape") {
                    val source = tape ?: remember { ConnectionTape.demonstration() }
                    TapeKey(source, {
                        focus.clearFocus()
                        keyboard?.hide()
                        deck.open(source)
                    }, Modifier.padding(vertical = 4.dp))
                }
            }
            if (state.recording) {
                item {
                    Text(
                        stringResource(R.string.journal_live_on), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
            }
            val resolving = !owners.ready && query.isNotBlank() && visible.isEmpty()
            when {
                resolving -> item { EmptyNote(stringResource(R.string.journal_owners_loading)) }
                related != null && visible.isEmpty() -> item { EmptyNote(stringResource(R.string.journal_nothing_found)) }
                moment != null && visible.isEmpty() -> item { EmptyNote(stringResource(R.string.journal_moment_empty)) }
                !state.vpnUp && rows.isEmpty() -> item { EmptyNote(stringResource(R.string.diag_need_vpn)) }
                state.restoringFeed && rows.isEmpty() -> Unit
                rows.isEmpty() -> item { EmptyNote(stringResource(R.string.diag_empty)) }
                visible.isEmpty() -> item { EmptyNote(stringResource(R.string.journal_nothing_found)) }
            }
            if (filtering && visible.isEmpty() && !resolving) {
                item(key = "restore-all") {
                    InstrumentAuxKey(onClick = {
                        focus.clearFocus()
                        keyboard?.hide()
                        query = ""
                        filter = JournalFilter.ALL
                        deck.focus(null)
                        related = null
                    }, modifier = Modifier.testTag("journal_restore_all")) { Text(stringResource(R.string.journal_restore_all)) }
                }
            }
            items(visible, key = { it.id }) { row ->
                JournalRow(row, owners.face(row), title(row)) { selection.open(row.id, row) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
            }
            if (rows.isNotEmpty()) {
                item {
                    Text(
                        stringResource(R.string.journal_hint), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
        }
        if (reading != null) {
            val selected = reading.row
            fun dismiss() {
                selection.close()
            }
            InstrumentSheet(
                onDismissRequest = { dismiss() },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ) {
                val observation = selected.siteObservation()
                JournalDetails(
                    selected, owners.face(selected), title(selected), reading.frozen,
                    state.probePath, state.ping,
                    onCheckSite = if (observation != null && onCheckSite != null) {
                        (
                            {
                                dismiss()
                                onCheckSite(observation)
                            }
                            )
                    } else {
                        null
                    },
                    close = ::dismiss, onPing = { onIntent(DiagIntent.Ping(it)) }, rows = rows
                ) { match ->
                    dismiss()
                    focus.clearFocus()
                    keyboard?.hide()
                    query = ""
                    filter = JournalFilter.ALL
                    deck.focus(null)
                    related = match
                }
            }
        }
    }
}

@Composable
private fun JournalRow(row: LiveConn, face: AppFace, title: String, onClick: () -> Unit) {
    val tone = row.journalRoute()
    val host = row.domain?.takeIf { it.isNotBlank() } ?: row.dest
    val tail = when {
        row.status == LiveConnStatus.UNOBSERVED && row.downlink == 0L -> JournalWords.STATE_UNOBSERVED
        row.journalSilent() -> stringResource(R.string.journal_no_reply)
        !row.rule.isNullOrBlank() -> JournalWords.ruleLabeled(row.rule!!)
        else -> null
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DiagAppIcon(face)
        JournalRequestLabel(title, host, tail, row.observedExit.takeIf { tone == SiteRoute.VPN }, Modifier.weight(1f)) {
            JournalBadge(tone)
        }
    }
}

@Composable
private fun JournalBadge(tone: SiteRoute) {
    val (label, color) = when (tone) {
        SiteRoute.VPN -> stringResource(R.string.journal_badge_vpn) to MaterialTheme.colorScheme.primary
        SiteRoute.DIRECT -> stringResource(R.string.journal_badge_direct) to MaterialTheme.colorScheme.tertiary
        SiteRoute.BLOCK -> stringResource(R.string.journal_badge_block) to MaterialTheme.colorScheme.error
        SiteRoute.UNKNOWN -> JournalWords.BADGE_UNKNOWN to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        label, style = MaterialTheme.typography.labelMedium, color = color,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = .14f)).padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

/** Audit J5/J8: plain words and one bottom sheet, the same facts as before. */
@Composable
private fun JournalDetails(
    row: LiveConn,
    face: AppFace,
    title: String,
    frozen: Boolean,
    path: JournalPath?,
    ping: JournalPing?,
    onCheckSite: (() -> Unit)?,
    close: () -> Unit,
    onPing: (JournalProbe) -> Unit,
    rows: List<LiveConn>,
    showRelated: (JournalRelation) -> Unit
) {
    val model = DiagSnapshot.of(row)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var contentOpen by remember(row.journalIdentity()) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().testTag("journal_details").verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DiagAppIcon(face)
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            InstrumentIconKey(close, Modifier.size(44.dp).testTag("journal_close")) {
                KeyIcon(
                    KeyGlyph.Close,
                    Modifier.size(18.dp), description = stringResource(R.string.close)
                )
            }
        }
        JournalReadingStamp(row.createdAt, frozen)
        DetailLine(stringResource(R.string.journal_where), model.dest)
        model.domain?.takeUnless { it.equals(row.destHost, true) }?.let {
            DetailLine(stringResource(R.string.journal_site), it)
        }
        DetailLine(
            stringResource(R.string.journal_how),
            when (row.journalRoute()) {
                SiteRoute.DIRECT -> stringResource(R.string.journal_via_direct)
                SiteRoute.BLOCK -> stringResource(R.string.journal_badge_block)
                SiteRoute.UNKNOWN -> JournalWords.UNKNOWN_ROUTE
                SiteRoute.VPN -> when {
                    !row.observedExit.isNullOrBlank() -> JournalWords.viaExit(row.observedExit)
                    model.pipe == "proxy" || row.outbound.isBlank() -> stringResource(R.string.journal_via_vpn)
                    else -> stringResource(R.string.journal_via_named, model.pipe)
                }
            }
        )
        DetailLine(
            stringResource(R.string.journal_rule_title),
            model.rule?.let(JournalWords::kernel) ?: stringResource(R.string.diag_rule_unavailable)
        )
        DetailLine(
            stringResource(R.string.journal_state),
            when (model.status) {
                LiveConnStatus.OPEN -> stringResource(R.string.diag_status_open)
                LiveConnStatus.CLOSED -> stringResource(R.string.diag_status_ok)
                LiveConnStatus.UNOBSERVED -> JournalWords.STATE_UNOBSERVED
                LiveConnStatus.UNFINISHED ->
                    if (row.journalSilent()) {
                        stringResource(R.string.diag_status_silent)
                    } else {
                        JournalWords.STATE_DONE
                    }
            }
        )
        DetailLine(
            stringResource(R.string.journal_bytes),
            "↑ ${TrafficDisplay.formatBytes(model.uplink)} · ↓ ${TrafficDisplay.formatBytes(model.downlink)}"
        )
        val transport = listOfNotNull(model.transport, model.ipVersion?.let { "IPv$it" }).joinToString(" · ")
        if (transport.isNotEmpty()) DetailLine(stringResource(R.string.journal_kind), transport)
        model.protocol?.let { DetailLine(stringResource(R.string.journal_app_protocol), it) }
        if (model.routeChain.isNotEmpty()) DetailLine(stringResource(R.string.journal_chain), model.routeChain.joinToString(" → "))
        when (face) {
            is AppFace.Installed -> DetailLine(stringResource(R.string.journal_owner_package), face.packageName)
            is AppFace.Shared -> {
                Text(stringResource(R.string.journal_shared_apps), style = MaterialTheme.typography.bodyMedium)
                face.candidates.forEach { DetailLine(it.label, it.packageName) }
            }
            else -> Unit
        }
        if (face !is AppFace.Uid && face !is AppFace.Shared) {
            model.uid?.let {
                Text(JournalWords.uidLabeled(it), style = MaterialTheme.typography.bodySmall, color = muted)
            }
        }
        model.pid?.let { PidLine(it) }
        if (model.hasCapturedContent) {
            InstrumentAuxKey(
                onClick = { contentOpen = !contentOpen },
                modifier = Modifier.heightIn(min = 48.dp).testTag("journal_content")
            ) {
                Text(stringResource(if (contentOpen) R.string.diag_payload_hide else R.string.diag_payload_show))
            }
            if (contentOpen) {
                val body = MaterialTheme.typography.bodySmall
                model.requestLine?.let { Text(stringResource(R.string.diag_snap_path, it), style = body) }
                model.headers?.let { Text(stringResource(R.string.diag_snap_headers, it), style = body) }
                model.body?.let { Text(stringResource(R.string.diag_snap_body, it), style = body) }
                if (model.bodyTruncated) Text(stringResource(R.string.diag_body_truncated), style = body, color = muted)
            }
        } else {
            Text(
                stringResource(
                    if (model.wire == DiagSnapshot.Wire.TLS) R.string.diag_payload_encrypted else R.string.diag_payload_unavailable
                ),
                style = MaterialTheme.typography.bodySmall, color = muted
            )
        }
        RelatedRequestsKey(row, rows, ::relatedFields, showRelated)
        if (onCheckSite != null) SiteCheckKey(onCheckSite, Modifier.fillMaxWidth())
        JournalProbePanel(row, path, ping, onPing)
    }
}

@Composable
private fun JournalProbePanel(row: LiveConn, path: JournalPath?, ping: JournalPing?, onPing: (JournalProbe) -> Unit) {
    val owner = row.journalIdentity()
    val endpoint = owner.endpoint
    val target = remember(endpoint) { endpoint.tcpTarget() }
    val typed = if (path == null || target == null) null else JournalProbe(owner, path)
    var confirm by remember(typed) { mutableStateOf(false) }
    val result = ping?.takeIf { it.probe.owner == owner }
    val stage = if (result != null && result.probe != typed) JournalPingStage.CHANGED else result?.stage
    val checking = stage == JournalPingStage.CHECKING
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    if (typed != null) {
        Text(
            stringResource(
                when (typed.path.channel) {
                    JournalPath.Channel.LISTENER -> R.string.journal_current_endpoint
                    JournalPath.Channel.DIRECT -> R.string.journal_direct_endpoint
                    JournalPath.Channel.POLICY -> R.string.journal_policy_endpoint
                },
                endpoint.display
            ),
            style = MaterialTheme.typography.bodyMedium, color = muted
        )
        when {
            !row.transport.isNullOrBlank() && !row.transport.equals("tcp", true) ->
                Text(
                    stringResource(R.string.journal_new_tcp, row.transport.orEmpty().uppercase()),
                    style = MaterialTheme.typography.bodySmall, color = muted
                )
            !typed.path.confirm -> Text(
                stringResource(R.string.journal_tcp_hint),
                style = MaterialTheme.typography.bodySmall, color = muted
            )
        }
        InstrumentKey(
            onClick = { if (typed.path.confirm) confirm = true else onPing(typed) }, enabled = !checking,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("journal_ping")
        ) {
            Text(
                stringResource(
                    when {
                        checking -> R.string.journal_tcp_wait
                        typed.path.channel == JournalPath.Channel.DIRECT -> R.string.journal_direct_button
                        typed.path.channel == JournalPath.Channel.POLICY -> R.string.journal_policy_button
                        else -> R.string.journal_check
                    }
                )
            )
        }
        if (confirm && typed.path.confirm) {
            JournalProbeConsent(typed, { confirm = false }, onPing)
        }
    } else {
        Text(
            stringResource(if (target == null) R.string.journal_tcp_unavailable else R.string.journal_path_unavailable),
            style = MaterialTheme.typography.bodySmall, color = muted
        )
    }
    if (stage != null && !checking) {
        val message = when (stage) {
            JournalPingStage.ACCEPTED -> stringResource(R.string.diag_ping, requireNotNull(result?.elapsedMs))
            JournalPingStage.CHANGED -> stringResource(R.string.journal_path_changed)
            else -> stringResource(R.string.diag_ping_fail)
        }
        Text(
            message, Modifier.testTag("journal_ping_result"), style = MaterialTheme.typography.bodyMedium,
            color = when (stage) {
                JournalPingStage.ACCEPTED -> LerNetOk
                JournalPingStage.FAILED -> MaterialTheme.colorScheme.error
                else -> muted
            }
        )
    }
}

@Composable
private fun JournalProbeConsent(probe: JournalProbe, dismiss: () -> Unit, onPing: (JournalProbe) -> Unit) {
    val policy = probe.path.channel == JournalPath.Channel.POLICY
    val decision = rememberDialogDecision(probe)
    val cancel = decision.once(dismiss)
    val accept = decision.once {
        dismiss()
        onPing(probe)
    }
    InstrumentDialog(
        onDismissRequest = cancel,
        title = { Text(stringResource(if (policy) R.string.journal_policy_title else R.string.journal_direct_title)) },
        scroll = rememberScrollState(), text = {
            Text(
                stringResource(
                    if (policy) R.string.journal_policy_warning else R.string.journal_direct_warning,
                    probe.owner.endpoint.display
                ),
                modifier = Modifier.testTag("journal_direct_warning")
            )
        },
        dismissButton = {
            InstrumentAuxKey(cancel, Modifier.testTag("journal_direct_cancel")) {
                Text(stringResource(R.string.cancel))
            }
        },
        confirmButton = {
            InstrumentKey(accept, Modifier.testTag("journal_direct_confirm")) {
                Text(stringResource(if (policy) R.string.journal_policy_confirm else R.string.journal_direct_confirm))
            }
        },
    )
}

@Composable
private fun DetailLine(label: String, value: String) {
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (maxWidth < 320.dp * scale) {
            Column {
                Text(label, style = MaterialTheme.typography.bodySmall, color = labelColor)
                Text(value, style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    label, style = MaterialTheme.typography.bodyMedium, color = labelColor,
                    modifier = Modifier.width(110.dp * scale)
                )
                Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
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

@Composable
private fun SilenceNote(state: DiagUiState) {
    val channel = state.snapshot.reportedChannel
    val waits = state.snapshot.liveReplies
    if (channel == ChannelHealth.PIPE_SILENT && waits != null && waits.delayed > 0) {
        Text(
            stringResource(
                R.string.channel_wait_detail, waits.delayed, waits.active,
                TunnelProbeSchedule.SILENCE_MS / 1_000
            ),
            style = MaterialTheme.typography.bodySmall, color = LightGuide.warning
        )
        return
    }
    val text = when (channel) {
        ChannelHealth.TUNNEL_DEAD,
        ChannelHealth.PIPE_SILENT,
        -> silenceBanner(channel, state.snapshot.pipeSilentCount, state.snapshot.pipeTunnelCount)
        ChannelHealth.UNKNOWN,
        ChannelHealth.HOP_UP,
        ChannelHealth.HOP_DOWN,
        ChannelHealth.HOP_LOST,
        ChannelHealth.DATA_STALLED,
        -> return
    }
    Text(
        text, style = MaterialTheme.typography.bodySmall,
        color = if (channel == ChannelHealth.PIPE_SILENT) {
            LightGuide.warning
        } else {
            MaterialTheme.colorScheme.error
        }
    )
}

@Composable
private fun EmptyNote(text: String) {
    InstrumentCard(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text,
            modifier = Modifier.padding(LerNetDimens.contentPadding),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
