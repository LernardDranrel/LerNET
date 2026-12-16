package app.lernet.vpn

import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.RunMode
import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionNotificationStateTest {
    @Test
    fun healthyConnectionUsesNormalIcon() {
        val state = notificationState(
            ConnectionSnapshot.idle().copy(state = ConnectionState.CONNECTED, channel = ChannelHealth.HOP_UP),
            RunMode.FULL_VPN,
        )
        assertEquals(ConnectionState.CONNECTED, state.state)
        assertFalse(state.needsAttention)
    }

    @Test
    fun silentTunnelUsesAlertIcon() {
        val state = notificationState(
            ConnectionSnapshot.idle().copy(state = ConnectionState.CONNECTED, channel = ChannelHealth.TUNNEL_DEAD),
            RunMode.FULL_VPN,
        )
        assertTrue(state.needsAttention)
    }

    @Test
    fun aFailedDirectHopOrOneSilentFlowCannotInvalidateAConfirmedTunnel() {
        for (diagnostic in listOf(ChannelHealth.HOP_DOWN, ChannelHealth.HOP_LOST, ChannelHealth.PIPE_SILENT)) {
            val snapshot = ConnectionSnapshot.idle().copy(
                state = ConnectionState.CONNECTED,
                channel = diagnostic, reachability = TunnelReachability.VERIFIED
            )
            assertEquals(VpnStatus.ONLINE, notificationState(snapshot, RunMode.FULL_VPN).vpn)
        }
    }

    @Test
    fun reconnectingAndFailedUseAlertIcon() {
        for (condition in listOf(ConnectionState.RECONNECTING, ConnectionState.FAILED)) {
            val state = notificationState(ConnectionSnapshot.idle().copy(state = condition), RunMode.FULL_VPN)
            assertTrue(state.needsAttention)
        }
    }

    @Test
    fun anotherServiceModeDoesNotShowItsStatus() {
        val state = notificationState(
            ConnectionSnapshot.idle(RunMode.PROXY).copy(state = ConnectionState.FAILED),
            RunMode.FULL_VPN,
        )
        assertEquals(ConnectionState.DISCONNECTED, state.state)
        assertFalse(state.needsAttention)
    }
}
