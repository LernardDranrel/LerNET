package app.lernet.ui.home

import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.HopIssue
import app.lernet.engine.net.HopStop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeTraceStateTest {
    @Test fun changingTheSavedEndpointCannotRelabelTheInstalledHostsEvidence() {
        val edited = NormalizedOutbound("out", "selected", "socks", """{"server":"edited.example","server_port":1234}""")
        val profile = Profile("p", "Stored", 0, 0, ProfileSource.VLESS, "out", listOf(edited), null, null)
        val live = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED, activeProfileId = "p",
            sessionHost = "installed.example", hopHost = "installed.example",
            hops = listOf(HopStop("192.0.2.1", null, false)), hopChecked = true, hopIssue = HopIssue.CANCELLED, hopFinishedAt = 1234L
        )
        val home = HomeUiState(snapshot = live, profiles = listOf(profile), activeProfile = profile)
        assertSame(live, home.traceForConnection())
        val offline = home.copy(snapshot = live.copy(state = ConnectionState.DISCONNECTED)).traceForConnection()!!
        assertEquals("edited.example", offline.hopHost)
        assertTrue(offline.hops.isEmpty())
        assertNull(offline.hopIssue)
        assertNull(offline.hopFinishedAt)
    }
}
