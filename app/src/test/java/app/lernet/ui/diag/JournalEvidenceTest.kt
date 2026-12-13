package app.lernet.ui.diag

import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveConnStatus
import app.lernet.engine.live.LiveConnTracker
import app.lernet.engine.live.LiveVia
import app.lernet.engine.site.SiteRoute
import app.lernet.engine.site.TransferMark
import app.lernet.engine.site.mark
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withContext

class JournalEvidenceTest {
    private val request = LiveConn("abc", "app", null, "192.0.2.1", 443, "radio.example", "proxy", LiveVia.PROXY, 300, 0)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun delayedFirstResultCannotOverwriteANewerPingEvenForTheSameRow() = runTest {
        val late = CompletableDeferred<String>()
        var call = 0
        val pings = JournalPings(this) {
            if (call++ == 0) withContext(NonCancellable) { late.await() } else "34 мс"
        }
        pings.start(request)
        runCurrent()
        pings.start(request)
        runCurrent()
        late.complete("999 мс")
        runCurrent()
        assertEquals(JournalPing(request.id, "34 мс"), pings.reading.value)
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
