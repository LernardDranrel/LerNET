package app.lernet.ui.expert

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.transfer.TransferBundle
import app.lernet.engine.policy.ExpertConnectionObservation
import app.lernet.engine.policy.ExpertFlowPath
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.FlowCounters
import app.lernet.engine.policy.FlowTrafficRate
import app.lernet.engine.policy.FlowTrafficSampler
import app.lernet.engine.site.TrafficEntry
import app.lernet.engine.text.ExpertWords
import app.lernet.engine.text.FlowStatus
import app.lernet.ui.components.PanelCard
import app.lernet.ui.controls.EmptySignalPanel
import app.lernet.ui.controls.FlowDetailTabs
import app.lernet.ui.controls.FlowDetailsLimit
import app.lernet.ui.controls.FlowInspectionPanel
import app.lernet.ui.controls.FlowTransferKey
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.InstrumentShapes
import app.lernet.ui.controls.TrafficSummaryKey
import app.lernet.ui.controls.recordedEndpoint
import app.lernet.ui.controls.rememberDialogDecision
import app.lernet.ui.controls.rememberFlowClock
import app.lernet.ui.controls.rememberTrafficSummary
import app.lernet.ui.routes.InstalledApplicationIcon
import kotlinx.coroutines.launch

/** m6: one feed with one filter, the same chips as on Windows. */
internal enum class ExpertActivityFilter(val label: Int) {
    ALL(R.string.expert_activity_all),
    ACTIVE(R.string.expert_activity_active),
    LONG(R.string.expert_activity_long),
    CLOSED(R.string.expert_activity_closed),
    FAILED(R.string.expert_activity_failed),
}

internal fun filterExpertConnections(
    connections: List<ExpertConnectionObservation>,
    query: String,
    filter: ExpertActivityFilter,
    nowMs: Long = System.currentTimeMillis(),
): List<ExpertConnectionObservation> = connections.filter { connection ->
    val stateMatches = when (filter) {
        ExpertActivityFilter.ALL -> true
        ExpertActivityFilter.ACTIVE -> connection.active == true
        ExpertActivityFilter.LONG -> isLongLivedConnection(connection, nowMs)
        ExpertActivityFilter.CLOSED -> connection.active == false
        ExpertActivityFilter.FAILED -> FlowStatus.failed(connection.state, connection.errorReason)
    }
    val search = query.trim()
    stateMatches &&
        (
            search.isEmpty() ||
                (
                    listOfNotNull(
                        connection.application, connection.destination, connection.domain, connection.destinationIp,
                        connection.sourceIp, connection.destinationPort?.toString(), connection.sourcePort?.toString(),
                        connection.network, connection.sniffedProtocol, connection.processName, connection.protocol,
                        recordedEndpoint(connection.destination, connection.destinationPort)
                    ) + connection.packageNames
                    )
                    .any { it.contains(search, ignoreCase = true) }
            )
}

internal fun isLongLivedConnection(connection: ExpertConnectionObservation, nowMs: Long): Boolean =
    FlowStatus.longLived(connection.startedAtMs, connection.active, connection.observedAtMs, nowMs)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExpertActivity(
    runtime: ExpertRuntimeState,
    bundle: TransferBundle,
    onSimulate: (ExpertConnectionObservation, Boolean) -> Unit = { _, _ -> },
    onClear: () -> Unit = {},
    openPreview: (() -> Unit)? = null,
) {
    var query by remember { mutableStateOf("") }
    var clear by remember(runtime.tun) { mutableStateOf(false) }
    var protectedOnly by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(ExpertActivityFilter.ALL) }
    var detail by remember(runtime.historyChange, runtime.tun) { mutableStateOf<ExpertConnectionObservation?>(null) }
    var openTransfers by remember { mutableStateOf(false) }
    val summary = rememberTrafficSummary<ExpertConnectionObservation>(
        runtime.historyChange, { it.copy(inspection = null) },
    ) {
        openTransfers = false
        detail = it
    }
    val now = rememberFlowClock(runtime.connections.any { it.active == true }, runtime.connections)
    val clockForFilter = if (filter == ExpertActivityFilter.LONG) now else 0L
    val connections = remember(runtime.connections, runtime.policyHistory, query, filter, protectedOnly, clockForFilter) {
        filterExpertConnections(runtime.connections, query, filter, clockForFilter)
            .let { if (protectedOnly) it.filter(runtime::protectedRule) else it }
            .sortedWith(
                compareByDescending<ExpertConnectionObservation> { it.startedAtMs ?: 0L }
                    .thenByDescending { it.id.toLongOrNull() ?: 0L }
            )
    }
    val sampler = remember(runtime.tun) { FlowTrafficSampler() }
    val current = remember(runtime.tun, runtime.connections) {
        runtime.connections.filter { runtime.tun != null && it.identity == runtime.tun }
    }
    val rates = remember(runtime.connections, runtime.tun) {
        sampler.update(
            current.filter { it.active == true && it.countersKnown }
                .map { FlowCounters(it.id, it.startedAtMs, it.observedAtMs, it.uploadedBytes, it.downloadedBytes) }
        )
    }
    val active = connections.filter { it.active == true }
    val fresh = active.filter { runtime.tun != null && it.identity == runtime.tun && FlowStatus.fresh(it.observedAtMs, now) }
    val rateLabel = ExpertWords.selectedRate(
        active.size, fresh.size,
        fresh.mapNotNull { rates[it.id] }, runtime.connectionHistoryTruncated
    )
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val panelHeight = (maxHeight * .85f).coerceIn(200.dp, 760.dp)
        LazyColumn(
            Modifier.fillMaxSize().testTag("flow_feed"), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (runtime.connections.isEmpty() && query.isEmpty() && filter == ExpertActivityFilter.ALL && !protectedOnly) {
                item {
                    EmptySignalPanel(
                        "Соединений пока нет",
                        stringResource(R.string.expert_activity_empty), action = "Проверить путь на примере", onAction = openPreview
                    )
                }
                return@LazyColumn
            }
            item {
                Row(
                    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    InstrumentSearch(
                        query, { query = it }, stringResource(R.string.expert_activity_search),
                        Modifier.weight(1f), wellHeight = 46.dp, inputModifier = Modifier.testTag("flow_search")
                    )
                    TrafficSummaryKey(summary, connections, { row ->
                        val label = row.exit?.let { key ->
                            val policy = runtime.recordedPolicy(row)
                            exitTitle(key, bundle, policy)
                        } ?: row.path?.title ?: row.decision
                        TrafficEntry(
                            row.id, row.application ?: row.processName.orEmpty(),
                            row.domain?.takeIf { it.isNotBlank() } ?: row.destinationIp ?: row.destination, label,
                            row.uploadedBytes, row.downloadedBytes, row.active, row.startedAtMs, row.policyRevision,
                            failed = FlowStatus.failed(row.state, row.errorReason),
                            blocked = row.path == ExpertFlowPath.BLOCK, countersKnown = row.countersKnown
                        )
                    }, partial = runtime.connectionHistoryTruncated)
                }
            }
            item {
                FlowRow(
                    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    ExpertActivityFilter.entries.forEach { option ->
                        InstrumentChoice(
                            filter == option, { filter = option }, label = { Text(stringResource(option.label)) },
                            modifier = Modifier.testTag("flow_filter_${option.name}")
                        )
                    }
                    InstrumentChoice(
                        protectedOnly, { protectedOnly = !protectedOnly }, label = { Text("С защитой") },
                        modifier = Modifier.testTag("flow_protected")
                    )
                }
            }
            if (connections.isEmpty() && (query.isNotEmpty() || filter != ExpertActivityFilter.ALL || protectedOnly)) {
                item {
                    InstrumentAuxKey(
                        {
                            query = ""
                            filter = ExpertActivityFilter.ALL
                            protectedOnly = false
                        },
                        Modifier.fillMaxWidth()
                    ) { Text("Сбросить фильтры") }
                }
            }
            if (runtime.connectionHistoryTruncated) {
                item {
                    Text(
                        stringResource(R.string.expert_history_partial, runtime.connectionDroppedCount),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary
                    )
                }
            }
            if (connections.isNotEmpty()) {
                item(key = "measured") {
                    Text(
                        rateLabel, Modifier.testTag("flow_rate"), style = MaterialTheme.typography.bodySmall,
                        color = if (rateLabel == ExpertWords.RATE_STALE) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
            item(key = "traffic") {
                ActivityTrafficPanel(
                    stringResource(R.string.expert_events_title), connections,
                    Modifier.fillMaxWidth().heightIn(max = panelHeight),
                    runtime.tun, anyRecorded = runtime.connections.isNotEmpty()
                ) { connection ->
                    ActivityTrafficRow(connection, runtime, rates, now) { data ->
                        openTransfers = data
                        detail = connection.copy(inspection = null)
                    }
                }
            }
            item {
                runtime.historyClearIssue?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.expert_history_limit, runtime.connectionHistoryLimit),
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)
                    )
                    InstrumentAuxKey(
                        { clear = true }, Modifier.testTag("flow_clear"),
                        enabled = !runtime.historyClearing &&
                            runtime.connections.any {
                                runtime.tun == null || it.active == false || it.identity != runtime.tun
                            }
                    ) {
                        Text(if (runtime.historyClearing) "Очищаем…" else stringResource(R.string.expert_history_clear))
                    }
                }
            }
        }
    }
    if (clear) {
        val decision = rememberDialogDecision()
        val cancel = decision.once { clear = false }
        InstrumentDialog(
            cancel, title = { Text("Очистить завершённую историю?") },
            scroll = rememberScrollState(), text = {
                Text(
                    ExpertWords.CLEAR_HISTORY_NOTICE
                )
            }, confirmButton = {
                InstrumentAuxKey(
                    decision.once {
                        clear = false
                        onClear()
                    },
                    Modifier.testTag("flow_clear_confirm")
                ) { Text("Очистить") }
            }, dismissButton = {
                InstrumentAuxKey(cancel, Modifier.testTag("flow_clear_cancel")) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
    detail?.let { selected ->
        ConnectionDialog(selected, runtime, bundle, openTransfers, { detail = null }, onSimulate)
    }
}

@Composable
internal fun ConnectionDialog(
    selected: ExpertConnectionObservation,
    runtime: ExpertRuntimeState,
    bundle: TransferBundle,
    openTransfers: Boolean,
    dismiss: () -> Unit,
    onSimulate: ((ExpertConnectionObservation, Boolean) -> Unit)?,
) {
    val connection = runtime.connections.firstOrNull { it.id == selected.id && it.identity == selected.identity }
        ?: selected.copy(active = selected.active.takeIf { it == false })
    InstrumentDialog(
        onDismissRequest = dismiss, title = { Text(stringResource(R.string.expert_flow_details)) },
        scroll = rememberScrollState(), viewport = Modifier.heightIn(max = 460.dp),
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ExpertConnectionDetails(connection, runtime, bundle, openTransfers)
                if (onSimulate != null) {
                    InstrumentAuxKey({
                        dismiss()
                        onSimulate(connection.copy(inspection = null), false)
                    }) { Text(stringResource(R.string.expert_flow_simulate)) }
                    InstrumentAuxKey({
                        dismiss()
                        onSimulate(connection.copy(inspection = null), true)
                    }) { Text(stringResource(R.string.expert_flow_path)) }
                }
            }
        }, confirmButton = { InstrumentAuxKey(dismiss) { Text(stringResource(R.string.expert_close)) } }
    )
}

@Composable
internal fun ExpertConnectionDetails(
    connection: ExpertConnectionObservation,
    runtime: ExpertRuntimeState,
    bundle: TransferBundle,
    openTransfers: Boolean = false
) {
    var content by rememberSaveable(connection.identity, connection.id) { mutableStateOf(openTransfers) }
    val now = rememberFlowClock(connection.active == true, connection.observedAtMs)
    val status = FlowStatus.read(connection.active, connection.state, connection.errorReason, connection.observedAtMs, now)
    FlowDetailTabs(content) { content = it }
    if (connection.detailsLimited) FlowDetailsLimit()
    if (content) {
        key(connection.identity, connection.id) {
            FlowInspectionPanel(
                connection.inspection, connection.network,
                connection.sniffedProtocol, connection.active, FlowStatus.fresh(connection.observedAtMs, now), connection.detailsLimited
            )
        }
        return
    }
    val unknown = stringResource(R.string.expert_value_unknown)
    val policy = runtime.recordedPolicy(connection)
    Text(connection.application ?: stringResource(R.string.expert_unknown_app))
    Text("${connectionStateTitle(status)} · ${connection.decision}")
    connection.errorReason?.let { Text(flowErrorTitle(it), color = MaterialTheme.colorScheme.error) }
    connection.errorStage?.let {
        Text(
            stringResource(
                when (it) {
                    "dns" -> R.string.expert_stage_dns
                    "route" -> R.string.expert_stage_route
                    "dial" -> R.string.expert_stage_dial
                    "transfer" -> R.string.expert_stage_transfer
                    else -> R.string.expert_stage_connection
                }
            ),
            style = MaterialTheme.typography.bodySmall
        )
    }
    Text(stringResource(R.string.expert_flow_source, endpointTitle(connection.sourceIp, connection.sourcePort, unknown)))
    Text(stringResource(R.string.expert_flow_destination, endpointTitle(connection.destinationIp, connection.destinationPort, unknown)))
    Text(connection.destination)
    Text(stringResource(R.string.expert_flow_domain, connection.domain ?: unknown))
    Text(stringResource(R.string.expert_flow_transport, connection.network ?: unknown, connection.sniffedProtocol ?: unknown))
    connection.closeReason?.let {
        val resource = when (it) {
            "finished" -> R.string.expert_close_finished
            "idle_timeout" -> R.string.expert_close_idle_timeout
            "reset" -> R.string.expert_close_reset
            else -> null
        }
        Text(resource?.let { id -> stringResource(id) } ?: it, style = MaterialTheme.typography.bodySmall)
    }
    Text(stringResource(R.string.expert_connection_started, observationTimeTitle(connection.startedAtMs)))
    Text(stringResource(R.string.expert_flow_observed, observationTimeTitle(connection.observedAtMs)))
    Text(stringResource(R.string.expert_flow_updated, observationTimeTitle(connection.lastUpdateAtMs)))
    if (connection.active != true || connection.closedAtMs != null) {
        Text(stringResource(R.string.expert_flow_closed, observationTimeTitle(connection.closedAtMs)))
    }
    Text(ExpertWords.volume(connection.uploadedBytes, connection.downloadedBytes, connection.countersKnown))
    Text(stringResource(R.string.expert_observation_revision, connection.policyRevision?.toString() ?: unknown))
    connection.exit?.let { Text(stringResource(R.string.expert_connection_exit, exitTitle(it, bundle, policy))) }
    if (policy == null) ExpertHint(R.string.expert_simulation_historical_limit)
    if (runtime.protectedRule(connection)) Text("На этом пути действует защищённое правило.")
    val names = remember(policy) {
        policy?.let { (listOf(it.device) + it.trees).flatMap { tree -> tree.nodes }.associateBy { it.id } }.orEmpty()
    }
    connection.nodeIds.forEach { id -> Text(names[id]?.title?.ifBlank { stringResource(R.string.expert_rule_unnamed) } ?: id) }
}

internal fun endpointTitle(ip: String?, port: Int?, unknown: String): String {
    val host = ip?.let { if (':' in it && !it.startsWith('[')) "[$it]" else it } ?: unknown
    return "$host:${port?.toString() ?: unknown}"
}

@Composable
private fun flowErrorTitle(code: String): String {
    val resource = when (code) {
        "timeout" -> R.string.expert_error_timeout
        "name_not_found" -> R.string.expert_error_name_not_found
        "resolution_failed" -> R.string.expert_error_resolution
        "network_error" -> R.string.expert_error_network
        "system_route_unavailable" -> R.string.expert_error_route_unavailable
        "system_route_ipv4_unavailable" -> R.string.expert_error_route_ipv4
        "system_route_ipv6_unavailable" -> R.string.expert_error_route_ipv6
        "system_route_manager_unavailable" -> R.string.expert_error_route_manager
        "system_route_snapshot_failed" -> R.string.expert_error_route_snapshot
        "system_route_bind_failed" -> R.string.expert_error_route_bind
        "ingress_not_ready" -> R.string.expert_error_ingress_not_ready
        "ingress_ready_timeout" -> R.string.expert_error_ingress_timeout
        "system_route_destination_invalid" -> R.string.expert_error_route_destination
        "system_route_changed" -> R.string.expert_error_route_changed
        "interface_binding_invalid" -> R.string.expert_error_binding_invalid
        "interface_binding_unavailable" -> R.string.expert_error_binding_unavailable
        "interface_binding_identity_changed" -> R.string.expert_error_binding_changed
        "interface_binding_owned_ingress" -> R.string.expert_error_binding_loop
        else -> null
    }
    return resource?.let { stringResource(it) + " ($code)" } ?: stringResource(R.string.expert_error_unknown, code)
}

@Composable
private fun ActivityTrafficRow(
    connection: ExpertConnectionObservation,
    runtime: ExpertRuntimeState,
    rates: Map<String, FlowTrafficRate>,
    now: Long,
    onDetails: (Boolean) -> Unit,
) {
    val details = stringResource(R.string.expert_flow_details)
    val status = FlowStatus.read(connection.active, connection.state, connection.errorReason, connection.observedAtMs, now)
    PanelCard(
        Modifier.testTag("flow_record").clip(InstrumentShapes.medium).clickable(
            role = Role.Button,
            onClickLabel = details,
            onClick = { onDetails(false) }
        )
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InstalledApplicationIcon(connection.packageNames.singleOrNull())
            Text(
                connection.application ?: stringResource(R.string.expert_unknown_app),
                modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
            )
            Text("›", style = MaterialTheme.typography.titleMedium, modifier = Modifier.clearAndSetSemantics {})
        }
        Text(
            recordedEndpoint(connection.destination, connection.destinationPort),
            maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium
        )
        Text(
            "${connection.network ?: stringResource(R.string.expert_value_unknown)} · " +
                "${connectionStateTitle(status)} · ${connection.decision}",
            color = when (status) {
                FlowStatus.FAILED -> MaterialTheme.colorScheme.error
                FlowStatus.STALE, FlowStatus.PENDING -> MaterialTheme.colorScheme.tertiary
                else -> Color.Unspecified
            },
            style = MaterialTheme.typography.bodySmall
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    ExpertWords.volume(
                        connection.uploadedBytes,
                        connection.downloadedBytes,
                        connection.countersKnown
                    ),
                    style = MaterialTheme.typography.labelSmall
                )
                rates[connection.id]?.takeIf {
                    connection.active == true &&
                        FlowStatus.fresh(connection.observedAtMs, now) &&
                        connection.identity == runtime.tun
                }?.let {
                    Text(ExpertWords.eventsRate(it.upload, it.download), style = MaterialTheme.typography.labelSmall)
                }
                val elapsed = FlowStatus.elapsedMs(
                    connection.startedAtMs, connection.active, connection.observedAtMs, connection.closedAtMs, now
                )
                Text(
                    if (elapsed == null) {
                        stringResource(R.string.expert_flow_unknown_duration)
                    } else {
                        stringResource(R.string.expert_flow_duration, elapsed / 1_000)
                    },
                    style = MaterialTheme.typography.labelSmall
                )
            }
            FlowTransferKey(connection.inspection) { onDetails(true) }
        }
    }
}

@Composable
private fun ActivityTrafficPanel(
    title: String,
    flows: List<ExpertConnectionObservation>,
    modifier: Modifier,
    identity: Any?,
    anyRecorded: Boolean = flows.isNotEmpty(),
    row: @Composable (ExpertConnectionObservation) -> Unit,
) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var live by rememberSaveable(identity) { mutableStateOf(true) }
    val scrollable by remember(list) { derivedStateOf { list.canScrollBackward || list.canScrollForward } }
    LaunchedEffect(list.interactionSource) {
        list.interactionSource.interactions.collect { if (it is DragInteraction.Start && scrollable) live = false }
    }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress && (list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0) }
            .collect { moved -> if (moved) live = false }
    }
    LaunchedEffect(live, flows.firstOrNull()?.id) { if (live) list.scrollToItem(0) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("$title · ${flows.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            InstrumentChoice(live, {
                if (live) {
                    live = false
                } else {
                    scope.launch {
                        list.scrollToItem(0)
                        live = true
                    }
                }
            }, modifier = Modifier.testTag("flow_follow"), label = {
                Text(
                    if (live) ExpertWords.FOLLOW_ON_CHIP else ExpertWords.FOLLOW_OFF_CHIP
                )
            })
        }
        Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
            LazyColumn(
                Modifier.fillMaxWidth().padding(end = if (scrollable) 45.dp else 0.dp).testTag("flow_list"), state = list,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (flows.isEmpty()) {
                    item {
                        Text(
                            if (anyRecorded) {
                                ExpertWords.ACTIVITY_NO_MATCH
                            } else {
                                stringResource(
                                    R.string.expert_activity_empty
                                )
                            }
                        )
                    }
                }
                items(flows, key = { "${it.identity}:${it.id}" }) { row(it) }
            }
            if (scrollable) {
                Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                    ActivityScrollRail(list) { live = false }
                }
            }
        }
        Text(
            if (live) ExpertWords.FOLLOW_ON else ExpertWords.FOLLOW_OFF,
            style = MaterialTheme.typography.labelSmall
        )
    }
}

@Composable
private fun ActivityScrollRail(list: LazyListState, suspendFollow: () -> Unit) {
    val scope = rememberCoroutineScope()
    val color = MaterialTheme.colorScheme.primary
    fun jump(index: Int): Boolean {
        val count = list.layoutInfo.totalItemsCount
        if (count < 1) return false
        suspendFollow()
        scope.launch { list.scrollToItem(index.coerceIn(0, count - 1)) }
        return true
    }
    Canvas(
        Modifier.width(48.dp).fillMaxHeight().testTag("flow_scroll_rail").semantics {
            contentDescription = "Прокрутка списка соединений"
            progressBarRangeInfo = ProgressBarRangeInfo(
                list.firstVisibleItemIndex.toFloat(),
                0f..(list.layoutInfo.totalItemsCount - 1).coerceAtLeast(1).toFloat()
            )
            setProgress { target -> target.isFinite() && jump(target.toInt()) }
        }.onPreviewKeyEvent {
            if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val start = list.firstVisibleItemIndex
            val step = (list.layoutInfo.visibleItemsInfo.size - 1).coerceAtLeast(1)
            when (it.key) {
                Key.MoveHome -> jump(0)
                Key.MoveEnd -> jump(list.layoutInfo.totalItemsCount - 1)
                Key.DirectionUp -> jump(start - 1)
                Key.DirectionDown -> jump(start + 1)
                Key.PageUp -> jump(start - step)
                Key.PageDown -> jump(start + step)
                else -> false
            }
        }.focusable().pointerInput(list) {
            detectTapGestures { point ->
                jump((point.y / size.height.coerceAtLeast(1) * (list.layoutInfo.totalItemsCount - 1)).toInt())
            }
        }.pointerInput(list) {
            var target = 0f
            detectVerticalDragGestures(onDragStart = { position ->
                target = position.y
            }, onVerticalDrag = { change, delta ->
                change.consume()
                target = (target + delta).coerceIn(0f, size.height.toFloat())
                jump((target / size.height.coerceAtLeast(1) * (list.layoutInfo.totalItemsCount - 1)).toInt())
            })
        }
    ) {
        val info = list.layoutInfo
        if (info.totalItemsCount > 0) {
            val ratio = (info.visibleItemsInfo.size.toFloat() / info.totalItemsCount).coerceIn(0f, 1f)
            val thumb = (size.height * ratio).coerceAtLeast(36.dp.toPx()).coerceAtMost(size.height)
            val fraction = list.firstVisibleItemIndex.toFloat() / (info.totalItemsCount - info.visibleItemsInfo.size).coerceAtLeast(1)
            drawRoundRect(
                color.copy(alpha = .12f), Offset(size.width / 2 - 2.dp.toPx(), 0f),
                Size(4.dp.toPx(), size.height), CornerRadius(4.dp.toPx())
            )
            drawRoundRect(
                color.copy(alpha = .7f),
                Offset(
                    size.width / 2 - 3.dp.toPx(),
                    (size.height - thumb) * fraction.coerceIn(0f, 1f)
                ),
                Size(6.dp.toPx(), thumb), CornerRadius(4.dp.toPx())
            )
        }
    }
}
