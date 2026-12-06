package app.lernet.ui.home

import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.policy.TunnelReachability
import app.lernet.ui.controls.EndpointObservation
import app.lernet.ui.controls.pathReadings

/** Evidence for the concrete cassette currently represented by the slot, including a folder's active member. */
internal data class SelectedPathEvidence(
    val profileId: String?,
    val session: ConnectionSnapshot?,
    val probe: ProfileProbe?,
) {
    val lastDirect: EndpointObservation? = when {
        probe == null || probe.throughTunnel -> null
        probe.running -> EndpointObservation.Checking
        probe.reachable == false -> EndpointObservation.NoAnswer()
        probe.reachable == true && probe.tcpMs != null -> EndpointObservation.Answer(probe.tcpMs)
        else -> null
    }
    val server = session?.serverTcpMs?.let { EndpointObservation.Answer(it) } ?: lastDirect
    val serverMs = (server as? EndpointObservation.Answer)?.millis
    val tunnelMs = probe?.takeIf { !it.running && session?.state == ConnectionState.CONNECTED }?.tunnelMs

    fun readings(noNetwork: Boolean) = pathReadings(noNetwork, session?.serverTcpMs,
        session?.reachability ?: TunnelReachability.UNCHECKED, tunnelMs, lastDirect)
}

internal fun HomeUiState.selectedPathEvidence(): SelectedPathEvidence {
    val liveId = snapshot.activeProfileId.takeIf { isSessionActive(snapshot.state) }
    val folderId = settings.selectedFolderId
    val profileId = if (folderId == null) activeProfile?.id else {
        val members = groups.firstOrNull { it.id == folderId }?.profileIds.orEmpty()
        liveId?.takeIf { it in members } ?: activeProfile?.id?.takeIf { it in members }
    }
    return SelectedPathEvidence(profileId, snapshot.takeIf { profileId != null && profileId == liveId }, profileId?.let(probes::get))
}
