package app.lernet.desktop.expert

import app.lernet.engine.policy.TunIdentity
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.RoutePatterns
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicySimulationInput

/** Labels may contain formatted or inferred text; only observed facts enter the matcher. */
internal fun ExpertConnection.simulationInput(): PolicySimulationInput = PolicySimulationInput(
    domain = domain,
    destinationIp = destinationIp,
    sourceIp = sourceIp,
    processName = processName,
    processPath = processPath?.takeIf(RoutePatterns::processPath),
    network = network,
    protocol = sniffedProtocol,
    destinationPort = destinationPort,
    sourcePort = sourcePort,
    geoCountry = geoCountry,
    connection = physicalNetwork ?: ConnectionNetworkFacts(),
    connectionObserved = physicalNetwork != null,
)

/** Draft revisions can equal a saved revision while their contents differ. */
internal fun ExpertUiState.recordedPolicy(
    revision: Long?,
    identity: TunIdentity? = null,
): NetworkPolicy? = if (identity != null) {
    policyHistory.policy(identity, revision)
} else {
    revision?.let { knownRevision ->
        applied?.takeIf { it.revision == knownRevision } ?: saved.takeIf { it.revision == knownRevision }
    }
}
