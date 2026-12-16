package app.lernet.engine.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FlowTrafficTest {
    private val sampler = FlowTrafficSampler()
    private fun sample(time: Long?, bytes: Long, started: Long? = 1) =
        FlowCounters("row", started, time, bytes, bytes * 2)
    private fun feed(vararg rows: FlowCounters) = sampler.update(rows.toList())["row"]

    @Test fun exactReplaysKeepAReadingButAChangedSameStampStartsANewPair() {
        assertNull(feed(sample(2_000, 10)))
        assertEquals(FlowTrafficRate(30, 60), feed(sample(3_000, 40)))
        assertEquals(FlowTrafficRate(30, 60), feed(sample(3_000, 40)))
        assertNull(feed(sample(3_000, 10)))
        assertEquals(FlowTrafficRate(50, 100), feed(sample(4_000, 60)))
        assertNull(feed(sample(4_000, 70, started = 3_900)))
    }

    @Test fun missingAmbiguousAndStaleRowsBreakTheChain() {
        feed(sample(2_000, 10))
        assertNotNull(feed(sample(3_000, 20)))
        assertNull(feed(sample(null, 30)))
        assertNull(feed(sample(4_000, 40)))
        assertNull(feed(sample(10_001, 50)))
        assertEquals(FlowTrafficRate(1, 2), feed(sample(16_001, 56)))
        assertNull(feed(sample(17_001, 60), sample(17_001, 62)))
        assertNull(feed(sample(18_001, 66)))
        assertNull(feed(sample(18_100, -1)))
        assertNull(feed(sample(19_001, 74)))
        assertNull(feed(sample(18_501, 70)))
        assertNull(feed(sample(19_501, 75)))
    }

    @Test fun collisionOrMissingStartCannotCreateASpeedBetweenDifferentIncarnations() {
        assertNull(feed(sample(1_500, 70, started = null)))
        assertNull(feed(sample(2_500, 80, started = null)))
        assertNull(feed(sample(3_500, 90, started = 4_000)))
        assertNull(feed(sample(4_500, 100, started = 4_000)))
        assertNotNull(feed(sample(5_500, 100, started = 4_000)))
    }
}
