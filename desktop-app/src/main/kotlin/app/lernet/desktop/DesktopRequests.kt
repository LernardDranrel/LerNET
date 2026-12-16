package app.lernet.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.engine.site.ConnectionTape
import app.lernet.engine.site.RequestEndpoint
import app.lernet.engine.site.SiteRoute as JournalRoute
import app.lernet.engine.site.TrafficEntry
import app.lernet.engine.text.JournalWords
import app.lernet.engine.text.TrafficUnits
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.JournalFocus
import app.lernet.ui.controls.JournalReadingStamp
import app.lernet.ui.controls.JournalRelation
import app.lernet.ui.controls.JournalRelationBar
import app.lernet.ui.controls.JournalRequestLabel
import app.lernet.ui.controls.RelatedRequestsKey
import app.lernet.ui.controls.SiteCheckKey
import app.lernet.ui.controls.TapeKey
import app.lernet.ui.controls.TrafficSummaryKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun JournalFrame.filterRequests(): FilteredRequests {
    with(view) {
        val moment = deck.moment
        val sources = remember(rows) { rows.map { it.process }.distinct() }
        val identities by produceState<Map<String, ProcessIdentity>>(emptyMap(), sources) {
            value = withContext(Dispatchers.IO) {
                sources.associateWith(WindowsProcessIdentity::resolve)
            }
        }
        val labels = remember(rows, identities) {
            rows.associate { it.id to (identities[it.process] ?: WindowsProcessIdentity.cached(it.process)) }
        }
        val visible = remember(rows, moment, labels, query, kind, related) {
            rows.filter {
                moment?.includes(it.startedAt) != false &&
                    related?.matches(relatedFields(it)) != false &&
                    journalMatches(it, labels[it.id]?.label.orEmpty(), query, kind)
            }
        }
        return FilteredRequests(visible, labels)
    }
}

@Composable
internal fun JournalFrame.Summary(requests: FilteredRequests) {
    val visible = requests.visible
    val labels = requests.labels
    val tape = remember(visible) {
        val names = controller.sites.exitNames()
        ConnectionTape.capture(
            visible.mapNotNull { row ->
                row.siteObservation()?.let { names?.apply(it) ?: it }
            }
        )
    }
    if (tape != null) {
        Row(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TapeKey(tape, {
                view.closeDetails()
                deck.open(tape)
            }, Modifier.weight(1f))
            TrafficSummaryKey(summary, visible, { row ->
                row.siteObservation()?.let { TrafficEntry.from(it, labels[row.id]?.label.orEmpty()) }
            }, partial = historyFull)
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
internal fun JournalFrame.RequestList(requests: FilteredRequests, modifier: Modifier) {
    with(view) {
        val inspector = LocalDesktopInspector.current
        BoxWithConstraints(modifier) {
            val reading = selection.reading(rows.firstOrNull { it.id == selection.id }) { last, next ->
                last.startedAt == next.startedAt &&
                    last.started == next.started &&
                    last.destination == next.destination &&
                    last.host.equals(next.host, ignoreCase = true) &&
                    last.process == next.process
            }
            val selected = reading?.row
            val site = selected?.siteObservation()
            val openSite = if (site != null && onCheckSite != null) ({ onCheckSite(site) }) else null
            if (reading != null && inspector != null) {
                BindDesktopInspector(view::closeDetails, journalModeFocus) { area, dismissal ->
                    JournalDetails(reading.row, reading.frozen, area, dismissal.selection, openSite, rows, { showRelated(it) })
                }
            } else if (reading != null && maxWidth < 680.dp) {
                JournalDetails(reading.row, reading.frozen, Modifier.fillMaxWidth(), view::closeDetails, openSite, rows) {
                    showRelated(it)
                }
                return@BoxWithConstraints
            }
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                RequestRows(requests, selected, Modifier.weight(1f).fillMaxHeight().testTag("journal_list"))
                if (inspector == null && reading != null) {
                    JournalDetails(
                        reading.row,
                        reading.frozen,
                        Modifier.width(320.dp),
                        view::closeDetails,
                        openSite,
                        rows,
                        { showRelated(it) }
                    )
                }
            }
        }
    }
}

@Composable
private fun JournalFrame.RequestRows(requests: FilteredRequests, selected: LiveConnection?, modifier: Modifier) {
    val inspector = LocalDesktopInspector.current
    val visible = requests.visible
    val labels = requests.labels
    val moment = deck.moment
    with(view) {
        LazyColumn(modifier, state = listState, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            related?.let { active ->
                item(key = "related") {
                    JournalRelationBar(active, visible.size) { related = null }
                }
            }
            if (moment != null) {
                item(key = "journal_moment") {
                    JournalFocus(moment) { deck.focus(null) }
                }
            }
            if (visible.isEmpty()) item { EmptyResults() }
            items(visible, key = { it.id }) { row ->
                val process = labels[row.id] ?: WindowsProcessIdentity.cached(row.process)
                val chosen = selected == row
                Surface(
                    color = if (chosen) desktopColors.secondaryContainer else panel, shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().inspectorOrigin().clickable {
                        if (chosen) closeDetails() else selection.open(row.id, row)
                        if (!chosen) inspector?.open?.invoke()
                    }
                ) {
                    JournalRow(row, process)
                }
            }
        }
    }
}

@Composable
private fun JournalFrame.EmptyResults() {
    val moment = deck.moment
    with(view) {
        Text(
            when {
                related != null -> JournalWords.NOTHING_FOUND
                moment != null ->
                    "В выборке нет записей с началом рядом с этим моментом. " +
                        "В журнале сохраняется до 500 соединений."
                rows.isEmpty() && tunnel.status != TunnelStatus.RUNNING -> JournalWords.NEED_VPN
                rows.isEmpty() -> JournalWords.EMPTY
                else -> JournalWords.NOTHING_FOUND
            },
            color = muted, modifier = Modifier.padding(12.dp)
        )
        if (query.isNotEmpty() || kind != JournalKind.ALL || moment != null || related != null) {
            InstrumentAuxKey({
                query = ""
                related = null
                kind = JournalKind.ALL
                deck.focus(null)
            }, Modifier.testTag("journal_restore_all")) { Text("Показать все") }
        } else if (rows.isEmpty()) {
            val demo = remember { ConnectionTape.demonstration() }
            TapeKey(demo, { deck.open(demo) })
        }
    }
}

@Composable
private fun JournalRow(row: LiveConnection, process: ProcessIdentity) {
    Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        process.icon?.let { icon ->
            Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(10.dp))
        }
        val route = journalRoute(row)
        val tail = when {
            row.observationEnded && row.download == 0L -> JournalWords.STATE_UNOBSERVED
            journalSilent(row) -> JournalWords.NO_REPLY
            else -> row.rule.takeIf { it.isNotBlank() }?.let(JournalWords::ruleLabeled)
        }
        JournalRequestLabel(
            process.label.ifBlank { JournalWords.SYSTEM }, row.host.ifBlank { row.destination }, tail,
            row.observedExit.takeIf { route == JournalRoute.VPN }, Modifier.weight(1f),
        ) { JournalBadge(route) }
    }
}

@Composable
private fun JournalBadge(route: JournalRoute) {
    val (label, tone) = when (route) {
        // The phone's colours: VPN blue, direct amber (green means «works» elsewhere), block red.
        JournalRoute.VPN -> JournalWords.BADGE_VPN to blue
        JournalRoute.DIRECT -> JournalWords.BADGE_DIRECT to desktopColors.tertiary
        JournalRoute.BLOCK -> JournalWords.BADGE_BLOCK to desktopColors.error
        JournalRoute.UNKNOWN -> JournalWords.BADGE_UNKNOWN to muted
    }
    Text(
        label, color = tone, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(tone.copy(alpha = .14f)).padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

/** Audit J8: details in a side panel, the same words as the phone's bottom sheet. */
@Composable
private fun JournalDetails(
    row: LiveConnection,
    frozen: Boolean,
    modifier: Modifier,
    onClose: (() -> Unit)?,
    onCheckSite: (() -> Unit)?,
    rows: List<LiveConnection>,
    showRelated: (JournalRelation) -> Unit
) = key(row.id, row.startedAt) {
    val process by key(row.process) {
        produceState(WindowsProcessIdentity.cached(row.process), row.process) {
            value = withContext(Dispatchers.IO) {
                WindowsProcessIdentity.resolve(row.process)
            }
        }
    }
    Panel(modifier.fillMaxHeight().testTag("journal_details")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                process.label.ifBlank { JournalWords.SYSTEM }, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            if (onClose != null) InstrumentAuxKey(onClick = onClose) { Text("Закрыть") }
        }
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            JournalReadingStamp(row.startedAt, frozen)
            JournalDetail(JournalWords.WHERE, row.destination)
            if (row.host.isNotBlank() &&
                !row.host.equals(
                    RequestEndpoint.fromCore(row.destination).host, true
                )
            ) {
                JournalDetail(JournalWords.SITE, row.host)
            }
            if (onCheckSite != null) SiteCheckKey(onCheckSite, Modifier.fillMaxWidth())
            RelatedRequestsKey(row, rows, ::relatedFields) { filter ->
                onClose?.invoke()
                showRelated(filter)
            }
            RequestFacts(row, process)
        }
    }
}

@Composable
private fun RequestFacts(row: LiveConnection, process: ProcessIdentity) {
    JournalDetail(
        JournalWords.HOW,
        when (journalRoute(row)) {
            JournalRoute.VPN -> JournalWords.viaExit(row.observedExit)
            JournalRoute.DIRECT -> JournalWords.VIA_DIRECT
            JournalRoute.BLOCK -> JournalWords.BADGE_BLOCK
            JournalRoute.UNKNOWN -> JournalWords.UNKNOWN_ROUTE
        }
    )
    JournalDetail(JournalWords.RULE, row.rule.takeIf { it.isNotBlank() }?.let(JournalWords::kernel) ?: JournalWords.RULE_UNKNOWN)
    JournalDetail(
        JournalWords.STATE,
        when {
            row.observationEnded -> JournalWords.STATE_UNOBSERVED
            row.active -> JournalWords.STATE_OPEN
            journalSilent(row) -> JournalWords.STATE_SILENT
            else -> JournalWords.STATE_DONE
        }
    )
    JournalDetail(JournalWords.BYTES, "↑ ${bytesText(row.upload)} · ↓ ${bytesText(row.download)}")
    if (row.network.isNotBlank()) JournalDetail(JournalWords.KIND, row.network.uppercase())
    if (row.chains.isNotEmpty()) JournalDetail(JournalWords.CHAIN, row.chains.joinToString(" → ", transform = JournalWords::kernel))
    process.parent?.let { JournalDetail("Запущено из", it) }
    if (row.process.isNotBlank()) JournalDetail("Путь", row.process)
    Text(JournalWords.ENCRYPTED, color = muted, fontSize = 12.sp)
}

@Composable
private fun JournalDetail(label: String, value: String) {
    Column {
        Text(label, color = muted, fontSize = 12.sp)
        SelectionContainer { Text(value, fontSize = 14.sp) }
    }
}

/** The same units as the phone (shared TrafficUnits). */
internal fun bytesText(value: Long): String = TrafficUnits.bytes(value)
