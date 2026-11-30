package app.lernet.desktop

import app.lernet.engine.policy.VpnStatus

import app.lernet.desktop.expert.ExpertPhase
import app.lernet.engine.text.StatusWords
import org.junit.Assert.assertEquals
import org.junit.Test

class TrayChromeTest {
    @Test
    fun vpnRunningLooksOnEvenBeforeHealthCheck() {
        val chrome = trayChrome(null, false, VpnStatus.ONLINE)
        assertEquals("lernet-icon-running.png", chrome.icon)
        assertEquals(StatusWords.chrome(StatusWords.CONNECTED), chrome.tooltip)
    }

    @Test
    fun vpnRunningWithHealthFailuresLooksFailed() {
        val chrome = trayChrome(null, false, VpnStatus.NO_REPLY)
        assertEquals("lernet-icon-failed.png", chrome.icon)
        assertEquals(StatusWords.chrome(StatusWords.NO_REPLY), chrome.tooltip)
    }

    @Test
    fun vpnStartingAndReconnectingLookOn() {
        assertEquals("lernet-icon-pending.png", trayChrome(null, false, VpnStatus.STARTING).icon)
        assertEquals(StatusWords.chrome(StatusWords.CONNECTING), trayChrome(null, false, VpnStatus.STARTING).tooltip)
        assertEquals("lernet-icon-pending.png", trayChrome(null, false, VpnStatus.RECONNECTING).icon)
        assertEquals(StatusWords.chrome(StatusWords.RECONNECTING), trayChrome(null, false, VpnStatus.RECONNECTING).tooltip)
    }

    @Test
    fun offAndFailed() {
        assertEquals("lernet-icon.png", trayChrome(null, false, VpnStatus.OFF).icon)
        assertEquals(StatusWords.chrome(StatusWords.OFF), trayChrome(null, false, VpnStatus.OFF).tooltip)
        assertEquals("lernet-icon-failed.png", trayChrome(null, false, VpnStatus.FAILED).icon)
        assertEquals(StatusWords.chrome(StatusWords.FAILED), trayChrome(null, false, VpnStatus.FAILED).tooltip)
    }

    @Test
    fun expertOnUsesExpertLabelAndRunningIcon() {
        for (phase in listOf(ExpertPhase.STARTING, ExpertPhase.RUNNING, ExpertPhase.APPLYING, ExpertPhase.STOPPING)) {
            val chrome = trayChrome(phase, expertTunnelError = false, VpnStatus.OFF)
            assertEquals(phase.name, "lernet-icon-running.png", chrome.icon)
            assertEquals(phase.name, StatusWords.chrome(StatusWords.EXPERT), chrome.tooltip)
        }
    }

    @Test
    fun expertFailedOrExitErrorLooksFailed() {
        assertEquals("lernet-icon-failed.png", trayChrome(ExpertPhase.FAILED, false, VpnStatus.OFF).icon)
        assertEquals(StatusWords.chrome(StatusWords.FAILED), trayChrome(ExpertPhase.FAILED, false, VpnStatus.OFF).tooltip)
        val error = trayChrome(ExpertPhase.RUNNING, expertTunnelError = true, VpnStatus.OFF)
        assertEquals("lernet-icon-failed.png", error.icon)
        assertEquals(StatusWords.chrome(StatusWords.NO_REPLY), error.tooltip)
    }

    @Test
    fun expertOwnsOverVpn() {
        val chrome = trayChrome(ExpertPhase.RUNNING, false, VpnStatus.NO_REPLY)
        assertEquals("lernet-icon-running.png", chrome.icon)
        assertEquals(StatusWords.chrome(StatusWords.EXPERT), chrome.tooltip)
    }
}
