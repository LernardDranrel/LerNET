package app.lernet.ui.expert

import app.lernet.R
import app.lernet.engine.policy.ExpertConnectionObservation
import app.lernet.engine.text.FlowStatus
import app.lernet.ui.controls.recordedEndpoint

internal enum class ExpertActivityFilter(val label: Int) {
    ALL(R.string.expert_activity_all),
    ACTIVE(R.string.expert_activity_active),
    LONG(R.string.expert_activity_long),
    CLOSED(R.string.expert_activity_closed),
    FAILED(R.string.expert_activity_failed),
}

internal fun filterExpertConnections(
    connections: List<ExpertConnectionObservation>,
    query: String,
    filter: ExpertActivityFilter,
    nowMs: Long = System.currentTimeMillis(),
): List<ExpertConnectionObservation> = connections.filter { connection ->
    val stateMatches = when (filter) {
        ExpertActivityFilter.ALL -> true
        ExpertActivityFilter.ACTIVE -> connection.active == true
        ExpertActivityFilter.LONG -> isLongLivedConnection(connection, nowMs)
        ExpertActivityFilter.CLOSED -> connection.active == false
        ExpertActivityFilter.FAILED -> FlowStatus.failed(connection.state, connection.errorReason)
    }
    val search = query.trim()
    stateMatches &&
        (
            search.isEmpty() ||
                (
                    listOfNotNull(
                        connection.application, connection.destination, connection.domain, connection.destinationIp,
                        connection.sourceIp, connection.destinationPort?.toString(), connection.sourcePort?.toString(),
                        connection.network, connection.sniffedProtocol, connection.processName, connection.protocol,
                        recordedEndpoint(connection.destination, connection.destinationPort)
                    ) + connection.packageNames
                    )
                    .any { it.contains(search, ignoreCase = true) }
            )
}

internal fun isLongLivedConnection(connection: ExpertConnectionObservation, nowMs: Long): Boolean =
    FlowStatus.longLived(connection.startedAtMs, connection.active, connection.observedAtMs, nowMs)
