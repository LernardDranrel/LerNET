package app.lernet.engine.boost

import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BoostTrafficEvidenceTest : BoostAutomaticFixture() {
    @Test fun evidenceIsScopedToIndependentUnansweredUserHttpsConnections() {
        val detector = BoostTrafficFailures(1_000)
        val first = BoostTraffic("1", "Video.Example.", "primary-out", 1_100, null, 300, 0)
        val ready = first.copy(id = "2", startedAt = 3_000)
        fun inspect(at: Long, vararg flows: BoostTraffic) =
            detector.detect(BoostTrafficSample(flows.toList()), at) { _, exit -> exit == "primary-out" }
        assertTrue(inspect(5_100, first, first, ready).isEmpty())
        assertTrue(inspect(6_900, first, ready.copy(closedAt = 6_000)).isEmpty())
        assertTrue(
            inspect(
                6_900, first.copy(id = "older", startedAt = 999),
                first.copy(id = "private", domain = "intranet.local"), first.copy(id = "direct", outbound = "direct"),
                first.copy(id = "no-uplink", sentBytes = 0), first.copy(id = "unattributed", domain = "1.2.3.4")
            ).isEmpty()
        )
        assertEquals(BoostTrafficCounts(1, 0), detector.counts)
        assertEquals(setOf(domain), inspect(7_000, ready))
        assertTrue(inspect(10_000, first, ready).isEmpty())
        assertEquals(2L, detector.counts.unanswered)
        // A genuine reply aborts a new suspicion. Repeated observations of an old flow count only once.
        val slow = first.copy(id = "3", startedAt = 10_000)
        val next = first.copy(id = "4", startedAt = 15_000)
        assertTrue(inspect(14_001, slow).isEmpty())
        assertTrue(inspect(19_001, slow.copy(receivedBytes = 900), next).isEmpty())
        assertTrue(inspect(108_000, next).isEmpty())
        assertEquals(BoostTrafficCounts(4, 1), detector.counts)

        fun check(port: Int, network: String, inbound: String): BoostTraffic? {
            val route = BoostTraffic.Route(domain, port, network, inbound, "primary-out")
            return BoostTraffic.userHttps("id", route, 1_000, null, 300, 0)
        }
        assertNull(check(443, "tcp", "app-in"))
        assertNull(check(443, "udp", "tun-in"))
        assertNull(check(80, "tcp", "mixed-in"))
        assertNotNull(check(443, "tcp", "mixed-in"))
    }

    @Test fun lateRowsDifferentExitsAndOldMissesCannotTriggerAnUnrelatedProbe() {
        val detector = BoostTrafficFailures(0)
        val first = BoostTraffic("1", domain, "exit1", 1_000L, null, 300, 0)
        val newer = first.copy(id = "2", startedAt = 2_000L, receivedBytes = 9)
        fun see(time: Long, vararg flows: BoostTraffic) = detector.detect(BoostTrafficSample(flows.toList()), time) { _, _ -> true }
        assertTrue(see(2_900, first, newer).isEmpty())
        assertEquals(1, detector.coverage.waiting)
        assertTrue(see(5_001, first, newer).isEmpty())
        val third = first.copy(id = "3", startedAt = 6_000)
        assertTrue(see(40_000, third).isEmpty())
        assertTrue(see(45_000, third.copy(id = "4", startedAt = 41_000, outbound = "exit2")).isEmpty())
        assertTrue(see(100_100, first.copy(id = "5", startedAt = 96_100)).isEmpty())
        assertTrue(see(101_000, first.copy(id = "6", domain = "10.0.0.1", startedAt = 100_999)).isEmpty())
        assertEquals(1, detector.coverage.noDomain)
    }

    @Test fun theReasonsForEmptyCountersExpireWithoutKeepingDiscardedIdsOrHosts() {
        val window = BoostTrafficWindow()
        val detector = BoostTrafficFailures(100_000)
        val now = 110_000L
        val omitted = BoostOmissions(now)
        fun row(port: Int, transport: String?, at: Long = now, entry: String = "tun-in", tag: String? = "proxy") =
            BoostTraffic.userHttps(
                "discarded-identifier", BoostTraffic.Route("discarded.example", port, transport, entry, tag),
                at, null, 33, 99, omitted
            )
        assertNull(row(443, "udp", entry = "app-in"))
        assertNull(row(443, "udp", entry = "custom"))
        assertNull(row(443, "udp", at = now + 1))
        assertNull(row(443, "udp", at = now - 90_001))
        assertTrue(omitted.latest.isEmpty())
        assertNull(row(443, "UDP"))
        assertNull(row(443, "udp", at = now - 1_000))
        assertNull(row(8443, "tcp", entry = "mixed-in"))
        assertNull(row(0, null))
        assertNull(row(443, "tcp", tag = null))
        window.snapshot(emptyList(), now, omitted)
        fun reasons(at: Long): Set<BoostExclusion> {
            val sample = window.sample(at)
            assertFalse(sample.toString().contains("discarded"))
            assertTrue(sample.rows.isEmpty())
            assertTrue(detector.detect(sample, at) { _, _ -> error("No eligible flow") }.isEmpty())
            assertEquals(BoostTrafficCounts(), detector.counts)
            return detector.coverage.exclusions
        }
        val expected = setOf(
            BoostExclusion.UDP_443, BoostExclusion.OTHER_PORT,
            BoostExclusion.INCOMPLETE, BoostExclusion.UNKNOWN_EXIT
        )
        assertEquals(expected, reasons(now))
        window.snapshot(emptyList(), now + 2_000)
        assertEquals(expected, reasons(now + 90_000))
        assertTrue(reasons(now + 90_001).isEmpty())
        val later = now + 95_000
        val next = BoostOmissions(later)
        val other = BoostTraffic.Route("discarded.example", 443, "udp", "tun-in", "proxy")
        BoostTraffic.userHttps("unused", other, later, null, 11, 12, next)
        window.update(emptyList(), later, excluded = next)
        assertEquals(setOf(BoostExclusion.UDP_443), reasons(later))
        window.interrupt()
        assertTrue(reasons(later + 1).isEmpty())
        window.update(emptyList(), later + 2, reset = true, excluded = next)
        assertTrue(reasons(later + 2).isEmpty())
        window.clear()
        assertTrue(window.sample(later + 2).omissions.isEmpty())
    }

    @Test fun aShortCloseAndAnEmptySocketAreExplainedWithoutTurningEitherIntoAFailure() {
        val detector = BoostTrafficFailures(0)
        val silent = BoostTraffic("1", domain, "exit", 1_000L, 4_999L, 12, 0)
        val empty = silent.copy(id = "2", sentBytes = 0, closedAt = null)
        fun read(vararg rows: BoostTraffic) =
            detector.detect(BoostTrafficSample(rows.toList()), 12_000) { _, _ -> true }
        assertTrue(read(silent, empty).isEmpty())
        assertEquals(0, detector.coverage.waiting)
        assertEquals(setOf(BoostExclusion.SHORT_LIVED, BoostExclusion.NO_REQUEST), detector.coverage.exclusions)
        assertEquals(BoostTrafficCounts(), detector.counts)
        assertTrue(read(silent.copy(receivedBytes = 9), empty.copy(receivedBytes = 7)).isEmpty())
        assertTrue(detector.coverage.exclusions.isEmpty())
        assertEquals(BoostTrafficCounts(2, 2), detector.counts)
    }

    @Test fun anOldBurstDoesNotBlockRecoveryForTheRestOfTheSession() {
        val window = BoostTrafficWindow()
        val monitor = BoostTrafficFailures(0)
        val burst = List(4_097) { BoostTraffic("burst-$it", domain, "exit", 5_000, null, 10, 70) }
        window.update(burst, 5_000)
        fun inspect(at: Long) = monitor.detect(window.sample(at), at) { _, _ -> true }
        assertTrue(inspect(5_000).isEmpty())
        assertTrue(monitor.coverage.saturated)
        assertNull(monitor.replyingSince(domain, "exit"))
        assertTrue(window.sample(95_000).limited)
        val recent = List(2) { BoostTraffic("now-$it", domain, "exit", 96_000 + it.toLong(), null, 11, 72) }
        window.update(recent, 97_000)
        assertTrue(inspect(97_000).isEmpty())
        assertFalse(monitor.coverage.saturated)
        assertEquals(96_000L, monitor.replyingSince(domain, "exit"))
        assertEquals(BoostTrafficCounts(4_098, 4_098), monitor.counts)
    }

    @Test fun inputOutlivesTheVisibleListButMissingPollRowsDoNotAcquireFalseSilence() {
        val window = BoostTrafficWindow()
        val flows = List(150) { BoostTraffic("id-$it", domain, "tag", 5_000, null, 5, 0) }
        window.snapshot(flows, 6_000)
        window.snapshot(emptyList(), 11_000)
        assertEquals(150, window.sample(12_000).rows.size)
        val detector = BoostTrafficFailures(1000)
        assertTrue(detector.detect(window.sample(12_000), 12_000) { _, _ -> true }.isEmpty())
        assertEquals(0L, detector.counts.evaluated)
        assertTrue(window.sample(100_000).rows.isEmpty())
    }

    @Test fun delayedReaderTakesItsClockUnderTheSameLockAsThePublishedRows() {
        val window = BoostTrafficWindow()
        val latest = BoostTraffic("fresh", domain, "exit", 3_008, null, 24, 80)
        window.snapshot(listOf(latest), 3_008)
        val rows = window.sample {
            assertTrue(Thread.holdsLock(window))
            3_008L
        }
        assertEquals(listOf(latest), rows.rows)
        assertEquals(3_008L, rows.confirmedThrough)
    }

    @Test fun windowsCannotInferFourSecondsOfSilenceWhileAPollIsPendingOrLost() {
        val window = BoostTrafficWindow()
        val detector = BoostTrafficFailures(0)
        val old = List(2) { BoostTraffic("old-$it", domain, "tag", 1_000, null, 14, 0) }
        fun check(at: Long) = detector.detect(window.sample(at), at) { _, _ -> true }
        window.snapshot(old, 3_900)
        assertTrue(check(6_500).isEmpty())
        assertEquals(2, detector.coverage.waiting)
        window.interrupt()
        assertTrue(check(7_500).isEmpty())
        assertEquals(BoostFeedState.RESTORING, detector.coverage.feed)
        window.snapshot(old, 8_100)
        assertTrue(check(8_500).isEmpty())
        assertEquals(BoostTrafficCounts(), detector.counts)
        assertTrue(detector.coverage.interrupted)
        window.snapshot(old.map { it.copy(receivedBytes = 1) }, 9_000)
        assertTrue(check(9_000).isEmpty())
        assertEquals(BoostTrafficCounts(2, 2), detector.counts)
        val fresh = old.map { it.copy(id = "fresh-${it.id}", startedAt = 9_100) }
        window.snapshot(fresh, 10_000)
        assertTrue(check(16_000).isEmpty())
        window.snapshot(fresh, 16_200)
        assertEquals(setOf(domain), check(16_200))
        assertEquals(BoostTrafficCounts(4, 2), detector.counts)
    }

    @Test fun aReplacementSnapshotCannotCompleteAnOldPairOrCountTheSameRowTwice() {
        val window = BoostTrafficWindow()
        val detector = BoostTrafficFailures(0)
        val first = BoostTraffic("first", domain, "tag", 1_000, null, 20, 0)
        val second = first.copy(id = "second", startedAt = 5_000)
        fun check(at: Long) = detector.detect(window.sample(at), at) { _, _ -> true }
        window.update(listOf(first, second), 5_100, reset = true)
        assertTrue(check(5_800).isEmpty())
        assertEquals(1L, detector.counts.evaluated)
        // The stream broke and re-opened between two scheduler ticks. The old
        // unanswered row disappeared and the originally counted row replied late.
        window.update(listOf(first.copy(receivedBytes = 30)), 9_400, reset = true)
        assertTrue(check(9_700).isEmpty())
        assertEquals(BoostTrafficCounts(1, 1), detector.counts)
        window.update(listOf(first.copy(receivedBytes = 50), second.copy(id = "after", startedAt = 9_600)), 10_000)
        assertTrue(check(14_000).isEmpty())
        assertEquals(BoostTrafficCounts(2, 1), detector.counts)
        assertEquals(BoostFeedState.LIVE, detector.coverage.feed)
        assertTrue(detector.coverage.interrupted)
        window.beginSession()
        assertEquals(BoostTrafficSample(emptyList(), BoostFeedState.SUBSCRIBING), window.sample(14_100))
    }
}
