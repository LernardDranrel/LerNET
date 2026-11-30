package app.lernet.vpn

import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.RunMode
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.VpnTone

internal data class ConnectionNotificationState(
    val state: ConnectionState,
    val vpn: VpnStatus,
) {
    val needsAttention get() = vpn.tone == VpnTone.BAD || vpn == VpnStatus.RECONNECTING ||
        (vpn.tone == VpnTone.WARNING && vpn != VpnStatus.CHECKING)
}

internal fun notificationState(snapshot: ConnectionSnapshot, mode: RunMode): ConnectionNotificationState {
    val state = if (snapshot.mode == mode) snapshot.state else ConnectionState.DISCONNECTED
    return ConnectionNotificationState(state, if (snapshot.mode == mode) snapshot.vpnStatus else VpnStatus.OFF)
}
