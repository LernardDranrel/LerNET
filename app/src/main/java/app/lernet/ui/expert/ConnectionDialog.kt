package app.lernet.ui.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.key
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.transfer.TransferBundle
import app.lernet.engine.policy.ExpertConnectionObservation
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.text.ExpertWords
import app.lernet.engine.text.FlowStatus
import app.lernet.ui.controls.DialogLayout
import app.lernet.ui.controls.FlowDetailTabs
import app.lernet.ui.controls.FlowDetailsLimit
import app.lernet.ui.controls.FlowInspectionPanel
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.rememberFlowClock

@Composable
internal fun ConnectionDialog(
    selected: ExpertConnectionObservation,
    runtime: ExpertRuntimeState,
    bundle: TransferBundle,
    openTransfers: Boolean,
    dismiss: () -> Unit,
    onSimulate: ((ExpertConnectionObservation, Boolean) -> Unit)?,
) {
    val connection = runtime.connections.firstOrNull { it.id == selected.id && it.identity == selected.identity }
        ?: selected.copy(active = selected.active.takeIf { it == false })
    InstrumentDialog(
        onDismissRequest = dismiss, title = { Text(stringResource(R.string.expert_flow_details)) },
        scroll = rememberScrollState(), layout = DialogLayout(viewport = Modifier.heightIn(max = 460.dp)),
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ExpertConnectionDetails(connection, runtime, bundle, openTransfers)
                if (onSimulate != null) {
                    InstrumentAuxKey({
                        dismiss()
                        onSimulate(connection.copy(inspection = null), false)
                    }) { Text(stringResource(R.string.expert_flow_simulate)) }
                    InstrumentAuxKey({
                        dismiss()
                        onSimulate(connection.copy(inspection = null), true)
                    }) { Text(stringResource(R.string.expert_flow_path)) }
                }
            }
        }, confirmButton = { InstrumentAuxKey(dismiss) { Text(stringResource(R.string.expert_close)) } }
    )
}

@Composable
internal fun ExpertConnectionDetails(
    connection: ExpertConnectionObservation,
    runtime: ExpertRuntimeState,
    bundle: TransferBundle,
    openTransfers: Boolean = false
) {
    var content by rememberSaveable(connection.identity, connection.id) { mutableStateOf(openTransfers) }
    val now = rememberFlowClock(connection.active == true, connection.observedAtMs)
    val status = FlowStatus.read(connection.active, connection.state, connection.errorReason, connection.observedAtMs, now)
    FlowDetailTabs(content) { content = it }
    if (connection.detailsLimited) FlowDetailsLimit()
    if (content) {
        key(connection.identity, connection.id) {
            FlowInspectionPanel(
                connection.inspection, connection.network,
                connection.sniffedProtocol, connection.active, FlowStatus.fresh(connection.observedAtMs, now), connection.detailsLimited
            )
        }
        return
    }
    val unknown = stringResource(R.string.expert_value_unknown)
    val policy = runtime.recordedPolicy(connection)
    Text(connection.application ?: stringResource(R.string.expert_unknown_app))
    Text("${connectionStateTitle(status)} · ${connection.decision}")
    ConnectionFailure(connection)
    ConnectionEndpoints(connection, unknown)
    ConnectionTimeline(connection)
    Text(ExpertWords.volume(connection.uploadedBytes, connection.downloadedBytes, connection.countersKnown))
    Text(stringResource(R.string.expert_observation_revision, connection.policyRevision?.toString() ?: unknown))
    connection.exit?.let { Text(stringResource(R.string.expert_connection_exit, exitTitle(it, bundle, policy))) }
    if (policy == null) ExpertHint(R.string.expert_simulation_historical_limit)
    if (runtime.protectedRule(connection)) Text("На этом пути действует защищённое правило.")
    val names = remember(policy) {
        policy?.let { (listOf(it.device) + it.trees).flatMap { tree -> tree.nodes }.associateBy { it.id } }.orEmpty()
    }
    connection.nodeIds.forEach { id -> Text(names[id]?.title?.ifBlank { stringResource(R.string.expert_rule_unnamed) } ?: id) }
}

internal fun endpointTitle(ip: String?, port: Int?, unknown: String): String {
    val host = ip?.let { if (':' in it && !it.startsWith('[')) "[$it]" else it } ?: unknown
    return "$host:${port?.toString() ?: unknown}"
}

@Composable
private fun ConnectionFailure(connection: ExpertConnectionObservation) {
    connection.errorReason?.let { Text(flowErrorTitle(it), color = MaterialTheme.colorScheme.error) }
    connection.errorStage?.let {
        Text(
            stringResource(
                when (it) {
                    "dns" -> R.string.expert_stage_dns
                    "route" -> R.string.expert_stage_route
                    "dial" -> R.string.expert_stage_dial
                    "transfer" -> R.string.expert_stage_transfer
                    else -> R.string.expert_stage_connection
                }
            ),
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun ConnectionEndpoints(connection: ExpertConnectionObservation, unknown: String) {
    Text(stringResource(R.string.expert_flow_source, endpointTitle(connection.sourceIp, connection.sourcePort, unknown)))
    Text(stringResource(R.string.expert_flow_destination, endpointTitle(connection.destinationIp, connection.destinationPort, unknown)))
    Text(connection.destination)
    Text(stringResource(R.string.expert_flow_domain, connection.domain ?: unknown))
    Text(stringResource(R.string.expert_flow_transport, connection.network ?: unknown, connection.sniffedProtocol ?: unknown))
}

@Composable
private fun ConnectionTimeline(connection: ExpertConnectionObservation) {
    connection.closeReason?.let {
        val resource = when (it) {
            "finished" -> R.string.expert_close_finished
            "idle_timeout" -> R.string.expert_close_idle_timeout
            "reset" -> R.string.expert_close_reset
            else -> null
        }
        Text(resource?.let { id -> stringResource(id) } ?: it, style = MaterialTheme.typography.bodySmall)
    }
    Text(stringResource(R.string.expert_connection_started, observationTimeTitle(connection.startedAtMs)))
    Text(stringResource(R.string.expert_flow_observed, observationTimeTitle(connection.observedAtMs)))
    Text(stringResource(R.string.expert_flow_updated, observationTimeTitle(connection.lastUpdateAtMs)))
    if (connection.active != true || connection.closedAtMs != null) {
        Text(stringResource(R.string.expert_flow_closed, observationTimeTitle(connection.closedAtMs)))
    }
}

private val flowErrorResources = mapOf(
    "timeout" to R.string.expert_error_timeout,
    "name_not_found" to R.string.expert_error_name_not_found,
    "resolution_failed" to R.string.expert_error_resolution,
    "network_error" to R.string.expert_error_network,
    "system_route_unavailable" to R.string.expert_error_route_unavailable,
    "system_route_ipv4_unavailable" to R.string.expert_error_route_ipv4,
    "system_route_ipv6_unavailable" to R.string.expert_error_route_ipv6,
    "system_route_manager_unavailable" to R.string.expert_error_route_manager,
    "system_route_snapshot_failed" to R.string.expert_error_route_snapshot,
    "system_route_bind_failed" to R.string.expert_error_route_bind,
    "ingress_not_ready" to R.string.expert_error_ingress_not_ready,
    "ingress_ready_timeout" to R.string.expert_error_ingress_timeout,
    "system_route_destination_invalid" to R.string.expert_error_route_destination,
    "system_route_changed" to R.string.expert_error_route_changed,
    "interface_binding_invalid" to R.string.expert_error_binding_invalid,
    "interface_binding_unavailable" to R.string.expert_error_binding_unavailable,
    "interface_binding_identity_changed" to R.string.expert_error_binding_changed,
    "interface_binding_owned_ingress" to R.string.expert_error_binding_loop,
)

@Composable
private fun flowErrorTitle(code: String): String {
    val resource = flowErrorResources[code]
    return resource?.let { stringResource(it) + " ($code)" } ?: stringResource(R.string.expert_error_unknown, code)
}
