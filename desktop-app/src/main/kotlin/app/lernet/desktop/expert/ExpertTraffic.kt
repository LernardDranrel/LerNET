@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.lernet.desktop.expert

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.desktop.ProcessMark
import app.lernet.engine.policy.ExpertFlowPath
import app.lernet.engine.site.TrafficEntry
import app.lernet.engine.text.ExpertWords
import app.lernet.engine.text.FlowStatus
import app.lernet.ui.controls.EmptySignalPanel
import app.lernet.ui.controls.FlowTransferKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.TrafficSummary
import app.lernet.ui.controls.TrafficSummaryKey
import app.lernet.ui.controls.recordedEndpoint
import app.lernet.ui.controls.rememberFlowClock
import app.lernet.ui.controls.rememberTrafficSummary
import kotlinx.coroutines.launch

@Composable
internal fun ExpertLiveStreams(
    state: ExpertUiState,
    modifier: Modifier,
    simulate: (ExpertConnection) -> Unit,
    showPath: (ExpertConnection) -> Unit,
    openPreview: (() -> Unit)? = null,
) {
    val filters = rememberFlowFilters()
    var selected by remember(state.historyChange, state.nativeTunnel) { mutableStateOf<ExpertConnection?>(null) }
    var openTransfers by remember { mutableStateOf(false) }
    val summary = rememberTrafficSummary<ExpertConnection>(
        state.historyChange, { it.copy(inspection = null) },
    ) {
        openTransfers = false
        selected = it
    }
    if (selected == null && state.connections.isEmpty() && !filters.applied) {
        Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            EmptySignalPanel(
                "Соединений пока нет",
                EMPTY_OVERVIEW_HINT,
                action = "Проверить путь на примере", onAction = openPreview
            )
        }
        return
    }
    val now = rememberFlowClock(state.connections.any { it.active == true }, state.connections)
    val sampler = remember(state.tunnelIdentity) { FlowRateSampler() }
    val rates = remember(state.connections, sampler) { sampler.update(state.connections) }
    val all = filters.visible(state.connections, now)
    val active = all.filter { it.active == true }
    val fresh = active.filter { FlowStatus.fresh(it.observedAtMs, now) }
    val rateLabel = ExpertWords.selectedRate(
        active.size, fresh.size,
        fresh.mapNotNull { freshFlowRate(it, rates[it.id], now) }, state.connectionHistoryTruncated
    )
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        filters.Search(state, all, summary)
        filters.Choices(all.isEmpty())
        Rate(state, rateLabel)
        TrafficColumn("Соединения", all, rates, state, now, Modifier.weight(1f, fill = false).fillMaxWidth()) { row, data ->
            openTransfers = data
            selected = row.copy(inspection = null)
        }
    }
    selected?.let { captured ->
        val current = state.connections.firstOrNull { it.id == captured.id && it.identity == captured.identity }
            ?: captured.copy(active = captured.active.takeIf { it == false })
        ExpertConnectionDetails(current, state, { selected = null }, {
            selected = null
            simulate(current.copy(inspection = null))
        }, {
            selected = null
            showPath(current.copy(inspection = null))
        }, openTransfers)
    }
}

@Composable
private fun FlowFilters.Search(state: ExpertUiState, all: List<ExpertConnection>, summary: TrafficSummary<ExpertConnection>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        InstrumentSearch(
            query, { query = it }, ExpertWords.ACTIVITY_SEARCH, Modifier.weight(1f),
            inputModifier = Modifier.testTag("flow_search")
        )
        TrafficSummaryKey(summary, all, { row ->
            val label = row.exitId?.let { id -> state.exits.firstOrNull { it.id == id }?.name }
                ?: row.path?.title ?: row.decision
            TrafficEntry(
                row.id, row.application,
                row.domain?.takeIf { it.isNotBlank() }
                    ?: row.destinationIp ?: row.destination,
                label, row.uploadedBytes, row.downloadedBytes,
                row.active, row.startedAtMs, row.policyRevision, failed = FlowStatus.failed(row.state, row.errorReason),
                blocked = row.path == ExpertFlowPath.BLOCK, countersKnown = row.countersKnown
            )
        }, partial = state.connectionHistoryTruncated)
    }
}

@Composable
private fun Rate(state: ExpertUiState, rateLabel: String) {
    Text(
        buildString {
            append(rateLabel)
            if (state.connectionHistoryTruncated) {
                append(" · показаны последние ${state.connectionHistoryLimit}, вытеснено ${state.connectionDroppedCount}")
            }
        },
        modifier = Modifier.testTag("flow_rate"),
        color = if (state.connectionHistoryTruncated || rateLabel == ExpertWords.RATE_STALE) {
            ExpertColors.amber
        } else {
            ExpertColors.muted
        },
        fontSize = 12.sp,
    )
}

@Composable
private fun TrafficColumn(
    title: String,
    flows: List<ExpertConnection>,
    rates: Map<String, FlowRate>,
    state: ExpertUiState,
    now: Long,
    modifier: Modifier,
    select: (ExpertConnection, Boolean) -> Unit,
) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var live by rememberSaveable(state.tunnelIdentity, title) { mutableStateOf(true) }
    val scrollable by remember(list) { derivedStateOf { list.canScrollBackward || list.canScrollForward } }
    LaunchedEffect(list.interactionSource) {
        list.interactionSource.interactions.collect { if (it is DragInteraction.Start && scrollable) live = false }
    }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress && (list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0) }
            .collect { moved -> if (moved) live = false }
    }
    LaunchedEffect(live, flows.firstOrNull()?.id) {
        if (live) list.scrollToItem(0)
    }
    Surface(modifier, color = ExpertColors.panel, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, ExpertColors.border)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FollowControl(title, flows.size, live) {
                if (live) {
                    live = false
                } else {
                    scope.launch {
                        list.scrollToItem(0)
                        live = true
                    }
                }
            }
            HorizontalDivider(color = ExpertColors.border)
            Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                LazyColumn(
                    Modifier.fillMaxWidth().padding(end = if (scrollable) 14.dp else 0.dp).testTag("flow_list"), state = list,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (flows.isEmpty()) {
                        item {
                            Text(
                                when {
                                    state.connections.isEmpty() -> ExpertWords.ACTIVITY_EMPTY
                                    else -> ExpertWords.ACTIVITY_NO_MATCH
                                },
                                color = ExpertColors.muted, fontSize = 13.sp
                            )
                        }
                    }
                    items(flows, key = { it.id }) { flow ->
                        TrafficRow(flow, freshFlowRate(flow, rates[flow.id], now), now) { select(flow, it) }
                    }
                }
                if (scrollable) {
                    Box(Modifier.matchParentSize()) {
                        VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                    }
                }
            }
            Text(
                if (live) ExpertWords.FOLLOW_ON else ExpertWords.FOLLOW_OFF,
                color = ExpertColors.muted, fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun FollowControl(title: String, count: Int, live: Boolean, toggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("$title · $count", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        InstrumentChoice(live, toggle, modifier = Modifier.testTag("flow_follow"), label = {
            Text(
                if (live) ExpertWords.FOLLOW_ON_CHIP else ExpertWords.FOLLOW_OFF_CHIP
            )
        })
    }
}

@Composable
private fun TrafficRow(flow: ExpertConnection, rate: FlowRate?, now: Long, onClick: (Boolean) -> Unit) {
    val status = FlowStatus.read(flow.active, flow.state, flow.errorReason, flow.observedAtMs, now)
    Column(
        Modifier.fillMaxWidth().testTag("flow_record").clickable(
            role = Role.Button, onClickLabel = "Сведения о соединении"
        ) { onClick(false) }.padding(vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProcessMark(flow.processPath, flow.application, 28.dp)
            Text(
                flow.application, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Medium, fontSize = 14.sp
            )
            Text(
                status.title,
                color = when (status) {
                    FlowStatus.ACTIVE -> ExpertColors.green
                    FlowStatus.FAILED -> ExpertColors.red
                    FlowStatus.STALE, FlowStatus.PENDING -> ExpertColors.amber
                    else -> ExpertColors.muted
                },
                fontSize = 12.sp
            )
        }
        Text(
            recordedEndpoint(flow.destination, flow.destinationPort),
            maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp
        )
        Text(
            "${flow.network ?: flow.protocol.ifBlank { "Транспорт неизвестен" }} · ${flowDuration(flow, now)} · ${flow.decision}",
            color = ExpertColors.muted, fontSize = 12.sp
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    ExpertWords.volume(flow.uploadedBytes, flow.downloadedBytes, flow.countersKnown),
                    color = ExpertColors.muted, fontSize = 12.sp
                )
                if (rate != null) {
                    Text(
                        ExpertWords.eventsRate(rate.upload, rate.download),
                        color = ExpertColors.muted, fontSize = 12.sp
                    )
                }
            }
            FlowTransferKey(flow.inspection) { onClick(true) }
        }
        flow.errorReason?.let { Text(flowErrorMeaning(it), color = ExpertColors.red, fontSize = 12.sp, maxLines = 2) }
    }
}
