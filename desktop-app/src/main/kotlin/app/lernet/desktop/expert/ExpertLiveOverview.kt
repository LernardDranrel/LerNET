@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.lernet.desktop.expert

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.desktop.ProcessMark
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertFlowPath
import app.lernet.engine.policy.ExpertPult
import app.lernet.engine.policy.PultStatus
import app.lernet.engine.site.TrafficEntry
import app.lernet.engine.text.ExpertWords
import app.lernet.engine.text.FlowStatus
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyTarget
import app.lernet.ui.controls.DirectFamilyPanel
import app.lernet.ui.controls.EmptySignalPanel
import app.lernet.ui.controls.ExpertConnectionConsole
import app.lernet.ui.controls.ExpertConsoleSource
import app.lernet.ui.controls.FlowDetailTabs
import app.lernet.ui.controls.FlowDetailsLimit
import app.lernet.ui.controls.FlowInspectionPanel
import app.lernet.ui.controls.FlowTransferKey
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.ReadingKey
import app.lernet.ui.controls.TrafficSummaryKey
import app.lernet.ui.controls.recordedEndpoint
import app.lernet.ui.controls.rememberFlowClock
import app.lernet.ui.controls.rememberTrafficSummary
import kotlinx.coroutines.launch

private const val EMPTY_OVERVIEW_HINT =
    "Когда появится трафик, здесь будут видны приложения, адреса и сработавшие правила. " +
        "Уже сейчас можно проверить путь на примере без подключения."

@Composable
internal fun ExpertLiveOverview(
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    modifier: Modifier,
    confirm: (ExpertIntent) -> Unit,
    openPage: (ExpertPage) -> Unit,
    editRule: (String) -> Unit,
) {
    ExpertScrollableColumn(modifier.fillMaxSize(), spacing = 8) {
        TunControl(state, onIntent, confirm) { openPage(ExpertPage.EXITS) }
        ExpertSummaryTiles(state, openPage)
        val tree = remember(state.draft.device) { PolicyBranchEditing.displayTree(state.draft.device) }
        val roots = remember(tree) {
            tree.nodes.filter { it.parentId == null && !it.detached }
                .sortedWith(compareBy({ it.sortIndex }, { it.id }))
        }
        ExpertPanel("Правила устройства", Modifier.fillMaxWidth(), trailing = {
            InstrumentAuxKey(onClick = { openPage(ExpertPage.ROUTES) }) { Text("Вся схема") }
        }) {
            if (state.hasDraftChanges || (state.appliedRevision != null && state.hasUnappliedChanges)) {
                Text(
                    if (state.hasDraftChanges) "Черновик" else "Сохранено · ждёт применения",
                    fontSize = 13.sp, color = ExpertColors.amber
                )
            }
            roots.take(3).forEach { node ->
                HorizontalDivider(color = ExpertColors.border)
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = !state.busy, onClickLabel = "Изменить правило") { editRule(node.id) }
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        policyNodeTitle(node), Modifier.weight(1f), maxLines = 2,
                        overflow = TextOverflow.Ellipsis, color = if (node.enabled) ExpertColors.text else ExpertColors.muted
                    )
                    Text(
                        policyNodeTargetLabel(node, tree, state), Modifier.weight(1f), maxLines = 2,
                        overflow = TextOverflow.Ellipsis, color = ExpertColors.blue, fontSize = 13.sp
                    )
                    Text("›", color = ExpertColors.muted)
                }
            }
        }
    }
}

/** Three counters, each a link to the one page where the details live; no number is repeated elsewhere on the pult. */
@Composable
internal fun ExpertSummaryTiles(state: ExpertUiState, openPage: (ExpertPage) -> Unit) {
    val words = ExpertWords
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val readiness = state.exits.takeIf { it.isNotEmpty() }?.let { exits ->
            val ready = exits.count { it.phase == ExitPhase.READY }
            "Выходы готовы · $ready из ${exits.size}"
        }
        SummaryTile(
            words.TILE_EXITS,
            "${state.profiles.size} всего",
            Modifier.weight(1f).testTag("expert_exits_open"),
            detail = readiness
        ) {
            openPage(ExpertPage.EXITS)
        }
        SummaryTile(words.TILE_CONNECTIONS, words.connectionsValue(state.connections.count { it.active == true }), Modifier.weight(1f)) {
            openPage(ExpertPage.EVENTS)
        }
        val guarded = words.protectionOk(
            inactiveCount = state.inactiveReasons.size,
            failureGuardOk = state.protection.exitFailureEnforced,
            dnsGuardOk = state.protection.dnsFollowsPolicy,
        )
        SummaryTile(
            words.TILE_PROTECTION, words.protectionValue(guarded), Modifier.weight(1f),
            valueColor = if (guarded) ExpertColors.green else ExpertColors.amber,
        ) { openPage(ExpertPage.PROTECTION) }
    }
}

@Composable
private fun SummaryTile(
    title: String,
    value: String,
    modifier: Modifier,
    valueColor: Color = ExpertColors.text,
    detail: String? = null,
    onClick: () -> Unit,
) {
    ReadingKey(
        title, value, modifier.fillMaxHeight(),
        ink = valueColor, detail = detail, onClick = onClick
    )
}

@Composable
private fun TunControl(
    state: ExpertUiState,
    onIntent: (ExpertIntent) -> Unit,
    confirm: (ExpertIntent) -> Unit,
    openExits: () -> Unit,
) {
    val pult = state.pultStatus
    val running = ExpertPult.running(pult)
    val changing = state.phase in setOf(ExpertPhase.STARTING, ExpertPhase.STOPPING, ExpertPhase.APPLYING)
    val policy = state.applied?.takeIf { running } ?: state.saved
    val observation = state.outputReading.takeIf { running }
    val target = observation?.target ?: policy.device.defaultTarget
    val templateId = if (state.applied != null && running) state.appliedTemplateId else state.selectedTemplateId
    val template = state.templateChoices.firstOrNull { it.id == templateId }?.name
    val label = template?.let { "Схема «$it»" }.orEmpty()
    val sourceName = when (target) {
        is PolicyTarget.Profile -> state.profiles.firstOrNull { it.id == target.id }?.name
        is PolicyTarget.Folder -> state.folders.firstOrNull { it.id == target.id }?.name
        is PolicyTarget.Channel -> policy.channels.firstOrNull { it.id == target.id }?.name
        else -> null
    } ?: ExpertPolicyEditing.targetName(target, state)
    val physicalName = observation?.physical?.let { key ->
        state.profiles.firstOrNull { it.id == key.profileId }?.name ?: "Кассета из сеанса"
    }
    val headline = state.networkReason?.takeIf { pult == PultStatus.PROBLEM } ?: ExpertPult.headline(pult, state.waitingForNetwork)
    val hint = state.networkReason?.takeUnless { it == headline || state.waitingForNetwork }
        ?: if (pult == PultStatus.OFF && state.protection.systemGuardEnforced) {
            "Защита Windows блокирует обычный выход"
        } else {
            label
        }
    ExpertConnectionConsole(
        pult, state.tunnelHealth, state.desiredEnabled, !state.busy && !changing,
        onCheckedChange = { enable -> if (enable) onIntent(ExpertIntent.Start) else confirm(ExpertIntent.Stop) },
        runningSinceEpochMs = state.runningSinceEpochMs,
        source = ExpertConsoleSource(
            target, sourceName, phase = observation?.phase, latencyMs = observation?.latencyMs,
            physicalName = physicalName, coveredFailures = observation?.coveredFailures ?: 0,
        ),
        onOpenExits = openExits,
        reducedMotion = state.reducedMotion, statusText = headline, statusHint = hint
    )
    state.directNetwork?.takeIf { running }?.let { DirectFamilyPanel(it) }
    when (state.phase) {
        ExpertPhase.STARTING -> InstrumentKey(onClick = { onIntent(ExpertIntent.Stop) }) { Text("Отменить запуск") }
        ExpertPhase.FAILED -> InstrumentKey(onClick = { confirm(ExpertIntent.Stop) }, enabled = !state.busy) {
            Text("Завершить остановку")
        }
        else -> Unit
    }
}

@Composable
internal fun ExpertLiveStreams(
    state: ExpertUiState,
    modifier: Modifier,
    simulate: (ExpertConnection) -> Unit,
    showPath: (ExpertConnection) -> Unit,
    openPreview: (() -> Unit)? = null,
) {
    var query by remember { mutableStateOf("") }
    // Connection outcomes and duration are exclusive filters. Protection can narrow any of them.
    var stateFilter by rememberSaveable { mutableStateOf("ALL") }
    val activeOnly = stateFilter == "ACTIVE"
    val finishedOnly = stateFilter == "CLOSED"
    val longOnly = stateFilter == "LONG"
    var protectedOnly by rememberSaveable { mutableStateOf(false) }
    var selected by remember(state.historyChange, state.nativeTunnel) { mutableStateOf<ExpertConnection?>(null) }
    var openTransfers by remember { mutableStateOf(false) }
    val summary = rememberTrafficSummary<ExpertConnection>(
        state.historyChange, { it.copy(inspection = null) },
    ) {
        openTransfers = false
        selected = it
    }
    if (selected == null && state.connections.isEmpty() && query.isEmpty() && stateFilter == "ALL" && !protectedOnly) {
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
    // m6: one feed with filters instead of two columns «разовые / длительные» with repeated counters.
    val all = state.connections.filter { flow ->
        (!activeOnly || flow.active == true) &&
            (!finishedOnly || flow.active == false) &&
            (!longOnly || isLongLivedFlow(flow, now)) &&
            (stateFilter != "FAILED" || FlowStatus.failed(flow.state, flow.errorReason)) &&
            (!protectedOnly || flow.protected) &&
            (
                query.isBlank() ||
                    listOfNotNull(
                        flow.application, flow.destination, flow.domain, flow.destinationIp, flow.processName,
                        flow.processPath, flow.network, flow.sniffedProtocol, flow.destinationPort?.toString(),
                        flow.sourceIp, flow.sourcePort?.toString(), flow.protocol,
                        recordedEndpoint(flow.destination, flow.destinationPort)
                    )
                        .any { it.contains(query.trim(), ignoreCase = true) }
                )
    }.sortedWith(
        compareByDescending<ExpertConnection> { it.startedAtMs ?: 0 }
            .thenByDescending { it.id.substringAfterLast(':').toLongOrNull() ?: 0L }
            .thenByDescending { it.id }
    )
    val active = all.filter { it.active == true }
    val fresh = active.filter { FlowStatus.fresh(it.observedAtMs, now) }
    val rateLabel = ExpertWords.selectedRate(
        active.size, fresh.size,
        fresh.mapNotNull { freshFlowRate(it, rates[it.id], now) }, state.connectionHistoryTruncated
    )
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val words = ExpertWords
            listOf(
                "ALL" to words.FILTER_ALL, "ACTIVE" to words.FILTER_ACTIVE, "LONG" to words.FILTER_LONG, "CLOSED" to words.FILTER_CLOSED,
                "FAILED" to words.FILTER_FAILED
            )
                .forEach { (value, label) ->
                    InstrumentChoice(
                        stateFilter == value, { stateFilter = value },
                        label = { Text(label) }, modifier = Modifier.testTag("flow_filter_$value")
                    )
                }
            InstrumentChoice(
                protectedOnly, { protectedOnly = !protectedOnly }, label = { Text("С защитой") },
                modifier = Modifier.testTag("flow_protected")
            )
            if (all.isEmpty()) {
                InstrumentAuxKey({
                    query = ""
                    stateFilter = "ALL"
                    protectedOnly = false
                }) { Text("Сбросить фильтры") }
            }
        }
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
            Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("$title · ${flows.size}", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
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

@Composable
internal fun ExpertConnectionDetails(
    flow: ExpertConnection,
    state: ExpertUiState,
    close: () -> Unit,
    simulate: (() -> Unit)?,
    showPath: (() -> Unit)?,
    openTransfers: Boolean,
) {
    var content by rememberSaveable(flow.identity, flow.id) { mutableStateOf(openTransfers) }
    val now = rememberFlowClock(flow.active == true, flow.observedAtMs)
    val status = FlowStatus.read(flow.active, flow.state, flow.errorReason, flow.observedAtMs, now)
    ExpertModal("Соединение", close, close, true, "Закрыть", showCancel = false) {
        FlowDetailTabs(content) { content = it }
        if (flow.detailsLimited) FlowDetailsLimit()
        if (content) {
            key(flow.identity, flow.id) {
                FlowInspectionPanel(
                    flow.inspection, flow.network,
                    flow.sniffedProtocol, flow.active, FlowStatus.fresh(flow.observedAtMs, now), flow.detailsLimited
                )
            }
        } else {
            Reading("Программа", flow.application)
            flow.processPath?.takeIf { it.isNotBlank() && it != flow.application }?.let { Reading("Файл", it) }
            Reading("Назначение", recordedEndpoint(flow.destination, flow.destinationPort))
            flow.errorReason?.let {
                ExpertMessage(
                    "Причина отказа",
                    "${flow.errorStage?.let { stage -> flowStageMeaning(stage) + ": " }.orEmpty()}" +
                        "${flowErrorMeaning(it)} ($it)",
                    error = true
                )
            }
            Reading("Домен", flow.domain ?: "Не передан. LerNET не расшифровывает HTTPS")
            Reading("Адрес / порт", flow.destinationIp?.let { "$it · порт ${flow.destinationPort ?: "неизвестен"}" } ?: "Не переданы")
            Reading("Источник", flow.sourceIp?.let { "$it · порт ${flow.sourcePort ?: "неизвестен"}" } ?: "Не передан")
            Reading(
                "Транспорт / распознанный протокол",
                "${flow.network ?: flow.protocol.ifBlank { "Неизвестен" }} / ${flow.sniffedProtocol ?: "не определён"}"
            )
            Reading("Состояние", status.title)
            Reading("Длительность", flowDuration(flow, now))
            flowTimestamp(flow.startedAtMs)?.let { Reading("Начало", it) }
            flowTimestamp(flow.lastUpdateAtMs)?.let { Reading("Изменение ядра", it) }
            flowTimestamp(flow.closedAtMs)?.let { Reading("Закрыто", it) }
            flowTimestamp(flow.observedAtMs)?.let { Reading("Снимок", it) }
            flow.closeReason?.let {
                Reading(
                    "Завершение",
                    when (it) {
                        "finished" -> "Соединение завершено"
                        "idle_timeout" -> "Истёк срок ожидания активности"
                        "reset" -> "Соединение сброшено"
                        else -> it
                    }
                )
            }
            Reading("Передано", ExpertWords.volume(flow.uploadedBytes, flow.downloadedBytes, flow.countersKnown))
            Reading("Решение", flow.decision.ifBlank { "Не передано" })
            Reading("Версия схемы", flow.policyRevision?.toString() ?: "Не передана")
            if (flow.protected) Text("На этом пути действует защищённое правило.")
            Reading(
                "Выход LerNET",
                flow.exitId?.let { id -> state.exits.firstOrNull { it.id == id }?.name ?: id }
                    ?: "Отдельный выход не указан"
            )
            Text(flow.explanation, color = ExpertColors.muted, fontSize = 13.sp)
            if (simulate != null && showPath != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    InstrumentKey(onClick = simulate) { Text("В симулятор") }
                    InstrumentAuxKey(onClick = showPath) { Text("Показать путь") }
                }
            }
        }
    }
}

@Composable
private fun Reading(label: String, value: String) {
    Column(Modifier.fillMaxWidth().widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = ExpertColors.muted, fontSize = 12.sp)
        Text(value, fontSize = 14.sp)
    }
}
