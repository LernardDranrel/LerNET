package app.lernet.desktop

import app.lernet.desktop.expert.ExpertPhase
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.engine.policy.ExpertTunnelHealth
import app.lernet.engine.policy.TunIdentity
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.text.StatusWords
import app.lernet.routing.policy.NetworkPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class TrayChromeTest {
    @Test
    fun trayShowsEveryChangeInTunnelEvidence() {
        val expected = mapOf(
            TunnelReachability.UNCHECKED to (VpnStatus.CHECKING to TrayMark.PENDING),
            TunnelReachability.VERIFIED to (VpnStatus.ONLINE to TrayMark.RUNNING),
            TunnelReachability.RETRYING to (VpnStatus.RETRYING to TrayMark.PENDING),
            TunnelReachability.NO_REPLY to (VpnStatus.NO_REPLY to TrayMark.FAILED),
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
    fun aReserveReplyIsVisibleBeforeTheSwitchButCannotOverrideLossOfNetworkOrStop() {
        val ui = DesktopUiState(reachability = TunnelReachability.NO_REPLY, reserveNotBeforeMs = 600L)
        val current = TunnelSnapshot(TunnelStatus.RUNNING)
        val status = ui.vpnStatus(current)
        assertEquals(VpnStatus.RESERVE_WAIT, status)
        assertEquals(VpnAction.DISCONNECT, status.action)
        assertEquals(TrayMark.PENDING, trayChrome(null, null, status).icon)
        assertEquals(status.text, workspaceStatus(null, current, ui).text)
        assertEquals(VpnStatus.RESERVE_WAIT, ui.vpnStatus(TunnelSnapshot(TunnelStatus.FAILED)))
        assertEquals(VpnStatus.WAITING_NETWORK, ui.copy(waitingForNetwork = true).vpnStatus(current))
        assertEquals(VpnStatus.STOPPING, ui.vpnStatus(TunnelSnapshot(TunnelStatus.STOPPING)))
        val failedStop = current.copy(status = TunnelStatus.FAILED, failure = TunnelFailure.STOP_UNCONFIRMED)
        assertEquals(VpnStatus.STOP_FAILED, ui.vpnStatus(failedStop))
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
        assertEquals(
            VpnStatus.WAITING_NETWORK,
            previousEvidence.copy(waitingForNetwork = true).vpnStatus(TunnelSnapshot(TunnelStatus.RUNNING))
        )
    }

    @Test fun aPowerCommandWithoutAProfileOrWithAnUnconfirmedSchemeOpensTheRightWorkspace() {
        val stopped = TunnelSnapshot(TunnelStatus.STOPPED)
        val empty = DesktopUiState()
        fun menu(ui: DesktopUiState) = TrayCommand(null, false, ui, stopped)
        assertEquals(TrayStart.FIRST_PROFILE, menu(empty).start)
        val profile = StoredProfile("known", "Кассета", "JSON_PASTE", emptyList(), "")
        val ready = empty.copy(saved = StoredState(profiles = listOf(profile), selectedProfileId = profile.id))
        assertEquals(TrayStart.CONNECT, menu(ready).start)
        assertEquals(false, menu(empty).current(menu(ready)))
        val check = menu(ready.copy(resumeIssue = ResumeIssue.SCHEME))
        assertEquals(TrayStart.REVIEW_SCHEME, check.start)
        assertEquals(false, check.current(menu(ready)))
        assertEquals(false, menu(ready).current(check))
        assertEquals(null, TrayCommand(null, false, ready, TunnelSnapshot(TunnelStatus.RUNNING)).start)
    }

    @Test fun aFailedHandoverDoesNotHideTheSessionRestoredByWindows() {
        val ui = DesktopUiState(reachability = TunnelReachability.VERIFIED)
        val tunnel = TunnelSnapshot(TunnelStatus.RUNNING)
        val released = ExpertUiState(
            NetworkPolicy(),
            phase = ExpertPhase.FAILED, desiredEnabled = true, tunnelHealth = ExpertTunnelHealth.ERROR
        )
        assertEquals(workspaceStatus(null, tunnel, ui), workspaceStatus(released, tunnel, ui))
        assertEquals(
            StatusTone.PROBLEM,
            workspaceStatus(
                released.copy(
                    nativeTunnel = TunIdentity("unconfirmed")
                ),
                tunnel, ui
            ).tone
        )
        val returned = TrayCommand(released, false, ui, tunnel)
        val held = TrayCommand(released, true, ui, tunnel)
        assertEquals(ExpertPhase.FAILED, held.phase)
        assertEquals(null, returned.phase)
        assertEquals(VpnAction.DISCONNECT, returned.action)
        assertEquals(false, held.current(returned))
        assertEquals(false, returned.current(held))
        assertEquals(true, returned.current(TrayCommand(null, false, ui, tunnel)))
        assertEquals(false, returned.current(TrayCommand(null, false, ui, tunnel.copy(attemptId = tunnel.attemptId + 1))))
        assertEquals(TrayMark.RUNNING, trayChrome(returned.phase, released.tunnelHealth, ui.vpnStatus(tunnel)).icon)
        val first = released.copy(phase = ExpertPhase.RUNNING, nativeTunnel = TunIdentity("a"))
        val second = first.copy(nativeTunnel = TunIdentity("b"))
        assertEquals(false, TrayCommand(first, true, ui, tunnel).current(TrayCommand(second, true, ui, tunnel)))
    }

    @Test fun lossOfThePhysicalConnectionIsVisibleWithoutATunnelFault() {
        val chrome = trayChrome(ExpertPhase.RUNNING, ExpertTunnelHealth.PENDING, VpnStatus.OFF, waitingForNetwork = true)
        assertEquals(TrayMark.PENDING, chrome.icon)
        assertEquals(StatusWords.chrome("Своя схема · ждём сеть"), chrome.tooltip)
        val state = ExpertUiState(
            NetworkPolicy(),
            phase = ExpertPhase.RUNNING, networkReason = "offline", tunnelHealth = ExpertTunnelHealth.PENDING
        )
        assertEquals(
            "Своя схема · ждём сеть",
            workspaceStatus(state, TunnelSnapshot(TunnelStatus.STOPPED), DesktopUiState(StoredState())).text
        )
    }

    @Test fun theTrayDoesNotReassureDuringApplyOrDeclareEveryExitDownForAPartialFault() {
        assertEquals(
            TrayMark.PENDING,
            trayChrome(ExpertPhase.APPLYING, ExpertTunnelHealth.HEALTHY, VpnStatus.OFF).icon
        )
        assertEquals(
            StatusWords.chrome("Своя схема · есть сбой"),
            trayChrome(ExpertPhase.RUNNING, ExpertTunnelHealth.ERROR, VpnStatus.OFF).tooltip
        )
    }

    @Test
    fun expertTransitionsAndEgressOverrideTheSimpleTray() {
        fun icon(phase: ExpertPhase, health: ExpertTunnelHealth) = trayChrome(phase, health, VpnStatus.NO_REPLY).icon
        for (phase in listOf(ExpertPhase.STARTING, ExpertPhase.APPLYING, ExpertPhase.STOPPING, ExpertPhase.RUNNING)) {
            assertEquals(TrayMark.PENDING, icon(phase, ExpertTunnelHealth.PENDING))
        }
        assertEquals(TrayMark.FAILED, icon(ExpertPhase.FAILED, ExpertTunnelHealth.ERROR))
        assertEquals(TrayMark.FAILED, icon(ExpertPhase.RUNNING, ExpertTunnelHealth.ERROR))
        assertEquals(TrayMark.RUNNING, icon(ExpertPhase.RUNNING, ExpertTunnelHealth.HEALTHY))
        assertEquals(TrayMark.FAILED, icon(ExpertPhase.STOPPED, ExpertTunnelHealth.OFF))
    }
}
