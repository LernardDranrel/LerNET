package app.lernet.ui.diag

import app.lernet.config.net.AppTraffic
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveConnStatus
import app.lernet.engine.live.LiveConnTracker
import app.lernet.engine.live.LiveVia
import app.lernet.engine.site.SiteRoute
import app.lernet.engine.site.TransferMark
import app.lernet.engine.site.mark
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalEvidenceTest {
    private val request = LiveConn("abc", "app", null, "192.0.2.1", 443, "radio.example", "proxy", LiveVia.PROXY, 300, 0)

    @Test fun displayedMetadataIsSearchableWithoutScanningMessageContent() {
        val row = request.copy(
            uid = 10245, pid = 5432, transport = "tcp", protocol = "tls", ipVersion = 4,
            rule = "final", routeChain = listOf("pipe-West", "proxy"), headers = "PrivateMarker", body = "SecretMarker"
        )
        fun matches(query: String) = journalMatches(row, "Радио", query, JournalFilter.VPN)
        for (query in listOf("uid 10245", "pid 5432", "TCP", "IPv4", "TLS", "итог", "West", "через VPN")) {
            assertTrue(query, matches(query))
        }
        assertFalse(matches("PrivateMarker"))
        assertFalse(matches("SecretMarker"))
        assertFalse(matches("pid 10245"))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun delayedFirstResultCannotOverwriteANewerPingEvenForTheSameRow() = runTest {
        val late = CompletableDeferred<String>()
        var call = 0
        val path = requireNotNull(
            ConnectionSnapshot.idle()
                .journalPath(42, AppTraffic.bind())
        )
        val probe = JournalProbe(request.journalIdentity(), path)
        val pings = JournalPings(this, { path }) {
            if (call++ == 0) withContext(NonCancellable) { late.await().toLong() } else 34L
        }
        pings.start(probe)
        runCurrent()
        pings.start(probe)
        runCurrent()
        late.complete("999")
        runCurrent()
        assertEquals(JournalPing(probe, JournalPingStage.ACCEPTED, 34L), pings.reading.value)
    }

    @Test fun changingPolicyRetiresAnOldJournalConfirmationEvenWithTheSameTun() {
        val off = ConnectionSnapshot.idle()
        val switch = AppTraffic.Handover()
        AppTraffic.set(AppTraffic.Route.Direct)
        try {
            switch.begin()
            assertNull(off.journalPath(42, AppTraffic.bind()))
            switch.ready()
            val active = AppTraffic.bind()
            val path = requireNotNull(off.journalPath(42, active))
            assertEquals(JournalPath.Channel.POLICY, path.channel)
            assertTrue(path.confirm)
            switch.revised()
            assertNull(off.journalPath(42, active))
            assertNotEquals(path, requireNotNull(off.journalPath(42, AppTraffic.bind())))
            switch.interrupt()
            assertNull(off.journalPath(42, AppTraffic.bind()))
        } finally {
            switch.finish()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun anUnconfirmedOrRetiredPathNeverReportsOrOpensACheck() = runTest {
        val binding = AppTraffic.bind()
        val off = ConnectionSnapshot.idle()
        val path = requireNotNull(off.journalPath(2, binding))
        val probe = JournalProbe(request.journalIdentity(), path)
        val next = requireNotNull(off.copy(networkGeneration = 3).journalPath(2, binding))
        var current: JournalPath? = null
        assertEquals(JournalPath.Channel.DIRECT, path.channel)
        assertNull(
            off.copy(state = ConnectionState.CONNECTED, counterGeneration = 1)
                .journalPath(2, binding)
        )
        assertNull(off.copy(waitingForNetwork = true).journalPath(2, binding))
        val late = CompletableDeferred<Long>()
        var attempts = 0
        val pings = JournalPings(this, { current }) {
            attempts++
            late.await()
        }
        pings.start(probe)
        runCurrent()
        assertEquals(0, attempts)
        current = path
        pings.start(probe)
        runCurrent()
        assertEquals(JournalPingStage.CHECKING, pings.reading.value?.stage)
        current = next
        late.complete(52)
        runCurrent()
        assertEquals(JournalPingStage.CHANGED, pings.reading.value?.stage)
        assertNull(pings.reading.value?.elapsedMs)
        pings.start(probe)
        runCurrent()
        assertEquals(1, attempts)
        pings.clear()
        assertNull(pings.reading.value)
    }

    @Test fun aReusedIdAndANewEndpointNeverShareChecksOrPrivatePayloads() {
        val first = request.copy(body = "private content", headers = "private header")
        val key = first.journalIdentity()
        assertEquals(key, request.copy(uplink = 9999).journalIdentity())
        assertNotEquals(key, first.copy(domain = "other.example").journalIdentity())
        assertNotEquals(key, first.copy(createdAt = 123).journalIdentity())
        assertNotEquals(key, first.copy(destPort = 53).journalIdentity())
        assertFalse(key.toString().contains("private"))
        assertEquals("[2001:db8::8]:443", DiagSnapshot.of(first.copy(destHost = "2001:db8::8")).dest)
    }

    @Test fun anOpenRequestIsNotPromotedToASilenceUntilItCloses() {
        val tracker = LiveConnTracker()
        tracker.onRow(request, false)
        val waiting = tracker.onUpdate(request.id, 100, 0)!!
        assertFalse(journalMatches(waiting, "", "", JournalFilter.SILENT))
        assertEquals(TransferMark.OPEN, waiting.siteObservation()?.mark)
        val ended = tracker.onClosed(request.id)!!
        assertTrue(journalMatches(ended, "", "", JournalFilter.SILENT))
        assertEquals(TransferMark.SILENT, ended.siteObservation()?.mark)
    }

    @Test fun unknownAndBlockedRowsDoNotMasqueradeAsBypassesOrTimeouts() {
        val unknown = request.copy(outbound = "", via = LiveVia.OTHER)
        assertFalse(journalMatches(unknown, "", "", JournalFilter.DIRECT))
        assertFalse(journalMatches(unknown, "", "", JournalFilter.VPN))
        assertEquals(SiteRoute.UNKNOWN, unknown.siteObservation()?.route)
        val blocked = unknown.copy(status = LiveConnStatus.UNFINISHED, routeChain = listOf("reject"))
        assertFalse(journalMatches(blocked, "", "", JournalFilter.SILENT))
        assertEquals(TransferMark.BLOCKED, blocked.siteObservation()?.mark)
        assertNull(request.copy(inbound = "mixed/app-in").siteObservation())
    }
}
