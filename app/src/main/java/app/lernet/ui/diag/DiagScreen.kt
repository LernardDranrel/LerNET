package app.lernet.ui.diag

import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.components.InstrumentPageBar

import app.lernet.ui.components.InstrumentSheet

import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCard
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem

import android.app.Activity
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.BuildConfig
import app.lernet.LerNetApp
import app.lernet.R
import app.lernet.engine.text.JournalWords
import app.lernet.engine.TrafficDisplay
import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveConnStatus
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import app.lernet.log.LogShare
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.layout.rememberCompactMetrics
import app.lernet.ui.routes.ink
import app.lernet.engine.site.SiteRoute
import app.lernet.ui.status.silenceBanner
import app.lernet.ui.status.silenceTitle
import app.lernet.ui.theme.LerNetDimens
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import app.lernet.ui.theme.LerNetOk
import app.lernet.ui.theme.lernetButton
import kotlinx.coroutines.flow.Flow

/** Audit J7 (mockup m5): what the user filters by — through the VPN, direct, no reply. */
internal enum class JournalFilter(val label: Int) {
    ALL(R.string.journal_all), VPN(R.string.journal_vpn), DIRECT(R.string.journal_direct), SILENT(R.string.journal_silent),
}

internal fun journalMatches(row: LiveConn, title: String, query: String, filter: JournalFilter): Boolean {
    val kind = when (filter) {
        JournalFilter.ALL -> true
        JournalFilter.VPN -> row.journalRoute() == SiteRoute.VPN
        JournalFilter.DIRECT -> row.journalRoute() == SiteRoute.DIRECT
        JournalFilter.SILENT -> row.journalSilent()
    }
    val q = query.trim()
    return kind && (q.isEmpty() || listOfNotNull(title, row.domain, row.dest, row.app, row.rule).any { it.contains(q, ignoreCase = true) })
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
    onCheckSite: ((app.lernet.engine.site.SiteObservation) -> Unit)? = null,
    deck: app.lernet.ui.controls.JournalTape = remember { app.lernet.ui.controls.JournalTape() },
    exitNames: () -> app.lernet.engine.site.SiteExitNames? = { null },
) {
    val metrics = rememberCompactMetrics()
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(JournalFilter.ALL) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var captured by remember { mutableStateOf<LiveConn?>(null) }
    var technical by rememberSaveable { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }
    androidx.activity.compose.BackHandler(enabled = technical) { technical = false }
    ObserveDiagEvents(events)
    val listState = rememberLazyListState()
    val position = deck.position
    if (position != null) {
        androidx.activity.compose.BackHandler(onBack = deck::close)
        app.lernet.ui.controls.ConnectionTapePanel(position, deck::close, onCheckSite)
        return
    }
    Scaffold(
        modifier = Modifier.instrumentDesk(), containerColor = androidx.compose.ui.graphics.Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground,
        topBar = {
            InstrumentPageBar(
                title = { Text(if (technical) JournalWords.TECHNICAL else stringResource(R.string.diag_title)) },
                navigationIcon = {
                    InstrumentIconKey(onClick = { if (technical) technical = false else onBack() }) {
                        Icon(LerNetSymbols.arrowBack(), contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    if (!technical) InstrumentIconKey(onClick = { onIntent(DiagIntent.SetRecording(!state.recording)) }, Modifier.testTag("journal_live")) {
                        Icon(
                            if (state.recording) LerNetSymbols.pause() else LerNetSymbols.record(),
                            contentDescription = stringResource(if (state.recording) R.string.journal_live_pause else R.string.journal_live_resume),
                            tint = if (state.recording) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    InstrumentIconKey(onClick = { menu = true }, Modifier.testTag("journal_more")) {
                        Icon(LerNetSymbols.more(), contentDescription = stringResource(R.string.journal_more))
                    }
                    InstrumentMenu(menu, onDismissRequest = { menu = false }) {
                        if (technical) {
                            InstrumentMenuItem(text = { Text("Обновить журнал") }, onClick = { menu = false; refresh++ })
                        } else {
                            InstrumentMenuItem(text = { Text(JournalWords.TECHNICAL) }, onClick = { menu = false; technical = true })
                        }
                        InstrumentMenuItem(text = { Text(stringResource(R.string.journal_copy)) }, onClick = { menu = false; onIntent(DiagIntent.CopyLogs) })
                        InstrumentMenuItem(text = { Text(stringResource(R.string.journal_share)) }, onClick = { menu = false; onIntent(DiagIntent.ShareLogs) })
                        if (!technical) InstrumentMenuItem(text = { Text(stringResource(R.string.journal_save_record)) }, onClick = { menu = false; onIntent(DiagIntent.ExportRecording) })
                        if (technical || onOpenTrace == null) {
                            HorizontalDivider()
                            InstrumentMenuItem(text = { Text(stringResource(R.string.expert_device_network)) },
                                onClick = { menu = false; onOpenNetwork() })
                        }
                    }
                },

            )
        },
    ) { padding ->
        if (technical) {
            var entries by remember { mutableStateOf<List<String>?>(null) }
            LaunchedEffect(refresh) { entries = readSessionJournal() }
            app.lernet.ui.controls.TechnicalJournal(entries.orEmpty(), Modifier.padding(padding).padding(metrics.gutter), loading = entries == null)
            return@Scaffold
        }
        val rows = debugSampleRows(state.rows)
        val summary = app.lernet.ui.controls.rememberTrafficSummary<LiveConn> { captured = it; selectedId = it.id }
        val packages = context.packageManager
        val titles = remember(rows) { HashMap<String, String>() }
        val system = stringResource(R.string.diag_system)
        fun title(row: LiveConn): String = titles.getOrPut(row.id) {
            when (val face = resolveAppFace(packages, row.uid, row.pid, row.app)) {
                is AppFace.Installed -> face.label
                AppFace.System -> system
                is AppFace.Uid -> JournalWords.uidLabeled(face.uid)
                is AppFace.Pid -> "pid ${face.pid}"
            }
        }
        val visible = remember(rows, query, filter) {
            rows.filter { journalMatches(it, if (query.isBlank()) "" else title(it), query, filter) }
        }
        val tape = remember(visible) {
            val names = exitNames()
            app.lernet.engine.site.ConnectionTape.capture(visible.mapNotNull { row ->
                row.siteObservation()?.let { names?.apply(it) ?: it }
            })
        }
        val filtering = query.isNotEmpty() || filter != JournalFilter.ALL
        val showTools = rows.isNotEmpty() || filtering
        val focus = androidx.compose.ui.platform.LocalFocusManager.current
        val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
        LazyColumn(
            Modifier.padding(padding).fillMaxSize().padding(horizontal = metrics.gutter).testTag("journal_list"),
            state = listState,
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (onOpenTrace != null) item(key = "trace-and-network") {
                app.lernet.ui.controls.InstrumentActions(listOf(
                    app.lernet.ui.controls.InstrumentAction("Трасса", onOpenTrace, tag = "diagnostics_trace"),
                    app.lernet.ui.controls.InstrumentAction(stringResource(R.string.expert_device_network), onOpenNetwork, tag = "diagnostics_network"),
                ))
            }
            if (showTools) item(key = "search") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    InstrumentSearch(query, { query = it }, stringResource(R.string.journal_search),
                        Modifier.weight(1f).testTag("journal_search"), wellHeight = 46.dp)
                    app.lernet.ui.controls.TrafficSummaryKey(summary, visible, { row ->
                        row.siteObservation()?.let { app.lernet.engine.site.TrafficEntry.from(it, title(row)) }
                    })
                }
            }
            if (showTools) item(key = "filter") {
                // Scrolls sideways on a narrow phone instead of breaking «Без ответа» into letters.
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    JournalFilter.entries.forEach { option ->
                        InstrumentChoice(filter == option, { filter = option }, label = { Text(stringResource(option.label)) },
                            modifier = Modifier.testTag("journal_filter_${option.name.lowercase()}"))
                    }
                }
            }
            item { SilenceNote(state) }
            if (tape != null || !filtering && rows.isEmpty()) item(key = "connections-tape") {
                val source = tape ?: remember { app.lernet.engine.site.ConnectionTape.demonstration() }
                app.lernet.ui.controls.TapeKey(source, {
                    focus.clearFocus()
                    keyboard?.hide()
                    deck.open(source)
                }, Modifier.padding(vertical = 4.dp))
            }
            if (state.recording) item {
                Text(stringResource(R.string.journal_live_on), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary)
            }
            when {
                !state.vpnUp && rows.isEmpty() -> item { EmptyNote(stringResource(R.string.diag_need_vpn)) }
                rows.isEmpty() -> item { EmptyNote(stringResource(R.string.diag_empty)) }
                visible.isEmpty() -> item { EmptyNote(stringResource(R.string.journal_nothing_found)) }
            }
            if (filtering && visible.isEmpty()) item(key = "restore-all") {
                InstrumentAuxKey(onClick = {
                    focus.clearFocus()
                    keyboard?.hide()
                    query = ""
                    filter = JournalFilter.ALL
                }, modifier = Modifier.testTag("journal_restore_all")) { Text(stringResource(R.string.journal_restore_all)) }
            }
            items(visible, key = { it.id }) { row ->
                JournalRow(row, title(row)) { selectedId = row.id }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
            }
            if (rows.isNotEmpty()) item {
                Text(stringResource(R.string.journal_hint), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
        }
        val selected = captured ?: rows.firstOrNull { it.id == selectedId }
        if (selected != null) {
            fun dismiss() { captured = null; selectedId = null }
            InstrumentSheet(onDismissRequest = { dismiss() }) {
                val observation = selected.siteObservation()
                JournalDetails(selected, title(selected), if (state.pingId == selected.id) state.pingText else null,
                    onCheckSite = if (observation != null && onCheckSite != null) ({ dismiss(); onCheckSite(observation) }) else null,
                    onPing = { onIntent(DiagIntent.Ping(selected)) })
            }
        }
    }
}

@Composable
private fun JournalRow(row: LiveConn, title: String, onClick: () -> Unit) {
    val face = rememberAppFace(row.uid, row.pid, row.app)
    val tone = row.journalRoute()
    val host = row.domain?.takeIf { it.isNotBlank() } ?: row.dest
    val tail = when {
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
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(host, tail).joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        JournalBadge(tone)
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
    Text(label, style = MaterialTheme.typography.labelMedium, color = color,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = .14f)).padding(horizontal = 8.dp, vertical = 3.dp))
}

/** Audit J5/J8: plain words and one bottom sheet, the same facts as before. */
@Composable
private fun JournalDetails(row: LiveConn, title: String, ping: String?, onCheckSite: (() -> Unit)?, onPing: () -> Unit) {
    val model = DiagSnapshot.of(row)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var contentOpen by remember(row.id) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp).testTag("journal_details"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DiagAppIcon(rememberAppFace(row.uid, row.pid, row.app))
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            JournalBadge(row.journalRoute())
        }
        DetailLine(stringResource(R.string.journal_where), model.dest)
        model.domain?.let { DetailLine(stringResource(R.string.journal_site), it) }
        DetailLine(stringResource(R.string.journal_how), when (row.journalRoute()) {
            SiteRoute.DIRECT -> stringResource(R.string.journal_via_direct)
            SiteRoute.BLOCK -> stringResource(R.string.journal_badge_block)
            SiteRoute.UNKNOWN -> JournalWords.UNKNOWN_ROUTE
            SiteRoute.VPN -> if (model.pipe == "proxy" || row.outbound.isBlank()) stringResource(R.string.journal_via_vpn)
                else stringResource(R.string.journal_via_named, model.pipe)
        })
        DetailLine(stringResource(R.string.journal_rule_title), model.rule?.let(JournalWords::kernel) ?: stringResource(R.string.diag_rule_unavailable))
        DetailLine(stringResource(R.string.journal_state), when (model.status) {
            LiveConnStatus.OPEN -> stringResource(R.string.diag_status_open)
            LiveConnStatus.CLOSED -> stringResource(R.string.diag_status_ok)
            LiveConnStatus.UNFINISHED -> if (row.journalSilent()) stringResource(R.string.diag_status_silent) else JournalWords.STATE_DONE
        })
        DetailLine(stringResource(R.string.journal_bytes), "↑ ${TrafficDisplay.formatBytes(model.uplink)} · ↓ ${TrafficDisplay.formatBytes(model.downlink)}")
        val transport = listOfNotNull(model.transport, model.ipVersion?.let { "IPv$it" }).joinToString(" · ")
        if (transport.isNotEmpty()) DetailLine(stringResource(R.string.journal_kind), transport)
        model.protocol?.let { DetailLine(stringResource(R.string.journal_app_protocol), it) }
        if (model.routeChain.isNotEmpty()) DetailLine(stringResource(R.string.journal_chain), model.routeChain.joinToString(" → "))
        model.uid?.let { Text(JournalWords.uidLabeled(it), style = MaterialTheme.typography.bodySmall, color = muted) }
        model.pid?.let { PidLine(it) }
        if (model.hasCapturedContent) {
            InstrumentAuxKey(onClick = { contentOpen = !contentOpen }, modifier = Modifier.heightIn(min = 48.dp)) {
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
            Text(stringResource(if (model.wire == DiagSnapshot.Wire.TLS) R.string.diag_payload_encrypted else R.string.diag_payload_unavailable),
                style = MaterialTheme.typography.bodySmall, color = muted)
        }
        if (onCheckSite != null) app.lernet.ui.controls.SiteCheckKey(onCheckSite, Modifier.fillMaxWidth())
        InstrumentKey(onClick = onPing, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("journal_ping")) {
            Text(stringResource(R.string.journal_check))
        }
        if (!ping.isNullOrBlank()) {
            val fail = ping == stringResource(R.string.diag_ping_fail)
            Text(stringResource(R.string.diag_ping, ping), style = MaterialTheme.typography.bodyMedium,
                color = if (fail) MaterialTheme.colorScheme.error else LerNetOk)
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(110.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun ObserveDiagEvents(events: Flow<DiagEvent>) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val copied = stringResource(R.string.copied)
    val saveFailed = stringResource(R.string.logs_save_failed)
    val emptyRec = stringResource(R.string.diag_recording_empty)
    val idleRec = stringResource(R.string.diag_recording_idle)
    var pendingRecording by remember { mutableStateOf<String?>(null) }
    val saveJournal = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            runCatching {
                val store = (context.applicationContext as LerNetApp).logStore
                LogShare.saveSession(context, store, uri)
            }.onFailure { Toast.makeText(context, saveFailed, Toast.LENGTH_SHORT).show() }
        }
    }
    val saveRecording = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val text = pendingRecording
        pendingRecording = null
        if (uri != null && text != null) {
            LogShare.saveText(context, text, uri)
        }
    }
    LaunchedEffect(events) {
        events.collect { event ->
            when (event) {
                is DiagEvent.Copied -> {
                    clipboard.setText(AnnotatedString(event.text))
                    Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
                }
                DiagEvent.ShareLogs -> saveJournal.launch(LogShare.SUGGESTED_NAME)
                is DiagEvent.ShareRecording -> {
                    pendingRecording = event.text
                    saveRecording.launch("lernet-live.txt")
                }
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
    val channel = state.snapshot.channel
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
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun debugSampleRows(live: List<LiveConn>): List<LiveConn> {
    if (!BuildConfig.DEBUG) return live
    val context = LocalContext.current
    val activity = context as? Activity ?: return live
    val enabled = activity.intent?.getBooleanExtra(DiagSample.EXTRA, false) == true
    if (!enabled) return live
    val extra = remember(context.packageName) { DiagSample.rows(context.packageManager, context.packageName) }
    return extra + live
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

