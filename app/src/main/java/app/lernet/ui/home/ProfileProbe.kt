package app.lernet.ui.home

import app.lernet.config.model.Profile
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState

data class ProfileProbe(
    val running: Boolean = false,
    val tcpMs: Long? = null,
    /** Null until the endpoint was actually checked (a skipped or cancelled attempt has no result). */
    val reachable: Boolean? = null,
    val tunnelMs: Long? = null,
    val tunnelChecked: Boolean = false,
    val requestId: Long = 0,
    /** The server was reached through the running VPN, not from this network directly. */
    val throughTunnel: Boolean = false,
    /** The check waits for the handshake budget; time left, shown instead of a silent spinner. */
    val budgetWaitMs: Long? = null,
    val measuredAt: Long? = null,
    val diagnostic: Boolean = false,
    val interrupted: Boolean = false,
    val httpStatus: Int? = null,
    /** A manual reading is usable on its own native launch only, even when timestamps tie. */
    val liveGeneration: Long? = null,
)

/** Reuse the controller's single startup measurement and keep newer explicit checks visible. */
internal fun Map<String, ProfileProbe>.withLiveReading(snapshot: ConnectionSnapshot): Map<String, ProfileProbe> {
    val id = snapshot.activeProfileId?.takeIf { snapshot.state == ConnectionState.CONNECTED } ?: return this
    val current = get(id)?.takeIf { it.liveGeneration == snapshot.counterGeneration }
    val latest = snapshot.tunnelMeasuredAt
    if (current != null && current.hasPriorityOverLiveReading(snapshot)) return this
    if (latest == null) return if (current?.interrupted == true) this else this - id
    return this + (
        id to ProfileProbe(
            tcpMs = snapshot.serverTcpMs, reachable = snapshot.serverTcpMs?.let { true },
            tunnelMs = snapshot.tunnelLatencyMs, tunnelChecked = true, measuredAt = latest, httpStatus = snapshot.tunnelHttpStatus,
            liveGeneration = snapshot.counterGeneration,
        )
        )
}

private fun ProfileProbe.hasPriorityOverLiveReading(snapshot: ConnectionSnapshot) = running ||
    !diagnostic &&
    measuredAt != null &&
    measuredAt >= (snapshot.runningSinceEpochMs ?: 0L) &&
    measuredAt >= (snapshot.tunnelMeasuredAt ?: 0L)

internal fun Profile.sameProbeTarget(other: Profile?) = other != null &&
    id == other.id &&
    selectedOutboundId == other.selectedOutboundId &&
    selectedOutbound() == other.selectedOutbound() &&
    dnsJson == other.dnsJson &&
    dnsPolicy == other.dnsPolicy
