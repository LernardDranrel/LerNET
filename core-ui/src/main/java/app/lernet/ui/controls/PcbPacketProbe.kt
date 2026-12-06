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
import androidx.compose.runtime.saveable.rememberSaveable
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
import app.lernet.routing.policy.PolicyFlowMatcher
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

@Composable
fun PcbPacketDialog(
    networks: List<ConnectionNetworkSelector>,
    compile: () -> PolicyProgram,
    onResult: (PolicyRoutePreview) -> Unit,
    onDismiss: () -> Unit,
) {
    var destination by rememberSaveable { mutableStateOf("") }
    var country by rememberSaveable { mutableStateOf("") }
    var networkIndex by rememberSaveable { mutableStateOf(-1) }
    var networkOpen by remember { mutableStateOf(false) }
    var request by remember { mutableStateOf<PolicySimulationInput?>(null) }
    val selector = networks.getOrNull(networkIndex)
    LaunchedEffect(request) {
        request?.let { input ->
            val result = withContext(Dispatchers.Default) { PolicyFlowMatcher.preview(compile(), input) }
            onResult(result)
        }
    }
    InstrumentDialog(onDismiss, title = { Text("Тест пути") }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Укажите свойства тестового пакета. LerNET проверит правила локально.", style = MaterialTheme.typography.bodySmall)
            InstrumentField(destination, { destination = it.take(253) }, Modifier.fillMaxWidth().testTag("pcb-probe-destination"),
                label = { Text("Домен или IP назначения") }, singleLine = true)
            InstrumentField(country, { country = it.filter { ch -> ch in 'a'..'z' || ch in 'A'..'Z' }.uppercase().take(2) },
                Modifier.fillMaxWidth().testTag("pcb-probe-country"), label = { Text("Страна назначения, код ISO") }, singleLine = true)
            if (networks.isNotEmpty()) Box {
                InstrumentAuxKey({ networkOpen = true }, Modifier.fillMaxWidth().testTag("pcb-probe-network")) {
                    Text(selector?.caption() ?: "Исходная сеть · не указана", maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                InstrumentMenu(networkOpen, { networkOpen = false }) {
                    InstrumentMenuItem({ Text("Не указана") }, { networkIndex = -1; networkOpen = false })
                    networks.forEachIndexed { index, network ->
                        InstrumentMenuItem({ Text(network.caption()) }, { networkIndex = index; networkOpen = false })
                    }
                }
            }
        }
    }, dismissButton = { InstrumentAuxKey(onDismiss) { Text("Отмена") } }, confirmButton = {
        InstrumentCommand({
            val to = destination.trim()
            val ip = ':' in to || to.isNotEmpty() && to.all { it.isDigit() || it == '.' }
            val facts = selector?.let {
                ConnectionNetworkFacts(it.transport, it.ssid, it.adapter, it.profile, it.simSlot, it.subscription)
            } ?: ConnectionNetworkFacts()
            request = PolicySimulationInput(domain = to.takeIf { it.isNotBlank() && !ip },
                destinationIp = to.takeIf { it.isNotBlank() && ip }, geoCountry = country.takeIf { it.length == 2 },
                connection = facts, connectionObserved = selector != null)
        }, enabled = request == null && (country.isEmpty() || country.length == 2),
            modifier = Modifier.testTag("pcb-probe-run")) { Text("Проверить") }
    })
}

@Composable
fun PcbProbeReadout(result: PcbProbeResult?, modifier: Modifier = Modifier) {
    val preview = result?.preview
    val status = when (preview?.confidence) {
        PolicyPreviewConfidence.MATCHED -> "Выход · " + (preview.target?.let { exit ->
            if (exit.channelId != null) "Канал" else PcbSocket.forTarget(exit.target).caption
        } ?: "определён")
        PolicyPreviewConfidence.INCOMPLETE -> "Нужны данные · " + preview.missingFacts.joinToString(", ")
        PolicyPreviewConfidence.NO_MATCH -> "Подходящего правила нет"
        PolicyPreviewConfidence.INVALID -> preview.errors.firstOrNull() ?: "Схема содержит ошибки"
        null -> "Тестовый пакет готов"
    }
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
        Text(status, style = MaterialTheme.typography.bodySmall, color = tone, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
