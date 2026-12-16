package app.lernet.ui.home

import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.net.OutboundEndpoint

/** Attribute observations to the active endpoint during a session and to the chosen profile otherwise. */
internal fun HomeUiState.traceForConnection(): ConnectionSnapshot? {
    val live = snapshot.state in setOf(ConnectionState.CONNECTING, ConnectionState.CONNECTED, ConnectionState.RECONNECTING)
    val profile = if (live) profiles.firstOrNull { it.id == snapshot.activeProfileId } ?: activeProfile else activeProfile
    val host = snapshot.sessionHost.takeIf { live && it.isNotBlank() }
        ?: profile?.selectedOutbound()?.singBoxJson?.let(OutboundEndpoint::parse)?.host?.takeIf(String::isNotBlank)
        ?: snapshot.hopHost.takeIf { live && it.isNotBlank() }
        ?: return null
    return if (snapshot.hopHost.equals(host, ignoreCase = true)) {
        snapshot
    } else {
        snapshot.copy(
            hopHost = host, hops = emptyList(), hopRunning = false, hopChecked = false, hopTimedOut = false,
            hopIssue = null, hopFinishedAt = null
        )
    }
}
