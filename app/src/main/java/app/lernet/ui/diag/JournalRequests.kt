package app.lernet.ui.diag

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveConnStatus
import app.lernet.engine.live.LiveFeed
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.engine.site.ConnectionTape
import app.lernet.engine.site.SiteRoute
import app.lernet.engine.site.TrafficEntry
import app.lernet.engine.text.JournalWords
import app.lernet.ui.controls.InstrumentAction
import app.lernet.ui.controls.InstrumentActions
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCard
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.JournalFocus
import app.lernet.ui.controls.JournalRelationBar
import app.lernet.ui.controls.JournalRequestLabel
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.TapeKey
import app.lernet.ui.controls.TrafficSummaryKey
import app.lernet.ui.controls.rememberTrafficSummary
import app.lernet.ui.status.silenceBanner
import app.lernet.ui.theme.LerNetDimens

@Composable
internal fun JournalSession.RequestList(
    state: DiagUiState,
    page: JournalRows,
    navigation: DiagNavigation,
    source: JournalSource,
    modifier: Modifier,
) {
    val rows = state.rows
    val visible = page.visible
    val summary = rememberTrafficSummary<LiveConn> {
        selection.open(it.id, it, frozen = true)
    }
    val tape = remember(visible) { page.tape(source) }
    val showTools = rows.isNotEmpty() || filtering
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LazyColumn(
        modifier.testTag("journal_list"),
        state = listState,
        contentPadding = PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        journalHeader(state, navigation, visible.size, this@RequestList)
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
                        row.siteObservation()?.let { TrafficEntry.from(it, page.title(row)) }
                    }, partial = rows.size >= LiveFeed.DEFAULT_MAX_ROWS)
                }
            }
        }
        if (showTools) item(key = "filter") { RequestFilters() }
        item { SilenceNote(state) }
        if (tape != null || !filtering && rows.isEmpty()) {
            item(key = "connections-tape") {
                val recording = tape ?: remember { ConnectionTape.demonstration() }
                TapeKey(recording, {
                    focus.clearFocus()
                    keyboard?.hide()
                    deck.open(recording)
                }, Modifier.padding(vertical = 4.dp))
            }
        }
        recordingStatus(state.recording)
        emptyMessages(state, page, this@RequestList) {
            focus.clearFocus()
            keyboard?.hide()
            show(null)
        }
        items(visible, key = { it.id }) { row ->
            JournalRow(row, page.faces.face(row), page.title(row)) { selection.open(row.id, row) }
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
}

private fun LazyListScope.journalHeader(state: DiagUiState, navigation: DiagNavigation, count: Int, session: JournalSession) {
    val moment = session.deck.moment
    val onOpenTrace = navigation.onOpenTrace
    session.related?.let { active ->
        item(key = "related") {
            JournalRelationBar(active, count) { session.related = null }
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
            JournalFocus(moment) { session.deck.focus(null) }
        }
    }
    if (onOpenTrace != null) {
        item(key = "trace-and-network") {
            InstrumentActions(
                listOf(
                    InstrumentAction("Трасса", onOpenTrace, tag = "diagnostics_trace"),
                    InstrumentAction(
                        stringResource(R.string.expert_device_network),
                        navigation.onOpenNetwork,
                        tag = "diagnostics_network"
                    ),
                )
            )
        }
    }
}

@Composable
private fun JournalSession.RequestFilters() {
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

private fun LazyListScope.emptyMessages(
    state: DiagUiState,
    page: JournalRows,
    session: JournalSession,
    restore: () -> Unit,
) {
    if (page.visible.isNotEmpty()) return
    val resolving = !page.faces.ready && session.query.isNotBlank()
    val message = when {
        resolving -> R.string.journal_owners_loading
        session.related != null -> R.string.journal_nothing_found
        session.deck.moment != null -> R.string.journal_moment_empty
        state.rows.isNotEmpty() -> R.string.journal_nothing_found
        !state.vpnUp -> R.string.diag_need_vpn
        state.restoringFeed -> null
        else -> R.string.diag_empty
    }
    if (message != null) item { EmptyNote(stringResource(message)) }
    if (session.filtering && !resolving) {
        item(key = "restore-all") {
            InstrumentAuxKey(restore, modifier = Modifier.testTag("journal_restore_all")) {
                Text(stringResource(R.string.journal_restore_all))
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

private fun LazyListScope.recordingStatus(recording: Boolean) {
    if (recording) {
        item {
            Text(
                stringResource(R.string.journal_live_on), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary
            )
        }
    }
}
