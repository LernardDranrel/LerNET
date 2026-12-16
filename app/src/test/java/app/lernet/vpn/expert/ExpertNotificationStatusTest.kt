package app.lernet.vpn.expert

import app.lernet.engine.policy.EdgeLink
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertExitKey
import app.lernet.engine.policy.ExpertExitState
import app.lernet.engine.policy.ExpertRetiredCleanupFailure
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.TunIdentity
import app.lernet.engine.policy.VpnTone
import app.lernet.routing.policy.NetworkPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpertNotificationStatusTest {
    private val running = ExpertRuntimeState(
        saved = NetworkPolicy(), phase = ExpertSessionPhase.RUNNING,
        desiredEnabled = true, tun = TunIdentity("tun"), appliedRevision = 0, appliedPolicy = NetworkPolicy()
    )

    @Test fun notificationTracksOutageRecoveryAndManualStopWithoutClaimingActive() {
        assertEquals(ExpertNotificationStatus.ACTIVE, expertNotificationStatus(running, true))
        assertEquals(ExpertNotificationStatus.OFFLINE, expertNotificationStatus(running, false))
        assertEquals(
            ExpertNotificationStatus.RECOVERING,
            expertNotificationStatus(running.copy(networkReason = "reset pending", networkRecovering = true), true)
        )
        assertEquals(ExpertNotificationStatus.ACTIVE, expertNotificationStatus(running, true))
        assertEquals(ExpertNotificationStatus.STOPPING, expertNotificationStatus(running.copy(phase = ExpertSessionPhase.STOPPING), false))
        assertEquals(ExpertNotificationStatus.STOPPED, expertNotificationStatus(running.copy(phase = ExpertSessionPhase.STOPPED), false))
    }

    @Test fun startupIsProgressEvenWhenNetworkIsUnavailableAndFailureIsExplicit() {
        assertEquals(ExpertNotificationStatus.STARTING, expertNotificationStatus(running.copy(phase = ExpertSessionPhase.STARTING), false))
        assertEquals(ExpertNotificationStatus.FAILED, expertNotificationStatus(running.copy(phase = ExpertSessionPhase.FAILED), true))
    }

    @Test fun anUnconfirmedStartOrApplyCannotBeReportedAsAFailureOrRecovery() {
        assertEquals(ExpertNotificationStatus.CHECKING, expertNotificationStatus(running.copy(appliedRevision = null), true))
        assertEquals(ExpertNotificationStatus.APPLYING, expertNotificationStatus(running.copy(applying = true), true))
    }

    @Test fun aFaultInOneExitDoesNotAnnounceAWholeTunnelRecovery() {
        val issue = running.copy(exits = listOf(ExpertExitState(ExpertExitKey("test"), ExitPhase.FAILED)))
        assertEquals(ExpertNotificationStatus.ATTENTION, expertNotificationStatus(issue, true))
        assertEquals(
            ExpertNotificationStatus.ATTENTION,
            expertNotificationStatus(running.copy(networkReason = "status unavailable"), false)
        )
    }

    @Test fun anExitFaultOrCleanupFailureKeepsTheActionVisibleWhileTheRestOfTheSchemeIsWorking() {
        val issue = running.copy(retiredCleanupFailures = listOf(ExpertRetiredCleanupFailure(1, "exit_stop_failed")))
        assertEquals(ExpertNotificationStatus.ATTENTION, expertNotificationStatus(issue, false))
        for (status in ExpertNotificationStatus.entries) {
            assertEquals(status == ExpertNotificationStatus.ACTIVE, status.tone == VpnTone.GOOD)
            assertEquals(status == ExpertNotificationStatus.ACTIVE, status.link == EdgeLink.HEALTHY)
            assertEquals(status.link == EdgeLink.LOST, expertNeedsAttention(status))
        }
    }

    @Test fun attentionMatchesProblemStates() {
        assertFalse(expertNeedsAttention(ExpertNotificationStatus.ACTIVE))
        assertFalse(expertNeedsAttention(ExpertNotificationStatus.STARTING))
        assertFalse(expertNeedsAttention(ExpertNotificationStatus.STOPPING))
        assertFalse(expertNeedsAttention(ExpertNotificationStatus.STOPPED))
        assertTrue(expertNeedsAttention(ExpertNotificationStatus.FAILED))
        assertTrue(expertNeedsAttention(ExpertNotificationStatus.OFFLINE))
        assertTrue(expertNeedsAttention(ExpertNotificationStatus.RECOVERING))
    }
}
