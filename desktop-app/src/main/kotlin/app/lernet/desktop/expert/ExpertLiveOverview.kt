@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.lernet.desktop.expert

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

import androidx.compose.ui.platform.testTag

import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.InstrumentKey

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.engine.policy.DirectFamilyAvailability
import app.lernet.engine.policy.ExpertPult
import app.lernet.engine.policy.PultStatus
import app.lernet.engine.policy.FlowInspection
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyTarget
import app.lernet.ui.controls.ExpertConnectionConsole
import app.lernet.ui.controls.ExpertConsoleSource
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
        val roots = remember(tree) { tree.nodes.filter { it.parentId == null && !it.detached }
            .sortedWith(compareBy({ it.sortIndex }, { it.id })) }
        ExpertPanel("Правила устройства", Modifier.fillMaxWidth(), trailing = {
            InstrumentAuxKey(onClick = { openPage(ExpertPage.ROUTES) }) { Text("Вся схема") }
        }) {
            roots.take(3).forEach { node ->
                HorizontalDivider(color = ExpertColors.border)
                Row(Modifier.fillMaxWidth()
                    .clickable(enabled = !state.busy, onClickLabel = "Изменить правило") { editRule(node.id) }
                    .padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(policyNodeTitle(node), Modifier.weight(1f), maxLines = 2,
                        overflow = TextOverflow.Ellipsis, color = if (node.enabled) ExpertColors.text else ExpertColors.muted)
                    Text(policyNodeTargetLabel(node, tree, state), Modifier.weight(1f), maxLines = 2,
                        overflow = TextOverflow.Ellipsis, color = ExpertColors.blue, fontSize = 13.sp)
                    Text("›", color = ExpertColors.muted)
                }
            }
        }
    }
}

/** Three counters, each a link to the one page where the details live; no number is repeated elsewhere on the pult. */
@Composable
internal fun ExpertSummaryTiles(state: ExpertUiState, openPage: (ExpertPage) -> Unit) {
    val words = app.lernet.engine.text.ExpertWords
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val readiness = state.exits.takeIf { it.isNotEmpty() }?.let { exits ->
            val ready = exits.count { it.phase == app.lernet.engine.policy.ExitPhase.READY }
            "Выходы готовы · $ready из ${exits.size}"
        }
        SummaryTile(words.TILE_EXITS, "${state.profiles.size} всего", Modifier.weight(1f).testTag("expert_exits_open"), detail = readiness) {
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
    valueColor: androidx.compose.ui.graphics.Color = ExpertColors.text,
    detail: String? = null,
    onClick: () -> Unit,
) {
    app.lernet.ui.controls.ReadingKey(title, value, modifier.fillMaxHeight(),
        ink = valueColor, detail = detail, onClick = onClick)
}
@Composable
private fun TunControl(
    state: ExpertUiState, onIntent: (ExpertIntent) -> Unit, confirm: (ExpertIntent) -> Unit, openExits: () -> Unit,
) {
    val pult = state.pultStatus
    val running = ExpertPult.running(pult)
    val changing = state.phase in setOf(ExpertPhase.STARTING, ExpertPhase.STOPPING, ExpertPhase.APPLYING)
    val policy = state.applied?.takeIf { running } ?: state.saved
    val target = policy.device.defaultTarget
    val templateId = if (state.applied != null && running) state.appliedTemplateId else state.selectedTemplateId
    val template = state.templateChoices.firstOrNull { it.id == templateId }?.name
    val label = template?.let { "Схема «$it»" }.orEmpty()
    val sourceName = when (target) {
        is PolicyTarget.Profile -> state.profiles.firstOrNull { it.id == target.id }?.name
        is PolicyTarget.Folder -> state.folders.firstOrNull { it.id == target.id }?.name
        is PolicyTarget.Channel -> policy.channels.firstOrNull { it.id == target.id }?.name
        else -> null
    } ?: ExpertPolicyEditing.targetName(target, state)
    val exit = when (target) {
        is PolicyTarget.Profile -> state.exits.firstOrNull { it.profileId == target.id && it.folderId == null && it.channelId == null }
        is PolicyTarget.Folder -> state.exits.filter { it.folderId == target.id && it.channelId == null }.singleOrNull()
        is PolicyTarget.Channel -> state.exits.filter { it.channelId == target.id }.singleOrNull()
        else -> null
    }
    val headline = state.networkReason?.takeIf { pult == PultStatus.PROBLEM } ?: ExpertPult.headline(pult)
    val hint = state.networkReason?.takeUnless { it == headline } ?: if (pult == PultStatus.OFF && state.protection.systemGuardEnforced) {
        "Защита Windows блокирует обычный выход"
    } else label
    ExpertConnectionConsole(pult, state.tunnelHealth, state.desiredEnabled, !state.busy && !changing,
        onCheckedChange = { enable -> if (enable) onIntent(ExpertIntent.Start) else confirm(ExpertIntent.Stop) },
        runningSinceEpochMs = state.runningSinceEpochMs,
        source = ExpertConsoleSource(target, sourceName, phase = exit?.phase, latencyMs = exit?.latencyMs),
        onOpenExits = openExits,
        reducedMotion = state.reducedMotion, statusText = headline, statusHint = hint)
    val directFacts = state.directNetwork?.takeIf { running }
    if (directFacts != null) {
        val words = app.lernet.engine.text.ExpertWords
        var details by rememberSaveable { mutableStateOf(false) }
        InstrumentAuxKey({ details = !details }, modifier = Modifier.testTag("expert_tunnel_details")) {
            Text(if (details) words.HIDE_DETAILS else words.DETAILS)
        }
        if (details) {
            Text(words.directFamilies(directFacts), style = MaterialTheme.typography.bodySmall, color = ExpertColors.muted)
            if (directFacts.ipv6 == DirectFamilyAvailability.UNAVAILABLE) {
                Text(words.NO_IPV6, style = MaterialTheme.typography.bodySmall, color = ExpertColors.muted)
            }
        }
    }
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
    var query by rememberSaveable { mutableStateOf("") }
    // The phone's one-choice filter «Все · Активные · Длительные · Завершённые»; «С защитой» is an extra toggle (owner question).
    var stateFilter by rememberSaveable { mutableStateOf("ALL") }
    val activeOnly = stateFilter == "ACTIVE"
    val finishedOnly = stateFilter == "CLOSED"
    val longOnly = stateFilter == "LONG"
    var protectedOnly by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf<ExpertConnection?>(null) }
    val summary = app.lernet.ui.controls.rememberTrafficSummary<ExpertConnection> { selected = it }
    if (selected == null && state.connections.isEmpty() && query.isEmpty() && stateFilter == "ALL" && !protectedOnly) {
        Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            app.lernet.ui.controls.EmptySignalPanel("Соединений пока нет",
                "Когда появится трафик, здесь будут видны приложения, адреса и сработавшие правила. Уже сейчас можно проверить путь на примере без подключения.",
                action = "Проверить путь на примере", onAction = openPreview)
        }
        return
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val hasActive = state.connections.any { it.active == true }
    LaunchedEffect(hasActive) {
        now = System.currentTimeMillis()
        while (hasActive) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val sampler = remember(state.tunnelIdentity) { FlowRateSampler() }
    val rates = remember(state.connections, sampler) { sampler.update(state.connections) }
    // m6: one feed with filters instead of two columns «разовые / длительные» with repeated counters.
    val all = state.connections.filter { flow ->
        (!activeOnly || flow.active == true) &&
            (!finishedOnly || flow.active == false) &&
            (!longOnly || isLongLivedFlow(flow, now)) &&
            (!protectedOnly || flow.protected) &&
            (
                query.isBlank() ||
                    listOf(flow.application, flow.destination, flow.domain.orEmpty(), flow.decision)
                        .any { it.contains(query.trim(), ignoreCase = true) }
                )
    }.sortedWith(
        compareByDescending<ExpertConnection> { it.startedAtMs ?: 0 }
            .thenByDescending { it.id.substringAfterLast(':').toLongOrNull() ?: 0L }
            .thenByDescending { it.id }
    )
    val activeRates = state.connections.filter { it.active == true }
        .mapNotNull { freshFlowRate(it, rates[it.id], now) }
    val activeCount = state.connections.count { it.active == true }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
            InstrumentSearch(query, { query = it }, app.lernet.engine.text.ExpertWords.ACTIVITY_SEARCH, Modifier.weight(1f))
            app.lernet.ui.controls.TrafficSummaryKey(summary, all, { row ->
                app.lernet.engine.site.TrafficEntry(row.id, row.application, row.domain?.takeIf { it.isNotBlank() }
                    ?: row.destinationIp ?: row.destination, row.decision, row.uploadedBytes, row.downloadedBytes,
                    row.active, row.startedAtMs)
            }, partial = state.connectionHistoryTruncated)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val words = app.lernet.engine.text.ExpertWords
            listOf("ALL" to words.FILTER_ALL, "ACTIVE" to words.FILTER_ACTIVE, "LONG" to words.FILTER_LONG, "CLOSED" to words.FILTER_CLOSED)
                .forEach { (value, label) -> InstrumentChoice(stateFilter == value, { stateFilter = value }, label = { Text(label) }) }
            InstrumentChoice(protectedOnly, { protectedOnly = !protectedOnly }, label = { Text("С защитой") })
            if (all.isEmpty()) app.lernet.ui.controls.InstrumentAuxKey({
                query = ""
                stateFilter = "ALL"
                protectedOnly = false
            }) { Text("Сбросить фильтры") }
        }
        Text(
            buildString {
                append(
                    if (activeRates.isEmpty()) app.lernet.engine.text.ExpertWords.RATE_UNKNOWN
                    else app.lernet.engine.text.ExpertWords.eventsRate(
                        activeRates.sumOf { it.upload }, activeRates.sumOf { it.download }, activeRates.size, activeCount,
                    )
                )
                if (state.connectionHistoryTruncated) {
                    append(" · показаны последние ${state.connectionHistoryLimit}, вытеснено ${state.connectionDroppedCount}")
                }
            },
            color = if (state.connectionHistoryTruncated) ExpertColors.amber else ExpertColors.muted, fontSize = 12.sp,
        )
        TrafficColumn("Соединения", all, rates, state, now, Modifier.weight(1f).fillMaxWidth()) { selected = it }
    }
    selected?.let { captured ->
        val current = state.connections.firstOrNull { it.id == captured.id }
            ?: captured.copy(active = captured.active.takeIf { it == false })
        ExpertConnectionDetails(current, state, now, { selected = null }, {
            selected = null
            simulate(current)
        }, {
            selected = null
            showPath(current)
        })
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
    select: (ExpertConnection) -> Unit,
) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var live by rememberSaveable(state.tunnelIdentity, title) { mutableStateOf(true) }
    LaunchedEffect(list.interactionSource) {
        list.interactionSource.interactions.collect { if (it is DragInteraction.Start) live = false }
    }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress && (list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0) }
            .collect { moved -> if (moved) live = false }
    }
    LaunchedEffect(live, flows.firstOrNull()?.id) {
        if (live) list.scrollToItem(0)
    }
    Surface(modifier, color = ExpertColors.panel, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, ExpertColors.border)) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                }, label = { Text(if (live) app.lernet.engine.text.ExpertWords.FOLLOW_ON_CHIP else app.lernet.engine.text.ExpertWords.FOLLOW_OFF_CHIP) })
            }
            HorizontalDivider(color = ExpertColors.border)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    Modifier.fillMaxSize().padding(end = 14.dp), state = list,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (flows.isEmpty()) {
                        item {
                            Text(
                                when {
                                    state.connections.isEmpty() -> app.lernet.engine.text.ExpertWords.ACTIVITY_EMPTY
                                    else -> app.lernet.engine.text.ExpertWords.ACTIVITY_NO_MATCH
                                },
                                color = ExpertColors.muted, fontSize = 13.sp
                            )
                        }
                    }
                    items(flows, key = { it.id }) { flow ->
                        TrafficRow(flow, state, freshFlowRate(flow, rates[flow.id], now), now) { select(flow) }
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
            Text(
                if (live) app.lernet.engine.text.ExpertWords.FOLLOW_ON else app.lernet.engine.text.ExpertWords.FOLLOW_OFF,
                color = ExpertColors.muted, fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun TrafficRow(flow: ExpertConnection, state: ExpertUiState, rate: FlowRate?, now: Long, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val application = state.applications.firstOrNull { it.executable.equals(flow.processPath, ignoreCase = true) }
            application?.icon?.let { Image(it, null, Modifier.size(22.dp)) }
            Text(
                flow.application, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Medium, fontSize = 14.sp
            )
            Text(
                when (flow.active) {
                    true -> "● активно"
                    false -> "завершено"
                    null -> "неизвестно"
                },
                color = if (flow.active == true) ExpertColors.green else ExpertColors.muted, fontSize = 12.sp
            )
        }
        Text(flow.destination, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
        Text(
            "${flow.network ?: flow.protocol.ifBlank { "Транспорт неизвестен" }} · ${flowDuration(flow, now)}",
            color = ExpertColors.muted, fontSize = 12.sp
        )
        Text(
            if (rate == null) {
                "↑ ${formatTraffic(flow.uploadedBytes)}  ↓ ${formatTraffic(flow.downloadedBytes)}"
            } else {
                "↑ ${formatTraffic(rate.upload)}/с  ↓ ${formatTraffic(rate.download)}/с"
            },
            color = ExpertColors.muted, fontSize = 12.sp
        )
        flow.errorReason?.let { Text(flowErrorMeaning(it), color = ExpertColors.red, fontSize = 12.sp, maxLines = 2) }
    }
}

@Composable
private fun ExpertConnectionDetails(
    flow: ExpertConnection,
    state: ExpertUiState,
    now: Long,
    close: () -> Unit,
    simulate: () -> Unit,
    showPath: () -> Unit,
) {
    var content by rememberSaveable(flow.id) { mutableStateOf(false) }
    ExpertModal("Соединение", close, close, true, "Закрыть", showCancel = false) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InstrumentChoice(!content, { content = false }, label = { Text("Сведения") })
            InstrumentChoice(content, { content = true }, label = { Text("Данные и передачи") })
        }
        if (content) {
            FlowContent(flow.inspection, flow.network, flow.sniffedProtocol)
        } else {
            Reading("Программа", flow.application)
            Reading("Назначение", flow.destination)
            Reading("Домен", flow.domain ?: "Не передан; HTTPS не расшифровывается")
            Reading("Адрес / порт", flow.destinationIp?.let { "$it · порт ${flow.destinationPort ?: "неизвестен"}" } ?: "Не переданы")
            Reading("Источник", flow.sourceIp?.let { "$it · порт ${flow.sourcePort ?: "неизвестен"}" } ?: "Не передан")
            Reading(
                "Транспорт / распознанный протокол",
                "${flow.network ?: flow.protocol.ifBlank { "Неизвестен" }} / ${flow.sniffedProtocol ?: "не определён"}"
            )
            Reading(
                "Состояние",
                when (flow.active) {
                    true -> "Активно"
                    false -> "Завершено"
                    null -> "Не передано"
                }
            )
            Reading("Длительность", flowDuration(flow, now))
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
            Reading("Передано", "↑ ${formatTraffic(flow.uploadedBytes)}  ↓ ${formatTraffic(flow.downloadedBytes)}")
            Reading("Решение", flow.decision.ifBlank { "Не передано" })
            Reading("Версия схемы", flow.policyRevision?.toString() ?: "Не передана")
            Reading(
                "Выход LerNET",
                flow.exitId?.let { id -> state.exits.firstOrNull { it.id == id }?.name ?: id }
                    ?: "Отдельный выход не указан; решение показано выше"
            )
            flow.errorReason?.let {
                ExpertMessage(
                    "Причина отказа",
                    "${flow.errorStage?.let { stage -> flowStageMeaning(stage) + ": " }.orEmpty()}" +
                        "${flowErrorMeaning(it)} ($it)",
                    error = true
                )
            }
            Text(flow.explanation, color = ExpertColors.muted, fontSize = 13.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InstrumentKey(onClick = simulate) { Text("В симулятор") }
                InstrumentAuxKey(onClick = showPath) { Text("Показать путь") }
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

@Composable
private fun FlowContent(inspection: FlowInspection?, network: String?, protocol: String?) {
    var upload by rememberSaveable { mutableStateOf(true) }
    var hex by rememberSaveable { mutableStateOf(false) }
    if (inspection == null) {
        ExpertMessage("Данных пока нет", "В этом соединении ещё не наблюдались передачи, либо ядро не поддерживает просмотр.")
        return
    }
    val encrypted = inspection.encrypted(protocol)
    if (!inspection.payloadAvailable) {
        ExpertMessage("Только счётчики", "Ядро передало объёмы, но не содержимое этого потока. Границы пакетов неизвестны.")
    }
    ExpertMessage(
        if (encrypted) "Защищено шифрованием" else "Наблюдаемые байты",
        if (encrypted) {
            "TLS/QUIC: тело запросов скрыто. Ниже — исходные байты, а не расшифрованные сообщения. " +
                "Для расшифровки нужны ключи приложения или отдельный доверенный TLS-прокси."
        } else {
            "Первые ${FlowInspection.PREFIX_LIMIT} байт в каждом направлении. Это фрагмент, а не полная запись запроса. " +
                "Текст может содержать заголовки и начало тела открытого протокола. Бинарные данные смотри в HEX."
        },
    )
    Text(
        "Просмотр хранится в памяти текущей сессии. В обычный журнал содержимое не записывается.",
        fontSize = 12.sp, color = ExpertColors.muted
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        InstrumentChoice(upload, { upload = true }, label = { Text("↑ От программы") })
        InstrumentChoice(!upload, { upload = false }, label = { Text("↓ К программе") })
        InstrumentChoice(hex, { hex = !hex }, label = { Text("HEX") })
    }
    val bytes = inspection.bytes(upload)
    Text("Начало потока · ${bytes.size}/${FlowInspection.PREFIX_LIMIT} байт", fontSize = 12.sp, color = ExpertColors.muted)
    Surface(color = ExpertColors.background, shape = RoundedCornerShape(10.dp)) {
        SelectionContainer {
            Text(
                if (bytes.isEmpty()) {
                    "Содержимое не наблюдалось"
                } else if (hex ||
                    encrypted
                ) {
                    inspection.hex(upload)
                } else {
                    inspection.text(upload)
                },
                Modifier.fillMaxWidth().padding(14.dp), fontFamily = FontFamily.Monospace, fontSize = 12.sp
            )
        }
    }
    Text("Последние передачи · ${inspection.transfers.size} из ${inspection.transferCount}", fontWeight = FontWeight.SemiBold)
    Text(
        if (!inspection.payloadAvailable) {
            "События счётчика ядра; границы пакетов неизвестны."
        } else if (network == "udp") {
            "Каждая строка — наблюдаемая UDP-датаграмма."
        } else {
            "Каждая строка — чтение или запись TCP-потока; границы пакетов и сообщений здесь не сохраняются."
        },
        fontSize = 12.sp, color = ExpertColors.muted
    )
    val time = remember { DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault()) }
    inspection.transfers.forEach { transfer ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(time.format(Instant.ofEpochMilli(transfer.atMs)), fontSize = 12.sp, color = ExpertColors.muted)
            Text(if (transfer.upload) "↑ от программы" else "↓ к программе", fontSize = 12.sp)
            Text(formatTraffic(transfer.bytes), fontSize = 12.sp)
        }
    }
}
