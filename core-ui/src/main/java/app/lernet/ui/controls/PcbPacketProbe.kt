package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.ConditionKind
import app.lernet.routing.policy.RouteTestSeries
import app.lernet.routing.policy.PolicyPreviewConfidence
import app.lernet.routing.policy.PolicyProgram
import app.lernet.routing.policy.PolicyRoutePreview
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.PolicyTree
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class PcbProbeResult(val preview: PolicyRoutePreview, val run: Int)

fun PolicyTree.boardNetworks() = nodes.flatMap { rule ->
    rule.conditions.blocks.filter { it.kind == ConditionKind.CONNECTION_NETWORK }
        .mapNotNull { it.connection?.takeIf(ConnectionNetworkSelector::valid) }
}.distinct().sortedBy(ConnectionNetworkSelector::caption)

/** Scope this to the board owner. Neither destinations nor compiled rules go to disk. */
class PcbProbeMemory {
    internal var text = ""
    internal var country = ""
    internal var network: ConnectionNetworkSelector? = null
    internal var last: Map<PolicySimulationInput, PolicyRoutePreview> = emptyMap()

    internal fun clear() {
        text = ""
        country = ""
        network = null
        last = emptyMap()
    }
}

@Composable
fun PcbPacketDialog(
    networks: List<ConnectionNetworkSelector>,
    compile: () -> PolicyProgram,
    onResult: (PolicyRoutePreview) -> Unit,
    onDismiss: () -> Unit,
    memory: PcbProbeMemory = remember { PcbProbeMemory() },
) {
    var destination by remember { mutableStateOf(memory.text) }
    var country by remember { mutableStateOf(memory.country) }
    var selector by remember { mutableStateOf(memory.network?.takeIf { it in networks }) }
    var networkOpen by remember { mutableStateOf(false) }
    var request by remember { mutableStateOf<RouteTestSeries.Draft?>(null) }
    var results by remember { mutableStateOf<List<RouteTestSeries.Result>?>(null) }
    var changesOnly by remember { mutableStateOf(false) }
    val draft = remember(destination, selector, country) {
        val facts = selector?.let { ConnectionNetworkFacts(it.transport, it.ssid, it.adapter, it.profile, it.simSlot, it.subscription) }
        RouteTestSeries.parse(destination, PolicySimulationInput(geoCountry = country.takeIf { it.length == 2 },
            connection = facts ?: ConnectionNetworkFacts(), connectionObserved = facts != null))
    }
    LaunchedEffect(request) {
        val input = request ?: return@LaunchedEffect
        val list = withContext(Dispatchers.Default) { RouteTestSeries.run(compile(), input, memory.last) }
        memory.text = destination
        memory.country = country
        memory.network = selector
        memory.last = list.associate { it.destination.input to it.preview }
        request = null
        if (list.size == 1 && list.single().previous == null) onResult(list.single().preview)
        else {
            changesOnly = false
            results = list
        }
    }
    val list = results
    val editing = request == null
    InstrumentDialog(onDismiss, title = { Text(if (list == null) "Тест пути" else "Пути пакетов") }, text = {
        val scroll = androidx.compose.runtime.key(list != null, changesOnly) { rememberScrollState() }
        Column(Modifier.fillMaxWidth().verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            if (list != null) {
                val changed = list.count { it.changed }
                val compared = list.count { it.previous != null }
                val summary = when {
                    compared == 0 -> "Адресов в тесте · " + list.size
                    changed == 0 -> "Без изменений · " + compared
                    else -> "Изменений · " + changed + " из " + compared
                }
                Text(summary,
                    style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("pcb-series-summary"))
                if (compared in 1 until list.size) {
                    Text("Впервые в тесте · " + (list.size - compared), style = MaterialTheme.typography.bodyMedium,
                        color = LightGuide.muted, modifier = Modifier.testTag("pcb-series-new"))
                }
                Text(if (compared == 0) "Выберите адрес, чтобы увидеть его путь на плате. После правки правил повторите тест для сравнения."
                    else "Сравнение с предыдущим тестом для тех же адресов, портов, сети и страны.",
                    style = MaterialTheme.typography.bodySmall)
                if (changed > 0) InstrumentAuxKey({ changesOnly = !changesOnly },
                    Modifier.fillMaxWidth().testTag("pcb-series-filter")) {
                    Text(if (changesOnly) "Показать все" else "Только изменения · " + changed)
                }
                list.forEachIndexed { index, item ->
                    if (!changesOnly || item.changed) ProbeLine(index, item, compared > 0) { onResult(item.preview) }
                }
            } else {
                Text("По одному адресу в строке, до 32. Порт по желанию. Проверка по правилам на плате, без подключения к сайтам.",
                    style = MaterialTheme.typography.bodySmall)
                InstrumentField(destination, { destination = it }, Modifier.fillMaxWidth().testTag("pcb-probe-destination"),
                    enabled = editing, label = { Text("Домен или IP назначения") }, minLines = 2, maxLines = 5,
                    placeholder = { Text("example.org:443\n[2001:db8::1]:80") },
                    isError = draft.error != null, validationMessage = draft.error,
                    supportingText = { Text(draft.error ?: if (destination.isBlank()) "Можно проверить только страну или сеть"
                        else "Адресов в тесте · " + draft.rows.size) })
                InstrumentField(country, { country = it.uppercase() }, Modifier.fillMaxWidth().testTag("pcb-probe-country"),
                    enabled = editing, label = { Text("Страна назначения, код ISO") }, singleLine = true,
                    isError = !countryValid(country), supportingText = {
                        if (!countryValid(country)) Text("Укажите две латинские буквы или оставьте поле пустым")
                    })
                if (networks.isNotEmpty()) Box {
                    InstrumentAuxKey({ networkOpen = true }, Modifier.fillMaxWidth().testTag("pcb-probe-network"), enabled = editing) {
                        Text(selector?.caption() ?: "Исходная сеть · не указана", maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    InstrumentMenu(networkOpen, { networkOpen = false }) {
                        InstrumentMenuItem({ Text("Не указана") }, { selector = null; networkOpen = false })
                        networks.forEach { network ->
                            InstrumentMenuItem({ Text(network.caption()) }, { selector = network; networkOpen = false })
                        }
                    }
                }
                if (memory.last.isNotEmpty()) InstrumentAuxKey({
                    memory.clear()
                    destination = ""
                    country = ""
                    selector = null
                }, Modifier.fillMaxWidth().testTag("pcb-series-clear"), enabled = editing) {
                    Text("Сбросить список и сравнение")
                }
            }
        }
    }, dismissButton = { InstrumentAuxKey(onDismiss) { Text(if (list == null) "Отмена" else "Закрыть") } },
        confirmButton = {
            if (list != null) InstrumentCommand({ results = null }, Modifier.testTag("pcb-series-edit")) { Text("К адресам") }
            else InstrumentCommand({ request = draft }, enabled = editing && draft.error == null && countryValid(country),
                modifier = Modifier.testTag("pcb-probe-run")) { Text(if (editing) "Проверить" else "Проверка…") }
        })
}

private fun countryValid(country: String) = country.isEmpty() || country.length == 2 && country.all { it in 'A'..'Z' }

@Composable
private fun ProbeLine(index: Int, item: RouteTestSeries.Result, comparing: Boolean, select: () -> Unit) {
    val label = when (item.difference) {
        RouteTestSeries.Difference.FIRST -> "Первый тест"
        RouteTestSeries.Difference.SAME -> "Без изменений"
        RouteTestSeries.Difference.EXIT -> "Изменился выход или его параметры"
        RouteTestSeries.Difference.PATH -> "Другой путь к тому же выходу"
        RouteTestSeries.Difference.EVIDENCE -> "Изменился результат проверки"
    }
    InstrumentAuxKey(select, Modifier.fillMaxWidth().testTag("pcb-series-row-" + index)) {
        Column(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(item.destination.label, style = MaterialTheme.typography.titleSmall)
            if (comparing) Text(label, style = MaterialTheme.typography.bodySmall,
                color = if (item.changed) LightGuide.accent else LightGuide.muted)
            if (item.changed) Text("Было · " + probeStatus(item.previous), style = MaterialTheme.typography.bodySmall)
            PcbProbeReadout(PcbProbeResult(item.preview, 0), expanded = true)
        }
    }
}

private fun probeStatus(preview: PolicyRoutePreview?): String = when (preview?.confidence) {
    PolicyPreviewConfidence.MATCHED -> "Выход · " + (preview.target?.let { exit ->
        if (exit.channelId != null) "Канал" else PcbSocket.forTarget(exit.target).caption
    } ?: "определён")
    PolicyPreviewConfidence.INCOMPLETE -> "Нужны данные · " + preview.missingFacts.joinToString(", ")
    PolicyPreviewConfidence.NO_MATCH -> "Подходящего правила нет"
    PolicyPreviewConfidence.INVALID -> preview.errors.firstOrNull() ?: "Схема содержит ошибки"
    null -> "Тестовый пакет готов"
}

@Composable
fun PcbProbeReadout(result: PcbProbeResult?, modifier: Modifier = Modifier, expanded: Boolean = false) {
    val preview = result?.preview
    val status = probeStatus(preview)
    val tone = when (preview?.confidence) {
        PolicyPreviewConfidence.MATCHED -> Color(0xFFA5E6B6)
        PolicyPreviewConfidence.INVALID -> LightGuide.problem
        PolicyPreviewConfidence.INCOMPLETE -> LightGuide.warning
        else -> Color(0xFFA9C7AF)
    }
    val readoutHeight = 38.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    Row(modifier.fillMaxWidth().heightIn(min = readoutHeight).phosphorDisplay()
        .semantics { liveRegion = LiveRegionMode.Polite }.padding(horizontal = 8.dp, vertical = 4.dp)
        .testTag("pcb-probe-readout"), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        InstrumentLamp(tone)
        Text(status, style = MaterialTheme.typography.bodySmall, color = tone,
            maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
    }
}
