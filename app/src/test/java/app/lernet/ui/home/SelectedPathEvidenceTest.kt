package app.lernet.ui.home

import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.policy.TunnelReachability
import app.lernet.ui.controls.EndpointObservation
import org.junit.Assert.*
import org.junit.Test

/** Pure selection and evidence attribution, shared by the Android cassette, connection card and inspector. */
class SelectedPathEvidenceTest {
    private fun profile(id: String) = Profile(id, id, 0, 0, ProfileSource.VLESS, "main", emptyList(), null, null)
    private val a = profile("A")
    private val b = profile("B")
    private val state = HomeUiState(activeProfile = a, profiles = listOf(a,b), groups = listOf(Group("studio", "Студия", listOf("A", "B"))))
    private val live = ConnectionSnapshot.idle().copy(state = ConnectionState.CONNECTED, activeProfileId = "B",
        serverTcpMs = 12L, reachability = TunnelReachability.VERIFIED)

    @Test fun unknownCancelledAndThroughTunnelDoNotClaimAnyDirectMeasurement() {
        assertNull(state.selectedPathEvidence().server)
        listOf(ProfileProbe(), ProfileProbe(running = true).copy(running = false),
            ProfileProbe(reachable = true, tcpMs = 91L, throughTunnel = true), ProfileProbe(reachable = false, throughTunnel = true)).forEach {
            val path = state.copy(probes = mapOf("A" to it)).selectedPathEvidence()
            assertNull(path.serverMs)
            assertNull(path.server)
            assertEquals(listOf("Нет измерения", "Нет измерения", "Нет измерения"), path.readings(false).map { row -> row.value })
        }
    }

    @Test fun completedAndRunningDirectChecksAppearOnTheSelectedCassetteAlone() {
        fun checked(probe: ProfileProbe) = state.copy(probes = mapOf("A" to probe), snapshot = live).selectedPathEvidence()
        assertEquals(EndpointObservation.Checking, checked(ProfileProbe(running = true)).server)
        val failed = checked(ProfileProbe(reachable = false)).readings(false)
        assertEquals(listOf("Нет измерения","Сервер не отвечает","Нет измерения"), failed.map { it.value })
        val measured = checked(ProfileProbe(reachable = true, tcpMs = 27L))
        assertEquals(27L, measured.serverMs)
        assertEquals("Доступна при замере сервера", measured.readings(false).first().value)
        assertEquals("Сеть недоступна", measured.readings(true).first().value)
        assertEquals("Нет измерения", measured.readings(false).last().value)
    }

    @Test fun activeFolderUsesItsActualMemberAndItsSessionOutranksEarlierManualChecks() {
        val folder = state.copy(snapshot = live, settings = state.settings.copy(selectedFolderId = "studio"),
            probes = mapOf("A" to ProfileProbe(tcpMs = 34, reachable = true), "B" to ProfileProbe(reachable = false)))
        val path = folder.selectedPathEvidence()
        assertEquals("B", path.profileId)
        assertEquals(12L, path.serverMs)
        assertEquals("Ответ получен", path.readings(false).last().value)
        assertEquals(12L, folder.copy(activeProfile = b, settings = state.settings).selectedPathEvidence().serverMs)
        val stopped = folder.copy(snapshot = live.copy(state = ConnectionState.DISCONNECTED)).selectedPathEvidence()
        assertEquals("A", stopped.profileId)
        assertEquals(34L, stopped.serverMs)
        assertEquals("Нет измерения", stopped.readings(false).last().value)
        val other = folder.copy(snapshot = live.copy(activeProfileId = "OTHER")).selectedPathEvidence()
        assertEquals("A", other.profileId)
        assertEquals(34L, other.serverMs)
        assertNull(other.session)
    }
}
