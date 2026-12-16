package app.lernet.engine.site

import app.lernet.engine.policy.VpnStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionTapeTest {
    @Test fun aSelectedProxyCannotOverrideTheActualSessionState() {
        val failed = VpnStatus.FAILED
        assertEquals("Ошибка", failed.exitLabel(proxy = true))
        assertEquals("Нет ответа", VpnStatus.NO_REPLY.exitLabel(proxy = true))
        assertEquals("Через прокси", VpnStatus.ONLINE.exitLabel(proxy = true))
        assertEquals("Через VPN", VpnStatus.ONLINE.exitLabel(proxy = false))
    }

    private val request = SiteObservation(
        "one", requireNotNull(SiteAddress.parse("radio.example")), SiteRoute.VPN,
        "Кассета", "Музыка", 120, 400, 0, false, port = 443, transport = "TCP"
    )

    @Test fun noFabricatedOutcomes() {
        assertEquals(TransferMark.SILENT, request.mark)
        assertEquals(TransferMark.OPEN, request.copy(open = true).mark)
        assertEquals(TransferMark.RECEIVED, request.copy(open = true, download = 1).mark)
        assertEquals(TransferMark.BLOCKED, request.copy(route = SiteRoute.BLOCK).mark)
        assertEquals(TransferMark.EMPTY, request.copy(upload = 0).mark)
        assertEquals(TransferMark.EMPTY, request.copy(download = -1).mark)
        assertNull(ConnectionTape.capture(emptyList()))
    }

    @Test fun onlyExactTagsIdentifyARoute() {
        assertEquals(SiteRoute.UNKNOWN, observedRoute(emptyList()))
        assertEquals(SiteRoute.UNKNOWN, observedRoute(listOf("  ", "strange-tag")))
        assertEquals(SiteRoute.VPN, observedRoute(listOf("pipe-indirect")))
        assertEquals(SiteRoute.VPN, observedRoute(listOf("my-blockchain"), known = SiteRoute.VPN))
        assertEquals(SiteRoute.DIRECT, observedRoute(listOf("proxy", " DIRECT ")))
        assertEquals(SiteRoute.BLOCK, observedRoute(listOf("reject"), "proxy"))
        assertEquals(SiteRoute.BLOCK, observedRoute(listOf("boost-12345678-0000-abcd-0000-000000000000-block")))
        assertEquals(SiteRoute.VPN, observedRoute(listOf("boost-12345678-0000-abcd-0000-000000000000-exit-1")))
    }

    @Test fun aSnapshotSurvivesRefreshAndOrdersDistinctConnectionsByStart() {
        val old = request.copy(id = "old", startedAtMs = 100)
        val new = request.copy(id = "new", startedAtMs = 150, download = 12)
        val source = mutableListOf(old, new, request, request.copy(open = true))
        val tape = ConnectionTape.capture(source)!!
        source.clear()
        assertEquals(listOf(old, request, new), tape.entries)
        assertEquals(1, tape.startIndex)
        assertEquals(0, tape.nextSilent(1))
        assertEquals(1, tape.nextSilent(0))
        assertEquals(0 to 2, tape.neighbours(1))
        assertFalse(tape.demo)
    }

    @Test fun onlyComparableAddressesWithStrictlyOrderedClocksHaveNeighbours() {
        val other = requireNotNull(SiteAddress.parse("another.example"))
        val tape = ConnectionTape.capture(
            listOf(
                request.copy(id = "later", startedAtMs = 200, transport = "tcp"),
                request.copy(id = "udp", startedAtMs = 160, transport = "UDP"),
                request.copy(id = "port", startedAtMs = 156, port = 80),
                request.copy(id = "host", startedAtMs = 125, address = other),
                request, request.copy(id = "tied"), request.copy(id = "missing", startedAtMs = null),
            )
        )!!
        assertEquals(0, tape.silentRun(2))
        assertEquals(null to 6, tape.neighbours(2))
        assertEquals(null to null, tape.neighbours(0))
        assertEquals(6, tape.forHost(2).entries.size)
    }

    @Test fun demoIsClearlyFlaggedAndRepeatsTheSameHostAcrossTheGap() {
        val tape = ConnectionTape.demonstration()
        assertTrue(tape.demo)
        assertEquals(3, tape.silent.size)
        val i = tape.startIndex
        val earlier = tape.entries[i]
        val later = tape.entries[tape.neighbours(i).second!!]
        assertEquals(3, tape.silentRun(i))
        assertEquals(3, tape.silentRun(tape.entries.indexOf(later)))
        assertEquals(3, tape.forHost(i).silentRun(tape.forHost(i).startIndex))
        assertEquals(TransferMark.SILENT, earlier.mark)
        assertEquals(TransferMark.RECEIVED, later.mark)
        assertNotEquals(earlier.exit, later.exit)
        assertTrue(tape.forHost(i).demo)
        assertTrue(tape.entries.all { it.address.host.endsWith(".example") })
    }

    @Test fun neverCountAcrossAnOpenOrBlockedConnectionOrAnAmbiguousTimestamp() {
        val first = request.copy(id = "a", startedAtMs = 10)
        val second = request.copy(id = "b", startedAtMs = 20)
        fun runWith(mid: SiteObservation) = ConnectionTape.capture(listOf(request, mid, first))!!.silentRun(2)
        assertEquals(3, runWith(second))
        assertEquals(2, runWith(second.copy(transport = "UDP")))
        assertEquals(1, runWith(second.copy(open = true)))
        assertEquals(1, runWith(second.copy(route = SiteRoute.BLOCK)))
        assertEquals(0, runWith(second.copy(startedAtMs = 10)))
        assertEquals(0, runWith(second.copy(startedAtMs = null)))
    }
}
