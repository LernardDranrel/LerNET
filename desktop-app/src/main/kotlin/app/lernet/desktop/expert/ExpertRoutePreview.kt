package app.lernet.desktop.expert

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.engine.text.PathCheckWords
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.PolicyMatchResult
import app.lernet.routing.policy.PolicyPathVersions
import app.lernet.routing.policy.PolicyPreviewConfidence
import app.lernet.routing.policy.PolicyRoutePreview
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.PolicyStage
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.SimulationAddress
import app.lernet.ui.controls.DestinationCountry
import app.lernet.ui.controls.InstrumentAction
import app.lernet.ui.controls.InstrumentActions
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentNumberField
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.NetworkHostField
import app.lernet.ui.controls.PathComparisonKey
import app.lernet.ui.controls.RecordedFlow
import app.lernet.ui.controls.RecordedFlowPicker
import app.lernet.ui.controls.RecordedRouteNote
import app.lernet.ui.controls.RouteDecisionButton
import app.lernet.ui.controls.SimulationAddressField
import app.lernet.ui.controls.SimulationNetworkEditor
import app.lernet.ui.controls.label
import app.lernet.ui.controls.possibleRouteLabel
import app.lernet.ui.controls.recordedEndpoint
import app.lernet.ui.controls.title
import app.lernet.ui.controls.validSimulationNetwork
import app.lernet.ui.controls.withoutRecordedValues
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val MISSING_SNAPSHOT_HINT =
    "Снимок схемы этого соединения не сохранён. " +
        "Его прежний путь нельзя подсветить, но можно выполнить расчёт по текущей схеме."

private enum class PreviewVersion { DRAFT, SAVED, APPLIED, RECORDED }

@Composable
internal fun ExpertRoutePreview(
    state: ExpertUiState,
    modifier: Modifier,
    onIntent: (ExpertIntent) -> Unit,
    openRoutes: () -> Unit,
    recordedFlow: ExpertConnection? = null,
    showRecordedPath: Boolean = false,
    requestToken: Long = 0,
) {
    var example by rememberSaveable(stateSaver = ExpertInputSaver) { mutableStateOf(PolicySimulationInput(connectionObserved = false)) }
    var history by rememberSaveable(stateSaver = ExpertConnectionSaver) { mutableStateOf<ExpertConnection?>(null) }
    var editable by rememberSaveable { mutableStateOf(false) }
    var editorOpen by rememberSaveable { mutableStateOf(false) }
    var calculated by rememberSaveable { mutableStateOf(false) }
    var version by rememberSaveable { mutableStateOf(if (state.applied != null) PreviewVersion.APPLIED else PreviewVersion.SAVED) }
    var showRecorded by rememberSaveable { mutableStateOf(false) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var port by rememberSaveable { mutableStateOf("") }
    var sourcePort by rememberSaveable { mutableStateOf("") }
    fun load(flow: ExpertConnection) {
        history = flow.copy(inspection = null)
        example = flow.simulationInput()
        port = example.destinationPort?.toString().orEmpty()
        sourcePort = example.sourcePort?.toString().orEmpty()
        editable = false
        editorOpen = false
        calculated = false
        version = PreviewVersion.RECORDED
        showRecorded = true
    }
    var lastSeedId by rememberSaveable { mutableStateOf<String?>(null) }
    var historyOpen by remember(state.historyChange) { mutableStateOf(false) }
    var loadedHistoryChange by rememberSaveable { mutableStateOf(state.historyChange) }
    val cleared = loadedHistoryChange != state.historyChange &&
        history?.let { recorded ->
            state.connections.none { it.identity == recorded.identity && it.id == recorded.id }
        } == true
    LaunchedEffect(state.historyChange, recordedFlow?.id, recordedFlow?.identity, requestToken, showRecordedPath) {
        if (cleared) {
            val recorded = history?.simulationInput()
            history = null
            calculated = false
            showRecorded = false
            version = if (state.applied != null) PreviewVersion.APPLIED else PreviewVersion.SAVED
            if (!editable || recorded == null) {
                example = PolicySimulationInput(connectionObserved = false)
                port = ""
                sourcePort = ""
            } else {
                val current = example.copy(destinationPort = port.toIntOrNull(), sourcePort = sourcePort.toIntOrNull())
                example = current.withoutRecordedValues(recorded)
                if (current.destinationPort != null && example.destinationPort == null) port = ""
                if (current.sourcePort != null && example.sourcePort == null) sourcePort = ""
            }
        }
        loadedHistoryChange = state.historyChange
        recordedFlow?.let { flow ->
            val seed = "${flow.identity}:${flow.id}:$requestToken:$showRecordedPath"
            if (seed != lastSeedId) {
                load(flow)
                showRecorded = showRecordedPath
                if (!showRecordedPath) version = if (state.applied != null) PreviewVersion.APPLIED else PreviewVersion.SAVED
                lastSeedId = seed
            }
        }
    }
    if (cleared) return
    val recordedPolicy = state.recordedPolicy(history?.policyRevision, history?.identity)
    val versions = remember(state.applied, state.appliedProgram, state.saved, state.draft, state.profiles, state.folders) {
        val inventory = state.inventory
        PolicyPathVersions(state.applied, state.saved, state.draft, state.appliedProgram, RoutePlatform.WINDOWS) { inventory }
    }
    val stage = when (version) {
        PreviewVersion.DRAFT -> PolicyStage.DRAFT
        PreviewVersion.SAVED -> PolicyStage.SAVED
        else -> versions.current
    }.takeIf { it in versions.stages } ?: versions.current
    val policy = if (version == PreviewVersion.RECORDED) recordedPolicy else versions.policy(stage)
    val input = example.copy(destinationPort = port.toIntOrNull(), sourcePort = sourcePort.toIntOrNull())
    var preview by remember(versions, stage, version, input, port, sourcePort) { mutableStateOf<PolicyRoutePreview?>(null) }
    var candidateIndex by remember(versions, stage, version, input, port, sourcePort) { mutableStateOf<Int?>(null) }
    val selectedCandidate = preview?.takeIf { it.confidence == PolicyPreviewConfidence.INCOMPLETE }
        ?.candidates?.firstOrNull { it.ruleIndex == candidateIndex }
    val knownNodeIds = remember(policy) {
        policy?.let { (listOf(it.device) + it.trees).flatMap { tree -> tree.nodes.map { node -> node.id } }.toSet() }.orEmpty()
    }
    val unresolvedRecordedNodes = history?.routeNodeIds.orEmpty().filter { it !in knownNodeIds }
    val recordedPathAvailable = showRecorded && policy != null && policy == recordedPolicy && unresolvedRecordedNodes.isEmpty()
    val pathIds = if (recordedPathAvailable) {
        history?.routeNodeIds.orEmpty()
    } else if (!showRecorded) {
        selectedCandidate?.rule?.nodeIds
            ?: preview?.nodeIds.orEmpty()
    } else {
        emptyList()
    }
    var shownNodes by remember(pathIds) { mutableStateOf(emptySet<String>()) }
    var shownScope by remember(policy, preview, showRecorded, candidateIndex) {
        mutableStateOf(
            if (recordedPathAvailable) {
                (listOf(policy.device) + policy.trees)
                    .firstOrNull { tree -> tree.nodes.any { it.id in pathIds } }?.scope ?: PolicyScope.Device
            } else {
                selectedCandidate?.rule?.scopes?.firstOrNull() ?: preview?.scopes?.firstOrNull() ?: PolicyScope.Device
            }
        )
    }
    val invalidNetwork = !example.connection.validSimulationNetwork()
    val invalidPort = !SimulationAddress.port(port)
    val invalidSourcePort = !SimulationAddress.port(sourcePort)
    val invalidAddress = !SimulationAddress.domain(example.domain) ||
        !validPreviewIp(example.destinationIp) ||
        !validPreviewIp(example.sourceIp)
    var calculationFailed by remember(versions, stage, version, input) { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(versions, stage, version, input, calculated, port, sourcePort, retry) {
        calculationFailed = false
        preview = if (calculated &&
            version != PreviewVersion.RECORDED &&
            !invalidPort &&
            !invalidSourcePort &&
            !invalidAddress &&
            !invalidNetwork
        ) {
            try {
                withContext(Dispatchers.Default) { versions.calculate(stage, input) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                calculationFailed = true
                null
            }
        } else {
            null
        }
    }
    LaunchedEffect(pathIds, state.reducedMotion) {
        shownNodes = emptySet()
        pathIds.forEach { id ->
            if (!state.reducedMotion) delay(180)
            shownNodes = shownNodes + id
        }
    }
    if (historyOpen) {
        RecordedFlowPicker(
            "Соединение из истории",
            capture = { state.connections.map { it.historyRow(history) } },
            partial = state.connectionHistoryTruncated, dismiss = { historyOpen = false },
        ) { choice ->
            load(choice)
            historyOpen = false
        }
    }
    ExpertScrollableColumn(modifier) {
        // No panel title: the left column already says «Проверка пути» (as on the phone).
        ExpertPanel("") {
            if (state.connections.isNotEmpty()) {
                if (!editable) Text(PathCheckWords.HINT, color = ExpertColors.muted, fontSize = 13.sp)
                InstrumentKey(
                    { historyOpen = true },
                    Modifier.fillMaxWidth().testTag("simulation_history")
                ) {
                    Text(
                        history?.let {
                            "${it.application} → " +
                                recordedEndpoint(it.destination, it.destinationPort)
                        }
                            ?: PathCheckWords.CHOOSE
                    )
                }
            }
            InstrumentActions(
                buildList {
                    if (!editable ||
                        history != null ||
                        example != PolicySimulationInput(connectionObserved = false) ||
                        port.isNotBlank() ||
                        sourcePort.isNotBlank()
                    ) {
                        add(
                            InstrumentAction(PathCheckWords.CREATE, {
                                history = null
                                example = PolicySimulationInput(connectionObserved = false)
                                port = ""
                                sourcePort = ""
                                editable = true
                                editorOpen = true
                                version = if (state.applied != null) PreviewVersion.APPLIED else PreviewVersion.SAVED
                                showRecorded = false
                                calculated = false
                            }, enabled = true, tag = "simulation_create")
                        )
                    }
                    if (history != null || editable) {
                        add(
                            InstrumentAction(if (editorOpen) PathCheckWords.HIDE_EDITOR else PathCheckWords.EDIT, {
                                editable = true
                                editorOpen = !editorOpen
                                showRecorded = false
                                version = if (state.applied != null) PreviewVersion.APPLIED else PreviewVersion.SAVED
                                calculated = false
                            }, enabled = true, tag = "simulation_edit")
                        )
                    }
                }
            )
            if (history != null || editable) {
                ExpertTag(
                    if (history == null) {
                        PathCheckWords.TAG_NEW
                    } else if (editable) {
                        PathCheckWords.TAG_MODIFIED
                    } else {
                        PathCheckWords.TAG_HISTORY
                    }
                )
            }
            history?.let { flow ->
                Text("${flow.application} → ${flow.destination} · ${flow.protocol}", color = ExpertColors.text)
                if (version == PreviewVersion.RECORDED && policy != null) {
                    RecordedRouteNote(policy.revision, policy != state.applied, editable)
                }
                Text("Наблюдалось: ${flow.decision}", color = ExpertColors.muted, fontSize = 12.sp)
                InstrumentAuxKey(onClick = {
                    showRecorded = version != PreviewVersion.RECORDED || !showRecorded
                    version = PreviewVersion.RECORDED
                    editorOpen = false
                    calculated = false
                }) {
                    Text(
                        if (version == PreviewVersion.RECORDED &&
                            showRecorded
                        ) {
                            "Скрыть путь"
                        } else {
                            PathCheckWords.RECORDED + " · показать путь"
                        }
                    )
                }
            }
            if (history == null && !editable) {
                Text(
                    if (state.connections.isEmpty()) {
                        PathCheckWords.HISTORY_FIRST
                    } else {
                        "Выбери соединение выше. Его исходные данные останутся неизменными."
                    },
                    color = ExpertColors.muted
                )
            }
            if (history != null || editable) {
                if (versions.stages.size > 1) {
                    InstrumentTabs(
                        versions.stages, stage, title = { it.title() },
                        onSelect = { selected ->
                            version = when (selected) {
                                PolicyStage.RUNNING -> PreviewVersion.APPLIED
                                PolicyStage.SAVED -> PreviewVersion.SAVED
                                PolicyStage.DRAFT -> PreviewVersion.DRAFT
                            }
                            showRecorded = false
                            calculated = true
                        }, tag = { "simulation_" + it.name }, reactivateSelected = true
                    )
                } else if (version == PreviewVersion.RECORDED) {
                    InstrumentAuxKey({
                        version = if (state.applied != null) PreviewVersion.APPLIED else PreviewVersion.SAVED
                        showRecorded = false
                        calculated = true
                    }) { Text("Рассчитать по текущей схеме") }
                }
            }
            if (showRecorded && policy != null && unresolvedRecordedNodes.isNotEmpty()) {
                ExpertMessage(
                    "Узлы записанного пути недоступны",
                    "Узлов записи нет в доступной схеме. Подсветка не подтверждена; можно выполнить новый расчёт.", warning = true
                )
            }
            if (history != null && version == PreviewVersion.RECORDED && policy == null) {
                ExpertMessage(
                    "Записанная схема недоступна",
                    MISSING_SNAPSHOT_HINT,
                    warning = true
                )
            }
            if (editorOpen && editable) {
                SimulationNetworkEditor(example.connection, policy, example.connectionObserved) {
                    example = example.copy(connection = it ?: ConnectionNetworkFacts(), connectionObserved = it != null)
                }
                SimulationAddressField(
                    example.domain.orEmpty(),
                    { example = example.copy(domain = it.known()) }, editable, PathCheckWords.DOMAIN
                ) { destination ->
                    example = example.copy(domain = destination.domain, destinationIp = destination.destinationIp)
                    port = destination.destinationPort?.toString().orEmpty()
                    if (port.isNotEmpty()) advanced = true
                }
                NetworkHostField(
                    "IP назначения, если известен",
                    example.destinationIp.orEmpty(), { example = example.copy(destinationIp = it.known()) }, numericOnly = true
                )
                InstrumentField(
                    (example.processPath ?: example.processName).orEmpty(), {
                        example = example.withWindowsProcess(it)
                    }, Modifier.fillMaxWidth().testTag("simulation_process"), label = { Text("Имя или полный путь программы") },
                    singleLine = true, enabled = editable
                )
                ExpertSelect(
                    "Транспорт", listOf(null to "Неизвестен", "tcp" to "TCP", "udp" to "UDP", "icmp" to "ICMP"),
                    example.network, tag = "simulation_transport"
                ) { example = example.copy(network = it) }
                InstrumentAuxKey(
                    onClick = { advanced = !advanced },
                    modifier = Modifier.testTag("simulation_advanced")
                ) { Text(if (advanced) "Скрыть дополнительные данные" else "Дополнительные данные") }
                if (advanced) {
                    InstrumentNumberField(
                        PathCheckWords.PORT,
                        port, { port = it }, 1..65535, blankIsUnknown = true
                    )
                    val protocols = listOf(
                        null to "Неизвестен", "tls" to "TLS", "http" to "HTTP", "quic" to "QUIC", "dns" to "DNS",
                        "ssh" to "SSH", "bittorrent" to "BitTorrent"
                    )
                    ExpertSelect(
                        PathCheckWords.PROTOCOL,
                        protocols +
                            listOfNotNull(
                                example.protocol?.takeIf { value ->
                                    protocols.none { it.first == value }
                                }?.let { it to it }
                            ),
                        example.protocol, tag = "simulation_protocol"
                    ) { example = example.copy(protocol = it) }
                    DestinationCountry(example.geoCountry) {
                        example = example.copy(geoCountry = it)
                    }
                    NetworkHostField(
                        "IP источника, если известен",
                        example.sourceIp.orEmpty(), { example = example.copy(sourceIp = it.known()) }, numericOnly = true
                    )
                    InstrumentNumberField(
                        PathCheckWords.SOURCE_PORT,
                        sourcePort, { sourcePort = it }, 1..65535, blankIsUnknown = true
                    )
                }
            }
            if (invalidNetwork) ExpertMessage("Проверь сеть примера", "Уточни тип подключения, имя сети или слот SIM.", error = true)
            if (invalidPort || invalidSourcePort || invalidAddress) {
                ExpertMessage(
                    "Проверь параметры примера",
                    PathCheckWords.INVALID_EXAMPLE +
                        " Укажи одно имя сайта, IP без маски и порты от 1 до 65535. Пустое поле оставляет признак неизвестным.",
                    error = true
                )
            }
            if (history != null || editable) {
                PathComparisonKey(
                    versions, input,
                    { target, policyAtStage -> ExpertPolicyEditing.targetName(target, state, policyAtStage) },
                    enabled = !invalidPort && !invalidSourcePort && !invalidAddress && !invalidNetwork
                )
            }
            if (history != null || editable) {
                InstrumentCommand(
                    onClick = {
                        if (version == PreviewVersion.RECORDED) {
                            version = if (state.applied != null) PreviewVersion.APPLIED else PreviewVersion.SAVED
                        }
                        if (calculationFailed) retry++
                        showRecorded = false
                        calculated = true
                    }, modifier = Modifier.testTag("simulation_run"),
                    enabled = !invalidPort &&
                        !invalidSourcePort &&
                        !invalidAddress &&
                        !invalidNetwork
                ) { Text(PathCheckWords.RUN) }
            }
        }
        if (calculationFailed) {
            ExpertMessage(
                "Не удалось рассчитать путь",
                "Проверьте пример и схему, затем повторите расчёт.", error = true
            )
        }
        preview?.takeIf { !showRecorded }?.let { result ->
            ExpertPanel("Результат локального расчёта") {
                Text(versions.label(stage), color = ExpertColors.blue)
                Text(
                    when {
                        input.connectionObserved -> input.connection.asObservation().caption()
                        history != null && !editable -> "Сеть подключения не записана"
                        else -> "Сеть примера не задана"
                    },
                    color = ExpertColors.muted
                )
                val labels = remember(policy) {
                    policy?.let { (listOf(it.device) + it.trees).flatMap { tree -> tree.nodes }.associateBy { node -> node.id } }
                }
                when (result.confidence) {
                    PolicyPreviewConfidence.MATCHED -> {
                        val rule = requireNotNull(result.selected).rule
                        val color = if (rule.target.target == PolicyTarget.Block) ExpertColors.red else ExpertColors.green
                        Text(
                            ExpertPolicyEditing.targetName(rule.target.target, state, versions.policy(stage)),
                            color = color,
                            fontSize = 20.sp
                        )
                        if (rule.protected) ExpertTag("Прямой выход запрещён для всей ветки")
                        rule.redirect?.let { redirect ->
                            Text(
                                "Перенаправление: ${redirect.address ?: "исходный адрес"}:${redirect.port ?: "исходный порт"}",
                                color = ExpertColors.muted
                            )
                        }
                        if (result.nodeIds.isEmpty()) Text("Применён путь по умолчанию.", color = ExpertColors.muted)
                    }
                    PolicyPreviewConfidence.INCOMPLETE -> {
                        ExpertMessage(
                            PathCheckWords.INCOMPLETE,
                            "Неизвестная ранняя ветка может изменить результат. Подтверждённый путь не выбран.",
                            warning = true
                        )
                        result.missingFacts.forEach { Text("Нужно уточнить: $it", color = ExpertColors.muted) }
                        ExpertSelect<Int?>(
                            "Возможные ветки",
                            listOf(null to "Выбери ветку для просмотра") + result.candidates.map {
                                val target = ExpertPolicyEditing.targetName(it.rule.target.target, state, versions.policy(stage))
                                it.ruleIndex to possibleRouteLabel(it, target) { id -> labels?.get(id)?.title }
                            },
                            candidateIndex, tag = "simulation_candidate"
                        ) { candidateIndex = it }
                        selectedCandidate?.let { candidate ->
                            Text(
                                if (candidate.match.result == PolicyMatchResult.UNKNOWN) {
                                    "Условия этой ветки известны не полностью."
                                } else {
                                    "Условия этой ветки совпали, но более ранняя неизвестная ветка может изменить выбор."
                                },
                                color = ExpertColors.amber
                            )
                            candidate.match.missingFacts.forEach { Text("Для этой ветки нужно: $it", color = ExpertColors.muted) }
                        }
                    }
                    PolicyPreviewConfidence.NO_MATCH ->
                        ExpertMessage(PathCheckWords.NO_MATCH, "Подтверждённый путь не найден.", warning = true)
                    PolicyPreviewConfidence.INVALID ->
                        result.errors.forEach { ExpertMessage(PathCheckWords.INVALID, it, error = true) }
                }
                RouteDecisionButton(result) { id -> labels?.get(id)?.title }
            }
        }
        policy?.takeIf { recordedPathAvailable || !showRecorded && preview != null }?.let { selectedPolicy ->
            ExpertPanel(
                if (showRecorded) {
                    PathCheckWords.RECORDED
                } else if (selectedCandidate != null) {
                    "Возможная ветка · не подтверждена"
                } else {
                    versions.label(stage)
                }
            ) {
                if (showRecorded && pathIds.isEmpty()) {
                    Text(
                        "Узлы пути не переданы ядром. Подсветка недоступна.",
                        color = ExpertColors.muted
                    )
                }
                val scopes = (listOf(PolicyScope.Device) + selectedPolicy.trees.map { it.scope }).distinct()
                ExpertSelect(
                    "Участок пути",
                    scopes.map { it to ExpertPolicyEditing.scopeName(it, state) },
                    shownScope,
                    tag = "simulation_scope"
                ) {
                    shownScope = it
                }
                val graphState = state.copy(draft = selectedPolicy, selectedScope = shownScope)
                ExpertGraph(
                    ExpertPolicyEditing.tree(selectedPolicy, shownScope), graphState,
                    Modifier.fillMaxWidth().height(380.dp),
                    highlightedNodeIds = shownNodes,
                    highlightedRoot = !showRecorded &&
                        (preview?.confidence == PolicyPreviewConfidence.MATCHED || selectedCandidate != null),
                    highlightedDefaultTarget = !showRecorded &&
                        (
                            preview?.confidence == PolicyPreviewConfidence.MATCHED &&
                                preview?.nodeIds?.isEmpty() == true ||
                                selectedCandidate?.rule?.nodeIds?.isEmpty() == true
                            ),
                    possiblePath = selectedCandidate != null
                )
                if (!showRecorded && preview?.confidence == PolicyPreviewConfidence.MATCHED) {
                    preview?.scopes
                        .orEmpty().distinct().forEach { scope ->
                            InstrumentAuxKey(onClick = {
                                onIntent(ExpertIntent.SelectScope(scope))
                                openRoutes()
                            }) {
                                Text("Редактировать: ${ExpertPolicyEditing.scopeName(scope, state)}")
                            }
                        }
                }
            }
        }
    }
}

internal fun ExpertConnection.historyRow(current: ExpertConnection? = null) =
    RecordedFlow(
        copy(inspection = null), id, application,
        recordedEndpoint(destination, destinationPort),
        network ?: protocol, startedAtMs, active,
        current?.let { it.id == id && it.identity == identity } == true,
        listOfNotNull(
            domain, destinationIp, sourceIp, sourcePort?.toString(), processName,
            processPath, sniffedProtocol, decision
        )
    )

private fun String.known(): String? = trim().takeIf(String::isNotBlank)

private fun validPreviewIp(value: String?): Boolean = SimulationAddress.literal(value)
