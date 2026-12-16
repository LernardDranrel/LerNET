package app.lernet.engine.text

import app.lernet.engine.policy.FlowTrafficRate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowStatusTest {
    @Test fun onlyFreshRatesInTheVisibleSelectionAreAdded() {
        val rate = FlowTrafficRate(110, 220)
        assertEquals(ExpertWords.RATE_INACTIVE, ExpertWords.selectedRate(0, 0, emptyList(), false))
        assertEquals(ExpertWords.RATE_STALE, ExpertWords.selectedRate(2, 0, emptyList(), false))
        assertEquals(ExpertWords.RATE_UNKNOWN, ExpertWords.selectedRate(2, 1, emptyList(), false))
        assertEquals(ExpertWords.eventsRate(110, 220, 1, 3), ExpertWords.selectedRate(3, 2, listOf(rate), false))
        assertEquals("В выборке · " + ExpertWords.eventsRate(220, 440), ExpertWords.selectedRate(2, 2, listOf(rate, rate), true))
    }

    @Test fun anOpenRowIsNotProofOfAnEstablishedConnection() {
        assertEquals(FlowStatus.PENDING, FlowStatus.read(true, "connecting", null, 1_000, 2_000))
        assertEquals(FlowStatus.ACTIVE, FlowStatus.read(true, "active", null, 1_000, 7_000))
        assertEquals(FlowStatus.STALE, FlowStatus.read(true, "active", null, 1_000, 7_001))
        assertEquals(FlowStatus.STALE, FlowStatus.read(true, "active", null, 1_000, 900))
        assertEquals(FlowStatus.UNKNOWN, FlowStatus.read(true, "active", null, null, 2_000))
        assertEquals(FlowStatus.UNKNOWN, FlowStatus.read(null, "active", null, 1_000, 2_000))
    }

    @Test fun aRouteDecisionIsDistinctFromAConnectionError() {
        assertEquals(FlowStatus.CLOSED, FlowStatus.read(false, "closed", null, null, 2_000))
        assertEquals(FlowStatus.BLOCKED, FlowStatus.read(false, "blocked", null, null, 2_000))
        assertEquals(FlowStatus.REJECTED, FlowStatus.read(false, "rejected", null, null, 2_000))
        assertEquals(FlowStatus.FAILED, FlowStatus.read(false, "closed", "timeout", null, 2_000))
        assertEquals(FlowStatus.FAILED, FlowStatus.read(false, "failed", null, null, 2_000))
        assertFalse(FlowStatus.failed("blocked", "timeout"))
    }

    @Test fun theClockCannotExtendOrReverseAnObservation() {
        assertEquals(5_000L, FlowStatus.elapsedMs(1_000L, true, 6_000L, null, 60_000L))
        assertEquals(4_000L, FlowStatus.elapsedMs(1_000L, false, 6_000L, 5_000L, 60_000L))
        assertFalse(FlowStatus.longLived(1_000L, true, 30_999L, 60_000L))
        assertTrue(FlowStatus.longLived(1_000L, true, 31_000L, 60_000L))
        assertFalse(FlowStatus.longLived(1_000L, true, 31_000L, 30_999L))
        assertNull(FlowStatus.elapsedMs(1_000L, true, null, null, 60_000L))
        assertNull(FlowStatus.elapsedMs(1_000L, false, 6_000L, null, 60_000L))
        assertNull(FlowStatus.elapsedMs(1_000L, null, 6_000L, null, 60_000L))
        assertNull(FlowStatus.elapsedMs(0L, true, 6_000L, null, 60_000L))
    }
}
