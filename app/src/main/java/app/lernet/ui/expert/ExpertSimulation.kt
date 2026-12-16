package app.lernet.ui.expert

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.transfer.TransferBundle
import app.lernet.engine.policy.ExpertConnectionObservation
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.text.UserText
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyMatchResult
import app.lernet.routing.policy.PolicyPathVersions
import app.lernet.routing.policy.PolicyPreviewConfidence
import app.lernet.routing.policy.PolicyRoutePreview
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.PolicyStage
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.SimulationAddress
import app.lernet.ui.components.PanelCard
import app.lernet.ui.controls.ChoiceSheet
import app.lernet.ui.controls.DestinationCountry
import app.lernet.ui.controls.InstrumentAction
import app.lernet.ui.controls.InstrumentActions
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentNumberField
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.LightGuide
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
import app.lernet.ui.routes.AppSelectionField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class SimulationInputSource(val label: Int) {
    HISTORY(R.string.expert_simulation_history),
    MODIFIED(R.string.expert_simulation_modified),
    NEW(R.string.expert_simulation_new),
}

private fun ExpertConnectionObservation.recordedInput() = PolicySimulationInput(
    domain = domain, destinationIp = destinationIp, sourceIp = sourceIp,
    processName = processName, packageName = packageNames.singleOrNull(),
    network = network, protocol = sniffedProtocol, destinationPort = destinationPort,
    sourcePort = sourcePort, geoCountry = geoCountry,
    connection = physicalNetwork ?: ConnectionNetworkFacts(), connectionObserved = physicalNetwork != null,
)

@Composable
internal fun ExpertSimulation(
    runtime: ExpertRuntimeState,
    bundle: TransferBundle,
    initialConnection: ExpertConnectionObservation? = null,
    historicalPath: Boolean = false,
    requestId: Long = 0,
    memory: ExpertFormMemory = remember { ExpertFormMemory() },
) {
    val versions = remember(runtime.appliedPolicy, runtime.appliedProgram, runtime.saved, runtime.draft, bundle) {
        PolicyPathVersions(runtime.appliedPolicy, runtime.saved, runtime.draft, runtime.appliedProgram, RoutePlatform.ANDROID) {
            PolicyMigration.inventory(bundle)
        }
    }
    var requested by memory.rememberField<PolicyStage?> { null }
    val source = requested?.takeIf { it in versions.stages } ?: versions.current
    var domain by memory.rememberField { "" }
    var address by memory.rememberField { "" }
    var packageName by memory.rememberField { "" }
    var processName by memory.rememberField { "" }
    var country by memory.rememberField { "" }
    var port by memory.rememberField { "" }
    var network by memory.rememberField<String?> { null }
    var connectionFacts by memory.rememberField { ConnectionNetworkFacts() }
    var networkObserved by memory.rememberField { false }
    var preview by memory.preview
    var busy by remember { mutableStateOf(false) }
    var inputSource by memory.rememberField { SimulationInputSource.HISTORY }
    var editorOpen by memory.rememberField { false }
    var historyOpen by remember(runtime.historyChange) { mutableStateOf(false) }
    var loadedHistoryChange by memory.rememberField { runtime.historyChange }
    var history by memory.rememberField { initialConnection?.copy(inspection = null) }
    var protocol by memory.rememberField<String?> { null }
    var sourceIp by memory.rememberField { "" }
    var sourcePort by memory.rememberField { "" }
    var failure by remember { mutableStateOf<String?>(null) }
    var loadedInitial by memory.rememberField<String?> { null }
    var showHistoryPath by memory.rememberField { historicalPath }
    val scope = rememberCoroutineScope()
    val input = PolicySimulationInput(
        domain = domain.trim().ifBlank { null }, destinationIp = address.trim().ifBlank { null },
        sourceIp = sourceIp.trim().ifBlank { null }, processName = processName.trim().ifBlank { null },
        packageName = packageName.trim().ifBlank { null }, network = network, protocol = protocol,
        destinationPort = port.toIntOrNull(), sourcePort = sourcePort.toIntOrNull(), geoCountry = country.trim().ifBlank { null },
        connection = connectionFacts, connectionObserved = networkObserved
    )
    fun fill(value: PolicySimulationInput) {
        domain = value.domain.orEmpty()
        address = value.destinationIp.orEmpty()
        packageName = value.packageName.orEmpty()
        processName = value.processName.orEmpty()
        country = value.geoCountry.orEmpty()
        port = value.destinationPort?.toString().orEmpty()
        network = value.network
        connectionFacts = value.connection
        networkObserved = value.connectionObserved
        protocol = value.protocol
        sourceIp = value.sourceIp.orEmpty()
        sourcePort = value.sourcePort?.toString().orEmpty()
        preview = null
        failure = null
    }
    fun load(connection: ExpertConnectionObservation) {
        history = connection.copy(inspection = null)
        editorOpen = false
        showHistoryPath = false
        inputSource = SimulationInputSource.HISTORY
        fill(connection.recordedInput())
    }
    val cleared = loadedHistoryChange != runtime.historyChange &&
        history?.let { recorded ->
            runtime.connections.none { it.identity == recorded.identity && it.id == recorded.id }
        } == true
    LaunchedEffect(runtime.historyChange, initialConnection?.id, initialConnection?.identity, historicalPath, requestId) {
        if (cleared) {
            val recorded = history?.recordedInput()
            history = null
            showHistoryPath = false
            if (inputSource == SimulationInputSource.HISTORY || recorded == null) {
                fill(PolicySimulationInput(connectionObserved = false))
            } else {
                val typedPort = port
                val typedSource = sourcePort
                fill(input.withoutRecordedValues(recorded))
                if (input.destinationPort == null) port = typedPort
                if (input.sourcePort == null) sourcePort = typedSource
                inputSource = SimulationInputSource.NEW
            }
        }
        loadedHistoryChange = runtime.historyChange
        initialConnection?.let {
            val key = "${it.identity}:${it.id}:$historicalPath:$requestId"
            if (loadedInitial != key) {
                load(it)
                loadedInitial = key
                showHistoryPath = historicalPath
            }
        }
    }
    if (cleared) return
    val policy = versions.policy(source)
    val inputKey = listOf(policy, source, runtime.appliedProgram, bundle, input, port, sourcePort)
    val latestInputKey by rememberUpdatedState(inputKey)
    LaunchedEffect(inputKey) {
        if (memory.simulationInputs != inputKey) {
            preview = null
            failure = null
        }
        memory.simulationInputs = inputKey
    }
    val validNetwork = connectionFacts.validSimulationNetwork()
    val validPort = SimulationAddress.port(port)
    val validSourcePort = SimulationAddress.port(sourcePort)
    val validAddresses = SimulationAddress.domain(domain) && numericIpOrEmpty(address) && numericIpOrEmpty(sourceIp)
    val inputLocked = busy || inputSource == SimulationInputSource.HISTORY
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ExpertHint(R.string.expert_simulation_hint)
        InstrumentActions(
            listOf(
                InstrumentAction(
                    stringResource(
                        if (editorOpen) R.string.expert_simulation_hide_editor else R.string.expert_simulation_edit_parameters
                    ),
                    {
                        if (inputSource == SimulationInputSource.HISTORY) history?.let { load(it) }
                        inputSource = if (history == null) SimulationInputSource.NEW else SimulationInputSource.MODIFIED
                        editorOpen = !editorOpen
                        showHistoryPath = false
                        preview = null
                    }, enabled = !busy && (history != null || inputSource == SimulationInputSource.NEW), tag = "simulation_edit"
                ),
                InstrumentAction(stringResource(R.string.expert_simulation_create_example), {
                    inputSource = SimulationInputSource.NEW
                    history = null
                    editorOpen = true
                    showHistoryPath = false
                    fill(PolicySimulationInput(connectionObserved = false))
                }, enabled = !busy, tag = "simulation_create"),
            )
        )
        if (inputSource != SimulationInputSource.NEW || runtime.connections.isNotEmpty()) {
            InstrumentKey({ historyOpen = true }, Modifier.fillMaxWidth().testTag("simulation_history"), enabled = !busy) {
                Text(
                    history?.let {
                        "${it.application ?: stringResource(R.string.expert_unknown_app)} → " +
                            recordedEndpoint(it.destination, it.destinationPort)
                    }
                        ?: stringResource(R.string.expert_simulation_choose_history)
                )
            }
            history?.let { observation ->
                PanelCard {
                    Text(
                        stringResource(R.string.expert_simulation_recorded_path),
                        style = MaterialTheme.typography.titleSmall
                    )
                    val historic = runtime.recordedPolicy(observation)
                    val known = historic != null &&
                        (
                            observation.identity == null ||
                                runtime.policyHistory.pathKnown(observation.identity, observation.policyRevision, observation.nodeIds)
                            )
                    Text("${observation.application ?: stringResource(R.string.expert_unknown_app)} → ${observation.destination}")
                    Text(observation.network ?: stringResource(R.string.expert_value_unknown), style = MaterialTheme.typography.bodySmall)
                    if (!known) {
                        ExpertHint(R.string.expert_simulation_historical_limit)
                    } else {
                        RecordedRouteNote(
                            requireNotNull(historic).revision, historic != runtime.appliedPolicy,
                            inputSource == SimulationInputSource.MODIFIED
                        )
                    }
                    InstrumentAuxKey({
                        val reveal = !showHistoryPath
                        showHistoryPath = reveal
                        if (reveal) editorOpen = false
                        preview = null
                    }, enabled = known && !busy) {
                        Text(
                            stringResource(
                                if (showHistoryPath) R.string.expert_flow_hide_path else R.string.expert_simulation_recorded_path
                            )
                        )
                    }
                    if (showHistoryPath && historic != null && known) {
                        if (observation.nodeIds.isEmpty()) {
                            Text(
                                "Ядро не передало узлы пути. Здесь показана схема целиком.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        val trees = (listOf(historic.device) + historic.trees)
                            .filter { it.scope == PolicyScope.Device || it.nodes.any { node -> node.id in observation.nodeIds } }
                        trees.forEach { tree ->
                            Text(scopeTitle(tree.scope, bundle), style = MaterialTheme.typography.titleSmall)
                            ExpertGraph(
                                tree, bundle, historic, emptySet(), {}, {}, {}, { _, _ -> }, {},
                                Modifier.fillMaxWidth().height(340.dp), highlightedNodes = observation.nodeIds.toSet(),
                                highlightedChannels = setOfNotNull(observation.exit?.channelId),
                                highlightRoot = observation.nodeIds.isNotEmpty(), readOnly = true
                            )
                        }
                    }
                }
            }
        }
        if (history == null && inputSource == SimulationInputSource.HISTORY) ExpertHint(R.string.expert_simulation_history_first)
        if (history != null || inputSource != SimulationInputSource.HISTORY) {
            if (versions.stages.size > 1) {
                InstrumentTabs(
                    versions.stages, source,
                    title = { it.title() },
                    onSelect = {
                        requested = if (it == versions.current) null else it
                        showHistoryPath = false
                    },
                    tag = { "simulation_" + it.name }, enabled = { !busy }, reactivateSelected = true
                )
            }
            Text(
                versions.label(source), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("simulation_version")
            )
        }
        if (editorOpen) {
            Text(stringResource(inputSource.label), style = MaterialTheme.typography.titleSmall)
            if (!inputLocked) {
                SimulationNetworkEditor(connectionFacts, policy, networkObserved) {
                    connectionFacts = it ?: ConnectionNetworkFacts()
                    networkObserved = it != null
                }
            }
            SimulationAddressField(
                domain, { domain = it }, !inputLocked,
                stringResource(R.string.expert_simulation_domain)
            ) { destination ->
                domain = destination.domain.orEmpty()
                address = destination.destinationIp.orEmpty()
                port = destination.destinationPort?.toString().orEmpty()
            }
            NetworkHostField(
                stringResource(R.string.expert_simulation_ip),
                address, { address = it }, numericOnly = true, enabled = !inputLocked
            )
            SimulationField(packageName, { packageName = it }, R.string.expert_simulation_package, inputLocked)
            SimulationField(processName, { processName = it }, R.string.expert_simulation_process, inputLocked)
            if (!inputLocked) {
                AppSelectionField(listOfNotNull(packageName.takeIf { it.isNotBlank() }), single = true) {
                    packageName = it.singleOrNull().orEmpty()
                }
                DestinationCountry(country.ifBlank { null }) { country = it.orEmpty() }
            } else {
                val countryTitle = country.ifBlank { stringResource(R.string.expert_value_unknown) }
                Text(stringResource(R.string.expert_simulation_country) + ": " + countryTitle)
            }
            NetworkHostField(
                stringResource(R.string.expert_simulation_source_ip),
                sourceIp, { sourceIp = it }, numericOnly = true, enabled = !inputLocked
            )
            InstrumentNumberField(
                stringResource(R.string.expert_simulation_source_port),
                sourcePort, { sourcePort = it }, 1..65535, blankIsUnknown = true, enabled = !inputLocked
            )
            SimulationChoice(
                protocol, { protocol = it }, R.string.expert_simulation_protocol,
                listOf(null, "tls", "http", "quic", "dns", "ssh", "bittorrent"), inputLocked
            )
            ExpertHint(R.string.expert_simulation_country_hint)
            InstrumentNumberField(
                stringResource(R.string.expert_simulation_port),
                port, { port = it }, 1..65535, blankIsUnknown = true, enabled = !inputLocked
            )
            SimulationChoice(
                network,
                { network = it },
                R.string.expert_flow_transport_label,
                listOf(null, "tcp", "udp", "icmp"),
                inputLocked
            )
        }
        if (!validNetwork) Text(stringResource(R.string.expert_simulation_invalid_network), color = MaterialTheme.colorScheme.error)
        if (!editorOpen && (!validPort || !validSourcePort || !validAddresses)) {
            Text(
                stringResource(R.string.expert_simulation_invalid_example), color = MaterialTheme.colorScheme.error,
            )
        }
        if (history != null || inputSource != SimulationInputSource.HISTORY) {
            PathComparisonKey(
                versions, input,
                { target, policyAtStage -> targetTitle(target, bundle, policyAtStage) }, Modifier.fillMaxWidth(),
                enabled = validPort && validSourcePort && validAddresses && validNetwork && !busy
            )
        }
        if (history != null || inputSource != SimulationInputSource.HISTORY) {
            InstrumentCommand(
                onClick = {
                    showHistoryPath = false
                    val selectedPolicy = policy
                    busy = true
                    failure = null
                    scope.launch {
                        try {
                            val calculated = withContext(Dispatchers.Default) {
                                versions.calculate(source, input)
                            }
                            if (latestInputKey == inputKey) {
                                preview = selectedPolicy to calculated
                            } else {
                                failure = "Схема изменилась во время расчёта. Проверь путь ещё раз."
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            failure = UserText.of(error, "Не удалось разобрать путь")
                        } finally {
                            busy = false
                        }
                    }
                }, enabled = validPort && validSourcePort && validAddresses && validNetwork && !busy,
                modifier = Modifier.fillMaxWidth().testTag("simulation_run")
            ) {
                Text(stringResource(if (busy) R.string.expert_simulation_busy else R.string.expert_simulation_run))
            }
        }
        failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        preview?.takeIf { memory.simulationInputs == inputKey && !showHistoryPath }?.let { (checkedPolicy, result) ->
            Text(
                when {
                    networkObserved -> input.connection.asObservation().caption()
                    inputSource == SimulationInputSource.HISTORY -> "Сеть подключения не записана"
                    else -> "Сеть примера не задана"
                },
                modifier = Modifier.testTag("simulation_result_network"), style = MaterialTheme.typography.labelLarge
            )
            ExpertPreview(result, checkedPolicy, bundle, versions.label(source))
            ExpertSimulationPath(result, checkedPolicy, bundle)
        }
        if (historyOpen) {
            val unknown = stringResource(R.string.expert_unknown_app)
            RecordedFlowPicker(
                stringResource(R.string.expert_simulation_choose_history),
                capture = { runtime.connections.map { it.historyRow(unknown, history) } },
                partial = runtime.connectionHistoryTruncated, dismiss = { historyOpen = false },
            ) { choice ->
                load(choice)
                historyOpen = false
            }
        }
    }
}

internal fun ExpertConnectionObservation.historyRow(unknown: String, current: ExpertConnectionObservation? = null) =
    RecordedFlow(
        copy(inspection = null), id, application ?: unknown,
        recordedEndpoint(destination, destinationPort),
        network ?: protocol, startedAtMs, active,
        current?.let { it.id == id && it.identity == identity } == true,
        listOfNotNull(
            domain, destinationIp, sourceIp, sourcePort?.toString(),
            processName, sniffedProtocol, decision
        ) + packageNames
    )

@Composable
private fun SimulationField(value: String, onChange: (String) -> Unit, label: Int, busy: Boolean) {
    InstrumentField(
        value, onChange, label = { Text(stringResource(label)) }, singleLine = true,
        enabled = !busy, modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun ExpertPreview(preview: PolicyRoutePreview, policy: NetworkPolicy, bundle: TransferBundle, stageLabel: String) {
    PanelCard {
        val title = when (preview.confidence) {
            PolicyPreviewConfidence.MATCHED -> R.string.expert_simulation_matched
            PolicyPreviewConfidence.INCOMPLETE -> R.string.expert_simulation_incomplete
            PolicyPreviewConfidence.NO_MATCH -> R.string.expert_simulation_no_match
            PolicyPreviewConfidence.INVALID -> R.string.expert_simulation_invalid
        }
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        Text(stageLabel, style = MaterialTheme.typography.labelSmall)
        preview.errors.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
        if (preview.missingFacts.isNotEmpty()) {
            Text(stringResource(R.string.expert_simulation_missing, preview.missingFacts.joinToString(", ")))
        }
        val names = (listOf(policy.device) + policy.trees).flatMap { it.nodes }.associateBy { it.id }
        RouteDecisionButton(preview) { id -> names[id]?.title }
        preview.selected?.let { selected ->
            selected.rule.nodeIds.forEach { Text(names[it]?.title?.ifBlank { stringResource(R.string.expert_rule_unnamed) } ?: it) }
            if (selected.rule.nodeIds.isEmpty()) Text(stringResource(R.string.expert_simulation_default))
            val color = if (selected.rule.target.target == PolicyTarget.Block) {
                MaterialTheme.colorScheme.error
            } else {
                LightGuide.success
            }
            Text(targetTitle(selected.rule.target.target, bundle, policy), style = MaterialTheme.typography.titleSmall, color = color)
            if (selected.rule.protected) ExpertHint(R.string.expert_rule_protected)
            selected.rule.redirect?.let {
                Text(
                    "Назначение · " + listOfNotNull(it.address, it.port?.let { port -> "порт $port" }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun SimulationChoice(
    value: String?,
    onChange: (String?) -> Unit,
    label: Int,
    choices: List<String?>,
    disabled: Boolean,
) {
    Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (choices + value).distinct().forEach { option ->
            InstrumentChoice(
                value == option, { onChange(option) }, enabled = !disabled,
                label = { Text(option?.uppercase() ?: stringResource(R.string.expert_simulation_unknown)) }
            )
        }
    }
}

internal fun numericIpOrEmpty(raw: String): Boolean = SimulationAddress.literal(raw)

@Composable
private fun ExpertSimulationPath(
    result: PolicyRoutePreview,
    policy: NetworkPolicy,
    bundle: TransferBundle,
) {
    var candidateIndex by remember(result) { mutableIntStateOf(0) }
    val candidate = result.selected ?: result.candidates.getOrNull(candidateIndex)
    if (candidate == null) return
    PanelCard {
        Text(
            stringResource(
                if (result.selected == null) {
                    R.string.expert_simulation_possible_path
                } else {
                    R.string.expert_simulation_confirmed_path
                }
            ),
            style = MaterialTheme.typography.titleMedium
        )
        if (result.selected == null) {
            var choose by remember(result) { mutableStateOf(false) }
            InstrumentAuxKey({ choose = true }, Modifier.fillMaxWidth().testTag("possible_branches")) {
                Text("Возможные ветки · ${candidateIndex + 1} из ${result.candidates.size}")
            }
            val labels = remember(policy) { (listOf(policy.device) + policy.trees).flatMap { it.nodes }.associateBy { it.id } }
            if (choose) {
                val choices = result.candidates.mapIndexed { index, option ->
                    val target = targetTitle(option.rule.target.target, bundle, policy)
                    index.toString() to possibleRouteLabel(option, target) { labels[it]?.title }
                }
                ChoiceSheet(
                    "Возможные ветки", choices, { choose = false },
                    chosen = candidateIndex.toString()
                ) { key ->
                    candidateIndex = key.toInt()
                    choose = false
                }
            }
            Text(
                possibleRouteLabel(
                    candidate,
                    targetTitle(candidate.rule.target.target, bundle, policy)
                ) { labels[it]?.title },
                style = MaterialTheme.typography.titleSmall
            )
            if (candidate.match.result == PolicyMatchResult.UNKNOWN) {
                Text(stringResource(R.string.expert_simulation_step_unknown, candidate.match.missingFacts.joinToString(", ")))
            } else {
                Text("Условия подходят, но выше есть ветка с неизвестными данными.")
            }
        }
        val trees = (listOf(policy.device) + policy.trees).filter { it.scope in candidate.rule.scopes || it.scope == PolicyScope.Device }
        trees.forEach { tree ->
            Text(scopeTitle(tree.scope, bundle), style = MaterialTheme.typography.titleSmall)
            ExpertGraph(
                tree, bundle, policy, emptySet(), {}, {}, {}, { _, _ -> }, {},
                Modifier.fillMaxWidth().height(340.dp), highlightedNodes = candidate.rule.nodeIds.toSet(),
                highlightedChannels = candidate.rule.target.channelPath.toSet(), highlightRoot = true, readOnly = true
            )
        }
        Text(targetTitle(candidate.rule.target.target, bundle, policy), style = MaterialTheme.typography.titleSmall)
    }
}
