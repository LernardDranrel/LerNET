package app.lernet.ui.home

import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.RunMode
import app.lernet.engine.policy.TunnelReachability
import app.lernet.ui.controls.EndpointObservation
import app.lernet.ui.controls.pathReadings

/** Evidence for the concrete cassette currently represented by the slot, including a folder's active member. */
internal data class SelectedPathEvidence(
    val profileId: String?,
    val session: ConnectionSnapshot?,
    val probe: ProfileProbe?,
    val proxyMode: Boolean,
) {
    val lastDirect: EndpointObservation? = when {
        session?.waitingForNetwork == true -> null
        probe == null || probe.throughTunnel || probe.diagnostic || probe.interrupted -> null
        probe.running -> EndpointObservation.Checking
        probe.reachable == false -> EndpointObservation.NoAnswer()
        probe.reachable == true && probe.tcpMs != null -> EndpointObservation.Answer(probe.tcpMs)
        else -> null
    }
    val server = session?.takeUnless { it.waitingForNetwork }?.serverTcpMs?.let { EndpointObservation.Answer(it) } ?: lastDirect
    val serverMs = (server as? EndpointObservation.Answer)?.millis
    val connected = session?.state == ConnectionState.CONNECTED && !session.waitingForNetwork
    private val finished = probe?.takeUnless { it.running || it.interrupted }
    val liveCheck = finished?.takeIf { connected && !it.diagnostic }
    val diagnostic = finished?.takeIf { it.diagnostic && it.tunnelChecked }
    val tunnelMs = if (connected) liveCheck?.tunnelMs ?: session?.tunnelLatencyMs else null

    fun readings(noNetwork: Boolean) = pathReadings(
        noNetwork || session?.waitingForNetwork == true, session?.serverTcpMs,
        session?.reachability ?: TunnelReachability.UNCHECKED, tunnelMs, lastDirect, proxyMode
    )
}

internal fun HomeUiState.selectedPathEvidence(): SelectedPathEvidence {
    val liveId = snapshot.activeProfileId.takeIf { isSessionActive(snapshot.state) }
    val folderId = settings.selectedFolderId
    val profileId = if (folderId == null) {
        activeProfile?.id
    } else {
        val members = groups.firstOrNull { it.id == folderId }?.profileIds.orEmpty()
        liveId?.takeIf { it in members } ?: activeProfile?.id?.takeIf { it in members }
    }
    val session = snapshot.takeIf { profileId != null && profileId == liveId }
    val memberProbe = profileId?.let(probes::get)?.takeUnless { snapshot.waitingForNetwork }
    return SelectedPathEvidence(profileId, session, memberProbe, (session?.mode ?: effectiveMode) == RunMode.PROXY)
}
