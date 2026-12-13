package app.lernet.engine.policy

import org.junit.Assert.*
import org.junit.Test

class SessionTrailTest {
    private var now = 100_000L
    private val history = SessionTrail { now }

    @Test fun ageUsesTheSampleClockAndDetectsRollback() {
        history.record(VpnStatus.ONLINE, "a")
        val point = history.snapshot().single()
        assertEquals(0L, history.ageMs(point))
        now += 1_501
        assertEquals(1_501L, history.ageMs(point))
        now -= 1_502
        assertEquals(-1L, history.ageMs(point))
    }

    @Test fun timeDeltaAndBothDirectionsUseRealSamplesOnly() {
        history.record(VpnStatus.OFF, null)
        assertTrue(history.snapshot().isEmpty())
        fun reading(up: Long, down: Long, generation: Long = 1L): SessionTrail.Point {
            history.record(VpnStatus.ONLINE, "a", generation, up, down)
            return history.snapshot().last()
        }
        assertNull(reading(10, 20).upBps)
        now += 2_000
        val rate = reading(810, 8_020)
        assertEquals(400L, rate.upBps)
        assertEquals(4000L, rate.downBps)
        now += 1_000
        assertEquals(0L, reading(810, 8_020).upBps)
        now += 1_000
        assertNull(reading(1, 2).downBps)
        now += 1_000
        assertNull(reading(2, 20, 2).upBps)
        now += 7_000
        assertNull(reading(10_000, 20_000, 2).upBps)
        now -= 8_000
        assertNull(reading(20_000, 30_000, 2).downBps)
        assertEquals(1, history.snapshot().size)
    }

    @Test fun lostNetworkDoesNotImplyFailoverAndOnlyAVerifiedExitCounts() {
        history.record(VpnStatus.ONLINE, "a", 1, 1, 1)
        now += 500
        history.record(VpnStatus.WAITING_NETWORK, "a")
        now += 500
        history.record(VpnStatus.ONLINE, "a", 1, 10_000, 20_000)
        assertNull(history.snapshot().last().upBps)
        now += 500
        history.record(VpnStatus.RECONNECTING, "b")
        now += 500
        history.record(VpnStatus.CHECKING, "b")
        assertFalse(history.snapshot().any { it.changedExit })
        now += 500
        history.record(VpnStatus.ONLINE, "b")
        assertTrue(history.snapshot().last().changedExit)
        val frozen = history.snapshot()
        now += 500
        history.record(VpnStatus.OFF, null)
        now += 500
        history.record(VpnStatus.ONLINE, "a")
        assertFalse(history.snapshot().last().changedExit)
        assertEquals("b", frozen.last().exitId)
        history.clear()
        assertTrue(history.snapshot().isEmpty())
        assertNull(history.latest.value)
    }

    @Test fun stopsAtTheSampleAndTimeLimits() {
        repeat(2_000) {
            history.record(VpnStatus.ONLINE, "a", 1, it.toLong(), it.toLong())
            now += 500
        }
        assertEquals(SessionTrail.LIMIT, history.snapshot().size)
        now += SessionTrail.HISTORY_MS
        assertTrue(history.snapshot().isEmpty())
    }
}
