package app.lernet.desktop

import app.lernet.desktop.expert.ExpertPhase
import app.lernet.engine.policy.ExpertTunnelHealth
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.text.StatusWords
import org.junit.Assert.assertEquals
import org.junit.Test

class TrayChromeTest {
    @Test
    fun trayShowsEveryChangeInTunnelEvidence() {
        val expected = mapOf(
            TunnelReachability.UNCHECKED to (VpnStatus.CHECKING to "lernet-icon-pending.png"),
            TunnelReachability.VERIFIED to (VpnStatus.ONLINE to "lernet-icon-running.png"),
            TunnelReachability.RETRYING to (VpnStatus.RETRYING to "lernet-icon-pending.png"),
            TunnelReachability.NO_REPLY to (VpnStatus.NO_REPLY to "lernet-icon-failed.png"),
        )
        val tunnel = TunnelSnapshot(TunnelStatus.RUNNING)
        for ((evidence, result) in expected) {
            val ui = DesktopUiState(reachability = evidence)
            val vpn = ui.vpnStatus(tunnel)
            assertEquals(result.first, vpn)
            assertEquals(VpnAction.DISCONNECT, vpn.action)
            assertEquals(result.second, trayChrome(null, null, vpn).icon)
            assertEquals(StatusWords.chrome(vpn.text), trayChrome(null, null, vpn).tooltip)
            assertEquals(vpn.text, workspaceStatus(null, tunnel, ui).text)
        }
    }

    @Test
    fun processOwnershipDeterminesTheNextAction() {
        val previousEvidence = DesktopUiState(reachability = TunnelReachability.VERIFIED)
        val stopped = TunnelSnapshot(TunnelStatus.STOPPED)
        val failed = TunnelSnapshot(TunnelStatus.FAILED)
        assertEquals(VpnStatus.OFF, previousEvidence.vpnStatus(stopped))
        assertEquals(VpnStatus.FAILED, previousEvidence.vpnStatus(failed))
        assertEquals(VpnStatus.STARTING, previousEvidence.vpnStatus(TunnelSnapshot(TunnelStatus.STARTING)))
        val retry = previousEvidence.copy(recoveryPending = true).vpnStatus(failed)
        assertEquals(VpnStatus.RECONNECTING, retry)
        assertEquals(VpnAction.DISCONNECT, retry.action)
        assertEquals(VpnAction.WAIT, previousEvidence.vpnStatus(TunnelSnapshot(TunnelStatus.STOPPING)).action)
        val stopFailed = previousEvidence.vpnStatus(failed.copy(failure = TunnelFailure.STOP_UNCONFIRMED))
        assertEquals(VpnStatus.STOP_FAILED, stopFailed)
        assertEquals(VpnAction.DISCONNECT, stopFailed.action)
        assertEquals(VpnStatus.WAITING_NETWORK, previousEvidence.copy(waitingForNetwork = true).vpnStatus(TunnelSnapshot(TunnelStatus.RUNNING)))
    }

    @Test
    fun expertTransitionsAndEgressOverrideTheSimpleTray() {
        fun icon(phase: ExpertPhase, health: ExpertTunnelHealth) = trayChrome(phase, health, VpnStatus.NO_REPLY).icon
        for (phase in listOf(ExpertPhase.STARTING, ExpertPhase.APPLYING, ExpertPhase.STOPPING, ExpertPhase.RUNNING)) {
            assertEquals("lernet-icon-pending.png", icon(phase, ExpertTunnelHealth.PENDING))
        }
        assertEquals("lernet-icon-failed.png", icon(ExpertPhase.FAILED, ExpertTunnelHealth.ERROR))
        assertEquals("lernet-icon-failed.png", icon(ExpertPhase.RUNNING, ExpertTunnelHealth.ERROR))
        assertEquals("lernet-icon-running.png", icon(ExpertPhase.RUNNING, ExpertTunnelHealth.HEALTHY))
        assertEquals("lernet-icon-failed.png", icon(ExpertPhase.STOPPED, ExpertTunnelHealth.OFF))
    }
}
