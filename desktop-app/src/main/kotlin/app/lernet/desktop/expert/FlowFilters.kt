@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.engine.text.ExpertWords
import app.lernet.engine.text.FlowStatus
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.recordedEndpoint

@Composable
internal fun rememberFlowFilters() = FlowFilters(
    query = remember { mutableStateOf("") },
    stateFilter = rememberSaveable { mutableStateOf("ALL") },
    protectedOnly = rememberSaveable { mutableStateOf(false) },
)

internal class FlowFilters(
    query: MutableState<String>,
    stateFilter: MutableState<String>,
    protectedOnly: MutableState<Boolean>,
) {
    var query by query
    var stateFilter by stateFilter
    var protectedOnly by protectedOnly

    val applied get() = query.isNotEmpty() || stateFilter != "ALL" || protectedOnly

    fun visible(connections: List<ExpertConnection>, now: Long): List<ExpertConnection> {
        val search = query.trim()
        return connections.filter { flow ->
            (!protectedOnly || flow.protected) && matchesState(flow, now) && flow.matches(search)
        }.sortedWith(
            compareByDescending<ExpertConnection> { it.startedAtMs ?: 0 }
                .thenByDescending { it.id.substringAfterLast(':').toLongOrNull() ?: 0L }
                .thenByDescending { it.id }
        )
    }

    private fun matchesState(flow: ExpertConnection, now: Long) = when (stateFilter) {
        "ACTIVE" -> flow.active == true
        "CLOSED" -> flow.active == false
        "LONG" -> isLongLivedFlow(flow, now)
        "FAILED" -> FlowStatus.failed(flow.state, flow.errorReason)
        else -> true
    }

    private fun ExpertConnection.matches(search: String): Boolean {
        if (search.isEmpty()) return true
        val flow = this
        return listOfNotNull(
            flow.application, flow.destination, flow.domain, flow.destinationIp, flow.processName,
            flow.processPath, flow.network, flow.sniffedProtocol, flow.destinationPort?.toString(),
            flow.sourceIp, flow.sourcePort?.toString(), flow.protocol,
            recordedEndpoint(flow.destination, flow.destinationPort)
        )
            .any { it.contains(search, ignoreCase = true) }
    }
}

@Composable
internal fun FlowFilters.Choices(empty: Boolean) {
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
        if (empty) {
            InstrumentAuxKey({
                query = ""
                stateFilter = "ALL"
                protectedOnly = false
            }) { Text("Сбросить фильтры") }
        }
    }
}
