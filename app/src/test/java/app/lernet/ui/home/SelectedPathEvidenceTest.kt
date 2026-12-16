package app.lernet.ui.home

import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.RunMode
import app.lernet.engine.policy.TunnelReachability
import app.lernet.ui.controls.EndpointObservation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure selection and evidence attribution, shared by the Android cassette, connection card and inspector. */
class SelectedPathEvidenceTest {
    private fun profile(id: String) = Profile(id, id, 0, 0, ProfileSource.VLESS, "main", emptyList(), null, null)
    private val a = profile("A")
    private val b = profile("B")
    private val state =
        HomeUiState(activeProfile = a, profiles = listOf(a, b), groups = listOf(Group("studio", "Студия", listOf("A", "B"))))
    private val live = ConnectionSnapshot.idle().copy(
        state = ConnectionState.CONNECTED, activeProfileId = "B",
        serverTcpMs = 12L, reachability = TunnelReachability.VERIFIED
    )

    @Test fun unknownCancelledAndThroughTunnelDoNotClaimAnyDirectMeasurement() {
        assertNull(state.selectedPathEvidence().server)
        listOf(
            ProfileProbe(), ProfileProbe(running = true).copy(running = false),
            ProfileProbe(reachable = true, tcpMs = 91L, throughTunnel = true),
            ProfileProbe(reachable = false, throughTunnel = true)
        ).forEach {
            val path = state.copy(probes = mapOf("A" to it)).selectedPathEvidence()
            assertNull(path.serverMs)
            assertNull(path.server)
            assertEquals(listOf("Нет измерения", "Нет измерения", "Нет измерения"), path.readings(false).map { row -> row.value })
        }
    }

    @Test fun idleDiagnosticIsNotLiveEvidenceOrATcpSample() {
        val idle = ProfileProbe(tunnelMs = 81, tunnelChecked = true, measuredAt = 50, diagnostic = true)
        val off = state.copy(probes = mapOf("A" to idle)).selectedPathEvidence()
        assertNull(off.tunnelMs)
        assertNull(off.server)
        val previous = mapOf("B" to idle)
        assertFalse("B" in previous.withLiveReading(live))
        val observed = live.copy(tunnelLatencyMs = 44, tunnelMeasuredAt = 61, runningSinceEpochMs = 55)
        assertEquals(44L, previous.withLiveReading(observed).getValue("B").tunnelMs)
        val newer = mapOf("B" to ProfileProbe(tunnelMs = 33, tunnelChecked = true, measuredAt = 75))
        assertEquals(newer, newer.withLiveReading(observed))
    }

    @Test fun onlyFinishedChecksOnTheLivePathCanSupplyAnHttpStatus() {
        val current = state.copy(activeProfile = b, snapshot = live.copy(tunnelLatencyMs = 100L))
        fun checked(probe: ProfileProbe) = current.copy(probes = mapOf("B" to probe)).selectedPathEvidence()
        val reply = ProfileProbe(tunnelMs = 27L, tunnelChecked = true, httpStatus = 404)
        assertEquals(404, checked(reply).liveCheck?.httpStatus)
        assertEquals(27L, checked(reply).tunnelMs)
        val diagnostic = reply.copy(diagnostic = true)
        assertEquals(diagnostic, checked(diagnostic).diagnostic)
        listOf(diagnostic, reply.copy(running = true), reply.copy(interrupted = true)).forEach {
            assertNull(checked(it).liveCheck)
            assertEquals(100L, checked(it).tunnelMs)
        }
        assertNull(checked(diagnostic.copy(interrupted = true)).diagnostic)
        assertNull(checked(diagnostic.copy(running = true)).diagnostic)
    }

    @Test fun aRecentTimestampAloneCannotAttachACheckToANewSessionOnTheSameCassette() {
        val restarted = live.copy(counterGeneration = 85, runningSinceEpochMs = 100L)
        val late = mapOf("B" to ProfileProbe(tunnelMs = 1486L, tunnelChecked = true, measuredAt = 101L))
        assertFalse("B" in late.withLiveReading(restarted))
        val current = restarted.copy(tunnelLatencyMs = 37L, tunnelMeasuredAt = 100L)
        assertEquals(37L, late.withLiveReading(current).getValue("B").tunnelMs)
    }

    @Test fun completedAndRunningDirectChecksAppearOnTheSelectedCassetteAlone() {
        fun checked(probe: ProfileProbe) = state.copy(probes = mapOf("A" to probe), snapshot = live).selectedPathEvidence()
        assertEquals(EndpointObservation.Checking, checked(ProfileProbe(running = true)).server)
        val failed = checked(ProfileProbe(reachable = false)).readings(false)
        assertEquals(listOf("Нет измерения", "Сервер не отвечает", "Нет измерения"), failed.map { it.value })
        val measured = checked(ProfileProbe(reachable = true, tcpMs = 27L))
        assertEquals(27L, measured.serverMs)
        assertEquals("Доступна при замере сервера", measured.readings(false).first().value)
        assertEquals("Сеть недоступна", measured.readings(true).first().value)
        assertEquals("Нет измерения", measured.readings(false).last().value)
    }

    @Test fun networkLossHidesBothElapsedTimesAndFailuresUntilTheyCanBeCheckedAgain() {
        val folder = state.copy(
            snapshot = live.copy(tunnelLatencyMs = 99L, waitingForNetwork = true),
            settings = state.settings.copy(selectedFolderId = "studio"),
            probes = mapOf("B" to ProfileProbe(reachable = false))
        )
        val path = folder.selectedPathEvidence()
        assertNull(path.serverMs)
        assertNull(path.tunnelMs)
        val rows = path.readings(true)
        assertEquals(listOf("Сеть недоступна", "Ждём сеть", "Ждём сеть"), rows.map { it.value })
        assertNull(rows[1].serverDelay?.millis)
        assertEquals(rows, path.readings(false))
    }

    @Test fun aProxyReportsItsOwnActiveModeEvenIfTheUserChoseVpnForNextTime() {
        val proxy = live.copy(mode = RunMode.PROXY)
        val rows = state.copy(activeProfile = b, snapshot = proxy).selectedPathEvidence().readings(false)
        assertEquals(listOf("Исходная сеть", "Сервер выхода", "Трафик через прокси"), rows.map { it.label })
        assertEquals("Ответ за 12 мс", rows[1].value)
        assertEquals("Ответ получен", rows[2].value)
    }

    @Test fun activeFolderUsesItsActualMemberAndItsSessionOutranksEarlierManualChecks() {
        val folder = state.copy(
            snapshot = live, settings = state.settings.copy(selectedFolderId = "studio"),
            probes = mapOf("A" to ProfileProbe(tcpMs = 34, reachable = true), "B" to ProfileProbe(reachable = false))
        )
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
