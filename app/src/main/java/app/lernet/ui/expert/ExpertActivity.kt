package app.lernet.ui.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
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
import app.lernet.ui.controls.EmptySignalPanel
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.TrafficSummary
import app.lernet.ui.controls.TrafficSummaryKey
import app.lernet.ui.controls.rememberDialogDecision
import app.lernet.ui.controls.rememberFlowClock
import app.lernet.ui.controls.rememberTrafficSummary

private class FeedCriteria(
    queryState: MutableState<String>,
    filterState: MutableState<ExpertActivityFilter>,
    protectedOnlyState: MutableState<Boolean>,
) {
    var query by queryState
    var filter by filterState
    var protectedOnly by protectedOnlyState

    val active get() = query.isNotEmpty() || filter != ExpertActivityFilter.ALL || protectedOnly

    fun reset() {
        query = ""
        filter = ExpertActivityFilter.ALL
        protectedOnly = false
    }
}

@Composable
private fun rememberFeedCriteria() = FeedCriteria(
    remember { mutableStateOf("") },
    rememberSaveable { mutableStateOf(ExpertActivityFilter.ALL) },
    rememberSaveable { mutableStateOf(false) },
)

private class ActivityRows(
    val connections: List<ExpertConnectionObservation>,
    val rates: Map<String, FlowTrafficRate>,
    val rateLabel: String,
    val now: Long,
)

@Composable
private fun rememberActivityRows(runtime: ExpertRuntimeState, criteria: FeedCriteria): ActivityRows {
    val now = rememberFlowClock(runtime.connections.any { it.active == true }, runtime.connections)
    val clockForFilter = if (criteria.filter == ExpertActivityFilter.LONG) now else 0L
    val connections = remember(
        runtime.connections, runtime.policyHistory, criteria.query, criteria.filter, criteria.protectedOnly, clockForFilter
    ) {
        filterExpertConnections(runtime.connections, criteria.query, criteria.filter, clockForFilter)
            .let { if (criteria.protectedOnly) it.filter(runtime::protectedRule) else it }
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
    return ActivityRows(connections, rates, rateLabel, now)
}

@Composable
internal fun ExpertActivity(
    runtime: ExpertRuntimeState,
    bundle: TransferBundle,
    onSimulate: (ExpertConnectionObservation, Boolean) -> Unit = { _, _ -> },
    onClear: () -> Unit = {},
    openPreview: (() -> Unit)? = null,
) {
    val criteria = rememberFeedCriteria()
    var clear by remember(runtime.tun) { mutableStateOf(false) }
    var detail by remember(runtime.historyChange, runtime.tun) { mutableStateOf<ExpertConnectionObservation?>(null) }
    var openTransfers by remember { mutableStateOf(false) }
    val summary = rememberTrafficSummary<ExpertConnectionObservation>(
        runtime.historyChange, { it.copy(inspection = null) },
    ) {
        openTransfers = false
        detail = it
    }
    val rows = rememberActivityRows(runtime, criteria)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val panelHeight = (maxHeight * .85f).coerceIn(200.dp, 760.dp)
        LazyColumn(
            Modifier.fillMaxSize().testTag("flow_feed"), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (runtime.connections.isEmpty() && !criteria.active) {
                item {
                    EmptySignalPanel(
                        "Соединений пока нет",
                        stringResource(R.string.expert_activity_empty), action = "Проверить путь на примере", onAction = openPreview
                    )
                }
                return@LazyColumn
            }
            item { ActivitySearch(criteria, summary, rows.connections, runtime, bundle) }
            item { ActivityFilters(criteria) }
            if (rows.connections.isEmpty() && criteria.active) {
                item {
                    InstrumentAuxKey(criteria::reset, Modifier.fillMaxWidth()) { Text("Сбросить фильтры") }
                }
            }
            feedStatistics(runtime, rows)
            item(key = "traffic") {
                ActivityTrafficPanel(
                    stringResource(R.string.expert_events_title), rows.connections,
                    Modifier.fillMaxWidth().heightIn(max = panelHeight),
                    runtime.tun, anyRecorded = runtime.connections.isNotEmpty()
                ) { connection ->
                    ActivityTrafficRow(connection, runtime, rows.rates, rows.now) { data ->
                        openTransfers = data
                        detail = connection.copy(inspection = null)
                    }
                }
            }
            item { HistoryActions(runtime) { clear = true } }
        }
    }
    if (clear) ClearHistory({ clear = false }, onClear)
    detail?.let { selected ->
        ConnectionDialog(selected, runtime, bundle, openTransfers, { detail = null }, onSimulate)
    }
}

@Composable
private fun ActivitySearch(
    criteria: FeedCriteria,
    summary: TrafficSummary<ExpertConnectionObservation>,
    connections: List<ExpertConnectionObservation>,
    runtime: ExpertRuntimeState,
    bundle: TransferBundle,
) {
    Row(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        InstrumentSearch(
            criteria.query, { criteria.query = it }, stringResource(R.string.expert_activity_search),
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActivityFilters(criteria: FeedCriteria) {
    FlowRow(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        ExpertActivityFilter.entries.forEach { option ->
            InstrumentChoice(
                criteria.filter == option, { criteria.filter = option }, label = { Text(stringResource(option.label)) },
                modifier = Modifier.testTag("flow_filter_${option.name}")
            )
        }
        InstrumentChoice(
            criteria.protectedOnly, { criteria.protectedOnly = !criteria.protectedOnly }, label = { Text("С защитой") },
            modifier = Modifier.testTag("flow_protected")
        )
    }
}

private fun LazyListScope.feedStatistics(runtime: ExpertRuntimeState, rows: ActivityRows) {
    if (runtime.connectionHistoryTruncated) {
        item {
            Text(
                stringResource(R.string.expert_history_partial, runtime.connectionDroppedCount),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary
            )
        }
    }
    if (rows.connections.isNotEmpty()) {
        item(key = "measured") {
            Text(
                rows.rateLabel, Modifier.testTag("flow_rate"), style = MaterialTheme.typography.bodySmall,
                color = if (rows.rateLabel == ExpertWords.RATE_STALE) {
                    MaterialTheme.colorScheme.tertiary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
    }
}

@Composable
private fun HistoryActions(runtime: ExpertRuntimeState, onClear: () -> Unit) {
    runtime.historyClearIssue?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.expert_history_limit, runtime.connectionHistoryLimit),
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)
        )
        InstrumentAuxKey(
            onClear, Modifier.testTag("flow_clear"),
            enabled = !runtime.historyClearing &&
                runtime.connections.any {
                    runtime.tun == null || it.active == false || it.identity != runtime.tun
                }
        ) {
            Text(if (runtime.historyClearing) "Очищаем…" else stringResource(R.string.expert_history_clear))
        }
    }
}

@Composable
private fun ClearHistory(close: () -> Unit, onClear: () -> Unit) {
    val decision = rememberDialogDecision()
    val cancel = decision.once { close() }
    InstrumentDialog(
        cancel, title = { Text("Очистить завершённую историю?") },
        scroll = rememberScrollState(), text = {
            Text(
                ExpertWords.CLEAR_HISTORY_NOTICE
            )
        }, confirmButton = {
            InstrumentAuxKey(
                decision.once {
                    close()
                    onClear()
                },
                Modifier.testTag("flow_clear_confirm")
            ) { Text("Очистить") }
        }, dismissButton = {
            InstrumentAuxKey(cancel, Modifier.testTag("flow_clear_cancel")) { Text(stringResource(R.string.cancel)) }
        }
    )
}
