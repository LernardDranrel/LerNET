package app.lernet.ui.controls

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.config.model.DisplayNames
import app.lernet.routing.ConditionKind
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.PatternSign
import app.lernet.routing.RoutePatterns
import app.lernet.routing.RoutePlatform
import app.lernet.routing.TransportNetwork
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyPreviewConfidence
import app.lernet.routing.policy.PolicyProgram
import app.lernet.routing.policy.PolicyRoutePreview
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.RouteTestSeries
import app.lernet.routing.policy.VpnEntryDecision
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class PcbProbeResult(val preview: PolicyRoutePreview, val run: Int, val address: String? = null) {
    /** Don't draw a packet on traces it will not reach. A separate readout retains the hypothetical path. */
    val onBoard: PcbProbeResult? get() = takeIf { preview.beforeBoard == null }
}
private data class ProbeRequest(val draft: RouteTestSeries.Draft, val revision: PcbProbeRevision?)
private data class ProbeSeries(
    val rows: List<RouteTestSeries.Result>,
    val revision: PcbProbeRevision?,
    val previous: Map<PolicySimulationInput, String>,
)

fun PolicyTree.boardNetworks() = nodes.flatMap { rule ->
    rule.conditions.blocks.filter { it.kind == ConditionKind.CONNECTION_NETWORK }
        .mapNotNull { it.connection?.takeIf(ConnectionNetworkSelector::valid) }
}.distinct().sortedBy(ConnectionNetworkSelector::caption)

fun packetOwners(nodes: Collection<PolicyNode>, platform: RoutePlatform): List<String> {
    val kind = if (platform == RoutePlatform.ANDROID) ConditionKind.APP else ConditionKind.PROCESS
    return nodes.flatMap { it.conditions.blocks }.filter { it.kind == kind }.flatMap { it.values }
        .map(PatternSign::body).filter(String::isNotBlank).distinct().sorted()
}

/** Scope this to the board owner. Neither destinations nor compiled rules go to disk. */
class PcbProbeMemory {
    internal var text = ""
    internal var country = ""
    internal var transport = ""
    internal var owner = ""
    internal var network: ConnectionNetworkSelector? = null
    internal var last: Map<PolicySimulationInput, PolicyRoutePreview> = emptyMap()
    internal var labels: Map<PolicySimulationInput, String> = emptyMap()
    var selected: String? = null
        internal set

    internal fun clear() {
        text = ""
        country = ""
        transport = ""
        owner = ""
        network = null
        last = emptyMap()
        labels = emptyMap()
        selected = null
    }
}

@Composable
fun PcbPacketDialog(
    networks: List<ConnectionNetworkSelector>,
    compile: () -> PolicyProgram,
    onResult: (PolicyRoutePreview) -> Unit,
    onDismiss: () -> Unit,
    memory: PcbProbeMemory = remember { PcbProbeMemory() },
    platform: RoutePlatform? = null,
    knownOwners: List<String> = emptyList(),
    catalog: PcbProbeCatalog? = null,
    onClear: () -> Unit = {},
) {
    var destination by remember { mutableStateOf(memory.text) }
    var country by remember { mutableStateOf(memory.country) }
    var selector by remember { mutableStateOf(memory.network) }
    var transport by remember { mutableStateOf(memory.transport) }
    var owner by remember { mutableStateOf(memory.owner) }
    var options by remember { mutableStateOf(false) }
    var countryOpen by remember { mutableStateOf(false) }
    var ownerOpen by remember { mutableStateOf(false) }
    val exceptions = catalog?.vpn?.takeIf { it.platform == platform }?.applications.orEmpty()
    var exceptionOpen by remember(exceptions) { mutableStateOf(false) }
    val ownerError = remember(owner, platform, exceptions) {
        when {
            owner.isBlank() || owner in exceptions -> null
            platform == RoutePlatform.WINDOWS && !RoutePatterns.processFileName(owner) && !RoutePatterns.processPath(owner) ->
                "Укажите имя файла или полный путь без кавычек, например C:\\Work\\Mail.exe"
            platform == RoutePlatform.ANDROID &&
                (
                    owner.trim().startsWith('!') ||
                        RoutePatterns.token(ConditionKind.APP, owner.trim()) != owner.trim()
                    ) ->
                "Укажите имя пакета, например com.example.mail"
            else -> null
        }
    }
    var failed by remember { mutableStateOf(false) }
    var networkOpen by remember { mutableStateOf(false) }
    var request by remember { mutableStateOf<ProbeRequest?>(null) }
    var results by remember { mutableStateOf<ProbeSeries?>(null) }
    var changedDuringRun by remember { mutableStateOf(false) }
    val current by rememberUpdatedState(catalog?.revision)
    val choose by rememberUpdatedState(onResult)
    fun reveal(row: RouteTestSeries.Result, expected: PcbProbeRevision?) {
        if (expected != current) {
            results = null
            changedDuringRun = true
            return
        }
        val matchedOwner = when (row.preview.beforeBoard) {
            VpnEntryDecision.DIRECT_PROGRAM -> row.destination.input.processName
            VpnEntryDecision.EXCLUDED_PACKAGE -> row.destination.input.packageName
            else -> null
        }
        memory.selected = listOfNotNull(row.destination.label, matchedOwner).joinToString(" · ")
        choose(row.preview)
    }
    var changesOnly by remember { mutableStateOf(false) }
    val draft = remember(destination, selector, country, transport, owner, platform) {
        val facts = selector?.let { ConnectionNetworkFacts(it.transport, it.ssid, it.adapter, it.profile, it.simSlot, it.subscription) }
        RouteTestSeries.parse(
            destination,
            PolicySimulationInput(
                geoCountry = country.takeIf { it.length == 2 },
                network = transport.takeIf(String::isNotBlank),
                packageName = owner.trim().takeIf { platform == RoutePlatform.ANDROID && it.isNotBlank() },
                connection = facts ?: ConnectionNetworkFacts(), connectionObserved = facts != null
            )
                .withWindowsProcess(owner.takeIf { platform == RoutePlatform.WINDOWS })
        )
    }
    LaunchedEffect(request) {
        val input = request ?: return@LaunchedEffect
        val before = memory.last
        val list = try {
            withContext(Dispatchers.Default) { RouteTestSeries.run(compile(), input.draft, before, input.revision?.vpn) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
            request = null
            return@LaunchedEffect
        }
        if (current != input.revision) {
            changedDuringRun = true
            request = null
            return@LaunchedEffect
        }
        val previous = memory.labels
        memory.text = destination
        memory.country = country
        memory.network = selector
        memory.owner = if (platform == RoutePlatform.WINDOWS) owner else owner.trim()
        memory.transport = transport
        memory.last = list.associate { it.destination.input to it.preview }
        memory.labels = list.associate { it.destination.input to probeStatus(it.preview, catalog) }
        request = null
        if (list.size == 1 && list.single().previous == null) {
            reveal(list.single(), input.revision)
        } else {
            changesOnly = false
            results = ProbeSeries(list, input.revision, previous)
        }
    }
    val series = results
    val expired = series != null && series.revision != current
    val list = if (expired) null else series?.rows
    val editing = request == null
    val networkChanged = selector?.let { it !in networks } == true
    InstrumentDialog(
        onDismiss, title = { Text(if (list == null) "Тест пути" else "Пути пакетов") }, text = {
            val scroll = key(list != null, changesOnly) { rememberScrollState() }
            Column(Modifier.fillMaxWidth().verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                if (list != null) {
                    val changed = list.count { it.changed }
                    val compared = list.count { it.previous != null }
                    val summary = when {
                        compared == 0 -> "Адресов в тесте · " + list.size
                        changed == 0 -> "Без изменений · " + compared
                        else -> "Изменений · " + changed + " из " + compared
                    }
                    Text(
                        summary,
                        style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("pcb-series-summary")
                    )
                    if (compared in 1 until list.size) {
                        Text(
                            "Впервые в тесте · " + (list.size - compared), style = MaterialTheme.typography.bodyMedium,
                            color = LightGuide.muted, modifier = Modifier.testTag("pcb-series-new")
                        )
                    }
                    Text(
                        if (compared == 0) {
                            "Выберите адрес, чтобы открыть результат на плате. После правки правил повторите тест для сравнения."
                        } else {
                            "Сравнение с предыдущим тестом для тех же адресов и свойств пакета."
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (changed > 0) {
                        InstrumentAuxKey(
                            { changesOnly = !changesOnly },
                            Modifier.fillMaxWidth().testTag("pcb-series-filter")
                        ) {
                            Text(if (changesOnly) "Показать все" else "Только изменения · " + changed)
                        }
                    }
                    list.forEachIndexed { index, item ->
                        if (!changesOnly || item.changed) {
                            ProbeLine(
                                index, item, compared > 0, catalog,
                                series?.previous?.get(item.destination.input)
                            ) { reveal(item, series?.revision) }
                        }
                    }
                } else {
                    if (expired || changedDuringRun) {
                        Text(
                            "Изменились условия теста. Проверьте путь ещё раз.", color = LightGuide.warning,
                            modifier = Modifier.testTag("pcb-probe-stale")
                        )
                    }
                    if (networkChanged) {
                        Text(
                            "В правилах больше нет сети «" + selector?.caption().orEmpty() + "».",
                            color = LightGuide.warning, style = MaterialTheme.typography.bodyMedium
                        )
                        InstrumentAuxKey({ selector = null }, Modifier.fillMaxWidth().testTag("pcb-network-stale"), enabled = editing) {
                            Text("Сбросить выбор сети")
                        }
                    }
                    if (failed) {
                        Text(
                            "Не удалось рассчитать путь. Проверьте схему или повторите тест.", color = LightGuide.problem,
                            modifier = Modifier.testTag("pcb-probe-failed")
                        )
                    }
                    Text(
                        "До 32 адресов, по одному в строке. Можно указать порт и уже известный IP. Расчёт без запросов к сайтам и DNS.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (catalog?.vpn != null) {
                        Text(
                            "Обычный VPN · учитываются правила DNS, локальные адреса и исключения.",
                            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                        )
                    }
                    InstrumentField(
                        destination, { destination = it }, Modifier.fillMaxWidth().testTag("pcb-probe-destination"),
                        enabled = editing, label = { Text("Домен или IP назначения") }, minLines = 2, maxLines = 5,
                        placeholder = { Text("example.org:443 = 192.0.2.1\n[2001:db8::1]:80") },
                        isError = draft.error != null, validationMessage = draft.error,
                        supportingText = {
                            Text(
                                draft.error ?: if (destination.isBlank()) {
                                    "Можно проверить только свойства пакета"
                                } else {
                                    "Адресов в тесте · " + draft.rows.size
                                }
                            )
                        }
                    )
                    val details = listOf(transport.uppercase(), owner.trim(), country, selector?.caption().orEmpty())
                        .filter(String::isNotBlank).joinToString(" · ")
                    InstrumentAuxKey({ options = !options }, Modifier.fillMaxWidth().testTag("pcb-probe-options"), enabled = editing) {
                        Text(
                            if (options) "Свернуть свойства" else details.ifBlank { "Свойства пакета" } + " ▾",
                            maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (exceptions.isNotEmpty()) {
                        InstrumentAuxKey(
                            { exceptionOpen = true }, Modifier.fillMaxWidth().testTag("pcb-probe-exceptions"),
                            enabled = editing
                        ) { Text("Выбрать из исключений VPN · " + exceptions.size) }
                        if (exceptionOpen) {
                            ChoiceSheet(
                                "Исключения VPN",
                                exceptions.mapIndexed { i, value -> i.toString() to value }, { exceptionOpen = false },
                                chosen = exceptions.indexOf(owner).takeIf { it >= 0 }?.toString()
                            ) { key ->
                                key.toIntOrNull()?.let { exceptions.getOrNull(it) }?.let { owner = it }
                                exceptionOpen = false
                            }
                        }
                    }
                    if (!options && ownerError != null) {
                        Text(
                            ownerError, style = MaterialTheme.typography.bodySmall,
                            color = LightGuide.problem
                        )
                    }
                    if (options) {
                        Text("Транспорт", style = MaterialTheme.typography.labelLarge)
                        InstrumentTabs(
                            listOf("") + TransportNetwork.values, transport, { it.uppercase().ifEmpty { "Не задан" } },
                            { transport = it }, tag = { "pcb-probe-transport-" + it }, enabled = { editing }, wrapWhenNarrow = true
                        )
                        if (platform != null) {
                            val label = if (platform == RoutePlatform.ANDROID) "Пакет приложения" else "Имя или путь программы"
                            InstrumentField(
                                owner, { owner = it }, Modifier.fillMaxWidth().testTag("pcb-probe-owner"), enabled = editing,
                                label = { Text(label) }, singleLine = true,
                                isError = ownerError != null, validationMessage = ownerError,
                                placeholder = { Text(if (platform == RoutePlatform.ANDROID) "app.example" else "example.exe") }
                            )
                            if (ownerError != null) {
                                Text(
                                    ownerError, style = MaterialTheme.typography.bodySmall,
                                    color = LightGuide.problem
                                )
                            }
                            if (knownOwners.isNotEmpty()) {
                                InstrumentAuxKey(
                                    { ownerOpen = true },
                                    Modifier.fillMaxWidth().testTag("pcb-probe-owners"), enabled = editing
                                ) { Text("Выбрать из правил") }
                            }
                            if (ownerOpen) {
                                val owners = remember(knownOwners) { knownOwners.distinct() }
                                ChoiceSheet(
                                    label, owners.mapIndexed { i, value -> i.toString() to value }, { ownerOpen = false },
                                    chosen = owners.indexOf(owner).takeIf { it >= 0 }?.toString()
                                ) { key ->
                                    key.toIntOrNull()?.let { owners.getOrNull(it) }?.let { owner = it }
                                    ownerOpen = false
                                }
                            }
                        }
                        InstrumentAuxKey({ countryOpen = true }, Modifier.fillMaxWidth().testTag("pcb-probe-country"), enabled = editing) {
                            val destinationCountry = if (country.isBlank()) {
                                "не указана"
                            } else {
                                countryChoices.firstOrNull { it.first == country }?.second ?: country
                            }
                            Text("Страна назначения · " + destinationCountry)
                        }
                        if (countryOpen) {
                            ChoiceSheet(
                                "Страна назначения", listOf("" to "Не указана") + countryChoices,
                                { countryOpen = false }, chosen = country
                            ) {
                                country = it
                                countryOpen = false
                            }
                        }
                    }
                    if (options && networks.isNotEmpty()) {
                        val networkOptions = remember(networks) {
                            val titles = DisplayNames.distinct(networks.map(ConnectionNetworkSelector::caption))
                            listOf("" to "Не указана") + titles.mapIndexed { index, caption -> index.toString() to caption }
                        }
                        val selection = selector?.let { networks.indexOf(it) }?.takeIf { it >= 0 }
                        val name = selection?.let { networkOptions[it + 1].second }
                        InstrumentAuxKey({ networkOpen = true }, Modifier.fillMaxWidth().testTag("pcb-probe-network"), enabled = editing) {
                            Text(
                                when {
                                    networkChanged -> "Вне схемы · " + selector?.caption().orEmpty()
                                    name != null -> name
                                    else -> "Исходная сеть · не указана"
                                }
                            )
                        }
                        if (networkOpen) {
                            ChoiceSheet(
                                "Исходная сеть", networkOptions, { networkOpen = false },
                                chosen = if (networkChanged) null else selection?.toString().orEmpty()
                            ) { key ->
                                selector = key.toIntOrNull()?.let { networks.getOrNull(it) }
                                networkOpen = false
                            }
                        }
                    }
                    if (memory.last.isNotEmpty()) {
                        InstrumentAuxKey({
                            memory.clear()
                            onClear()
                            changedDuringRun = false
                            results = null
                            destination = ""
                            country = ""
                            selector = null
                            owner = ""
                            transport = ""
                            failed = false
                        }, Modifier.fillMaxWidth().testTag("pcb-series-clear"), enabled = editing) {
                            Text("Сбросить список и сравнение")
                        }
                    }
                }
            }
        }, dismissButton = { InstrumentAuxKey(onDismiss) { Text(if (list == null) "Отмена" else "Закрыть") } },
        confirmButton = {
            if (list != null) {
                InstrumentCommand({ results = null }, Modifier.testTag("pcb-series-edit")) { Text("К адресам") }
            } else {
                InstrumentCommand(
                    {
                        results = null
                        failed = false
                        changedDuringRun = false
                        request = ProbeRequest(draft, current)
                    }, enabled = editing && draft.error == null && ownerError == null && !networkChanged,
                    modifier = Modifier.testTag("pcb-probe-run")
                ) { Text(if (editing) "Проверить" else "Проверка…") }
            }
        }
    )
}

@Composable
private fun ProbeLine(
    index: Int,
    item: RouteTestSeries.Result,
    comparing: Boolean,
    catalog: PcbProbeCatalog?,
    previousLabel: String?,
    select: () -> Unit
) {
    val label = when (item.difference) {
        RouteTestSeries.Difference.FIRST -> "Первый тест"
        RouteTestSeries.Difference.SAME -> "Без изменений"
        RouteTestSeries.Difference.EXIT -> "Изменился выход или его параметры"
        RouteTestSeries.Difference.PATH -> "Другой путь к тому же выходу"
        RouteTestSeries.Difference.EVIDENCE -> "Изменился результат проверки"
        RouteTestSeries.Difference.PRIORITY -> "Изменилось решение до схемы"
    }
    InstrumentAuxKey(select, Modifier.fillMaxWidth().testTag("pcb-series-row-" + index)) {
        Column(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(item.destination.label, style = MaterialTheme.typography.titleSmall)
            if (comparing) {
                Text(
                    label, style = MaterialTheme.typography.bodySmall,
                    color = if (item.changed) LightGuide.accent else LightGuide.muted
                )
            }
            if (item.changed) {
                Text(
                    "Было · " + (previousLabel ?: probeStatus(item.previous, catalog)),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            PcbProbeReadout(PcbProbeResult(item.preview, 0), expanded = true, catalog = catalog)
        }
    }
}

private fun VpnEntryDecision.caption() = when (this) {
    VpnEntryDecision.EXCLUDED_PACKAGE -> "Вне VPN · приложение"
    VpnEntryDecision.DNS -> "VPN · обработка DNS"
    VpnEntryDecision.LOCAL_ADDRESS -> "VPN · адрес напрямую"
    VpnEntryDecision.DIRECT_PROGRAM -> "VPN · программа напрямую"
}

private fun probeStatus(preview: PolicyRoutePreview?, catalog: PcbProbeCatalog?): String {
    val board = boardStatus(preview, catalog)
    return preview?.beforeBoard?.let { it.caption() + " · " + board } ?: board
}

private fun boardStatus(preview: PolicyRoutePreview?, catalog: PcbProbeCatalog?): String = when (preview?.confidence) {
    PolicyPreviewConfidence.MATCHED -> (if (preview.beforeBoard != null) "По схеме · " else "Выход · ") + (
        preview.target?.let { exit ->
            catalog?.describe(exit) ?: if (exit.channelId != null) "Канал" else PcbSocket.forTarget(exit.target).caption
        } ?: "определён"
        )
    PolicyPreviewConfidence.INCOMPLETE -> "Нужны данные · " + preview.missingFacts.joinToString(", ")
    PolicyPreviewConfidence.NO_MATCH -> "Подходящего правила нет"
    PolicyPreviewConfidence.INVALID -> preview.errors.firstOrNull() ?: "Схема содержит ошибки"
    null -> "Тестовый пакет готов"
}

@Composable
fun PcbProbeReadout(
    result: PcbProbeResult?,
    modifier: Modifier = Modifier,
    expanded: Boolean = false,
    catalog: PcbProbeCatalog? = null,
    onClear: (() -> Unit)? = null,
    title: (String) -> String? = { null },
) {
    var show by remember(result) { mutableStateOf(false) }
    val preview = result?.preview
    val priority = preview?.beforeBoard?.caption()
    val status = boardStatus(preview, catalog)
    val full = listOfNotNull(result?.address, priority, status).joinToString(" · ")
    val tone = if (priority != null) {
        LightGuide.warning
    } else {
        when (preview?.confidence) {
            PolicyPreviewConfidence.MATCHED -> Color(0xFFA5E6B6)
            PolicyPreviewConfidence.INVALID -> LightGuide.problem
            PolicyPreviewConfidence.INCOMPLETE -> LightGuide.warning
            else -> Color(0xFFA9C7AF)
        }
    }
    val hasTrace = !expanded && preview?.trace != null
    if (show && preview != null) RouteDecisionDialog(preview, title, full) { show = false }
    val readoutHeight = (if (hasTrace) 48.dp else 38.dp) * LocalDensity.current.fontScale.coerceAtLeast(1f)
    Row(
        modifier.fillMaxWidth().heightIn(min = readoutHeight).phosphorDisplay()
            .then(if (hasTrace) Modifier.clickable(role = Role.Button, onClickLabel = "Как выбран путь") { show = true } else Modifier)
            .semantics { liveRegion = LiveRegionMode.Polite }.padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag("pcb-probe-readout"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        InstrumentLamp(tone)
        Column(Modifier.weight(1f)) {
            if (result?.address != null) {
                Text(
                    result.address, style = MaterialTheme.typography.labelSmall,
                    color = LightGuide.muted, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (priority != null) {
                Text(
                    priority, style = MaterialTheme.typography.labelLarge, color = tone,
                    modifier = Modifier.testTag("pcb-probe-priority")
                )
            }
            Text(
                status, style = MaterialTheme.typography.bodySmall, color = if (priority == null) tone else LightGuide.muted,
                maxLines = if (!hasTrace) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis
            )
        }
        if (hasTrace) KeyIcon(KeyGlyph.Next, tint = tone, description = "Разбор")
        if (onClear != null) {
            InstrumentIconKey(onClear, Modifier.size(44.dp).testTag("pcb-clear-result")) {
                KeyIcon(KeyGlyph.Close, description = "Скрыть результат теста")
            }
        }
    }
}
