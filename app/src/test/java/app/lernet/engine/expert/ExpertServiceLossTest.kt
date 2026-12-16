package app.lernet.engine.expert

import app.lernet.config.net.AppTraffic
import app.lernet.engine.policy.TunIdentity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpertServiceLossTest {
    private val identity = TunIdentity("foreground", "first")

    @Test
    fun onlyAConfirmedOwnerCanReceiveTheFailureAndOnlyOnce() {
        val session = ExpertServiceLoss()
        assertNull(session.claim(identity, session, stopping = false))
        session.mark()
        assertTrue(session.failed)
        assertNull(session.claim(null, session, stopping = false))
        assertFalse(session.reported)
        assertEquals(identity, session.claim(identity, session, stopping = false))
        assertTrue(session.reported)
        session.mark()
        assertNull(session.claim(identity, session, stopping = false))
    }

    @Test
    fun aLateCallbackCannotMarkTheNextReservationOrReportItsLoss() {
        val old = ExpertServiceLoss()
        val current = ExpertServiceLoss()
        old.mark()
        assertNull(old.claim(identity, old, stopping = true))
        assertNull(old.claim(identity, current, stopping = false))
        assertFalse(current.failed)
        assertFalse(current.reported)
        current.mark()
        assertNull(old.claim(identity, current, stopping = false))
        assertEquals(identity, current.claim(identity, current, stopping = false))
    }

    @Test
    fun aLinkChangeDuringActivationOrPollRequiresNewEvidenceForThisOwner() {
        val loss = ExpertServiceLoss()
        val transfer = loss.handover
        try {
            transfer.begin()
            transfer.pause()
            transfer.ready()
            assertEquals(AppTraffic.Route.Closed, AppTraffic.route)
            val stale = requireNotNull(transfer.observe())
            transfer.pause()
            assertFalse(stale.resolve(true))
            assertEquals(AppTraffic.Route.Closed, AppTraffic.route)
            assertTrue(requireNotNull(transfer.observe()).resolve(true))
            assertTrue(AppTraffic.route is AppTraffic.Route.Policy)
            val last = requireNotNull(transfer.observe())
            loss.mark()
            assertFalse(last.resolve(true, changed = true))
            assertEquals(AppTraffic.Route.Closed, AppTraffic.route)
        } finally {
            transfer.finish()
        }
    }

    @Test
    fun onlyTheOwningServiceCanPauseRequestsBeforeOrAfterActivation() {
        val prior = AppTraffic.route
        val old = ExpertServiceLoss()
        val current = ExpertServiceLoss()
        try {
            AppTraffic.set(AppTraffic.Route.Direct)
            old.handover.begin()
            old.mark()
            old.handover.ready()
            assertEquals(AppTraffic.Route.Closed, AppTraffic.route)
            old.handover.finish()
            current.handover.begin()
            current.handover.ready()
            val active = AppTraffic.bind()
            old.mark()
            assertTrue(active.current)
            assertTrue(AppTraffic.route is AppTraffic.Route.Policy)
            current.mark()
            assertFalse(active.current)
            assertEquals(AppTraffic.Route.Closed, AppTraffic.route)
            current.handover.finish()
            assertEquals(AppTraffic.Route.Direct, AppTraffic.route)
        } finally {
            old.handover.finish()
            current.handover.finish()
            AppTraffic.set(prior)
        }
    }
}
