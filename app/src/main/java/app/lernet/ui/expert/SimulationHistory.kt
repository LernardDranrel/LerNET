package app.lernet.ui.expert

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.lernet.R
import app.lernet.config.transfer.TransferBundle
import app.lernet.engine.policy.ExpertConnectionObservation
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.routing.policy.PolicyScope
import app.lernet.ui.components.PanelCard
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.RecordedFlow
import app.lernet.ui.controls.RecordedFlowPicker
import app.lernet.ui.controls.RecordedRouteNote
import app.lernet.ui.controls.recordedEndpoint

@Composable
internal fun SimulationSession.History(
    runtime: ExpertRuntimeState,
    bundle: TransferBundle,
    calculation: SimulationCalculation,
) {
    var historyOpen by remember(runtime.historyChange) { mutableStateOf(false) }
    if (inputSource != SimulationInputSource.NEW || runtime.connections.isNotEmpty()) {
        InstrumentKey({ historyOpen = true }, Modifier.fillMaxWidth().testTag("simulation_history"), enabled = !calculation.busy) {
            Text(
                history?.let {
                    "${it.application ?: stringResource(R.string.expert_unknown_app)} → " +
                        recordedEndpoint(it.destination, it.destinationPort)
                }
                    ?: stringResource(R.string.expert_simulation_choose_history)
            )
        }
        history?.let { RecordedPath(runtime, it, bundle, calculation) }
    }
    if (historyOpen) {
        val unknown = stringResource(R.string.expert_unknown_app)
        RecordedFlowPicker(
            stringResource(R.string.expert_simulation_choose_history),
            capture = { runtime.connections.map { it.historyRow(unknown, history) } },
            partial = runtime.connectionHistoryTruncated, dismiss = { historyOpen = false },
        ) { choice ->
            load(choice)
            calculation.reset()
            historyOpen = false
        }
    }
}

@Composable
private fun SimulationSession.RecordedPath(
    runtime: ExpertRuntimeState,
    observation: ExpertConnectionObservation,
    bundle: TransferBundle,
    calculation: SimulationCalculation,
) {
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
            toggleHistoryPath()
            calculation.reset()
        }, enabled = known && !calculation.busy) {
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
                SimulationTree(
                    tree, historic, bundle,
                    ExpertGraphTrace(
                        highlightedNodes = observation.nodeIds.toSet(),
                        highlightedChannels = setOfNotNull(observation.exit?.channelId),
                        highlightRoot = observation.nodeIds.isNotEmpty(),
                    )
                )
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
