package app.lernet.engine.boost

import java.nio.file.Files
import java.nio.file.Paths
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class BoostAutomaticTest {
    @get:Rule val scratch = TemporaryFolder.builder().assureDeletion().build()
    private val domain = "video.example"
    private val exit = BoostRevision("exit", "current")
    private val spare = BoostRevision("spare", "current")
    private val primary = BoostCandidate("main", "probe-main", "DE", "a", null)
    private val reserve = BoostCandidate("reserve", "reserve-out", "DE", "b", null)
    private val abroad = BoostCandidate("foreign", "foreign-out", "NL", "c", null)
    private val network = BoostNetwork.identify("fixture", "Тестовая сеть")
    private val timeout = BoostProbe(BoostOutcome.TIMEOUT)

    private fun automaticPlan(): BoostPlan {
        val directory = scratch.newFolder().toPath()
        val exits = listOf(reserve, abroad).map { BoostAutoExit(it.tag, it.tag, directory.resolve("${it.tag}.json").toString()) }
        return BoostPlan(
            "folder", emptyList(), listOf(primary, abroad, reserve), "blocked", true,
            BoostAutoPlan("primary-out", exits)
        ).also { assertTrue(it.prepareAutomaticRoutes()) }
    }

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

        assertNull(BoostTraffic.userHttps("id", domain, 443, "tcp", "app-in", "primary-out", 1_000, null, 300, 0))
        assertNull(BoostTraffic.userHttps("id", domain, 443, "udp", "tun-in", "primary-out", 1_000, null, 300, 0))
        assertNull(BoostTraffic.userHttps("id", domain, 80, "tcp", "mixed-in", "primary-out", 1_000, null, 300, 0))
        assertNotNull(BoostTraffic.userHttps("id", domain, 443, "tcp", "mixed-in", "primary-out", 1_000, null, 300, 0))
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
                "discarded-identifier", "discarded.example", port, transport, entry, tag,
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
        BoostTraffic.userHttps("unused", "discarded.example", 443, "udp", "tun-in", "proxy", later, null, 11, 12, next)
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

    @Test fun replacingTheServerWithinAMinuteNeverTransfersSilenceToTheNewExit() = runTest {
        val now = { 1_000L + testScheduler.currentTime }
        val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
        fun attach(version: String, reply: Long) {
            val first = primary.copy(fingerprint = version)
            val plan = automaticPlan().copy(candidates = listOf(first, abroad, reserve))
            val transfer = BoostTraffic(version, domain, "primary-out", now(), null, 25, reply)
            runtime.attach(
                version, plan,
                BoostAccess(
                    { true }, { true }, { network },
                    probe = { _, _ -> error("A single silent flow must never start a probe") },
                    select = { _, _ -> false }, traffic = { BoostTrafficSample(listOf(transfer)) }
                )
            )
        }
        try {
            attach("old", 0)
            advanceTimeBy(5_001)
            assertEquals(BoostTrafficCounts(1, 0), runtime.history.record.value.periods.single().counts)
            attach("replacement", 101)
            advanceTimeBy(5_001)
            val periods = runtime.history.record.value.periods
            assertEquals(2, periods.size)
            assertEquals(listOf(BoostTrafficCounts(1, 0), BoostTrafficCounts(1, 1)), periods.map { it.counts })
            assertEquals(listOf(BoostRevision("main", "old"), BoostRevision("main", "replacement")), periods.map { it.exit })
            assertFalse(periods.toString().contains("replacement"))
            val hour = BoostTimeline.build(periods, "folder", network.id, BoostRange.HOUR, now())
            assertEquals(BoostTrafficCounts(2, 1), hour.total)
            assertEquals(2, hour.totals.size)
            assertEquals(2, hour.exitsByBar.last().size)
            assertEquals(hour.exitsByBar.last(), hour.totals)
        } finally {
            runtime.detach()
        }
    }

    @Test fun aggregateKeepsNoHostsAndCorrectsALateReplyInItsOriginalMinute() {
        val history = BoostTrafficHistory()
        val detector = BoostTrafficFailures(1_000) { _, at, reply ->
            history.count("work", network, exit, at, reply)
        }
        val slow = BoostTraffic("12345", domain, "tag", 58_000, null, 33, 0)
        detector.detect(BoostTrafficSample(listOf(slow)), 63_000) { _, _ -> true }
        history.flush(63_000)
        assertEquals(1L, history.record.value.periods.single().counts.unanswered)
        detector.detect(BoostTrafficSample(listOf(slow.copy(receivedBytes = 88))), 78_000) { _, _ -> false }
        history.flush(78_000)
        val sample = history.record.value.periods.single()
        assertEquals(0L, sample.startMs)
        assertEquals(BoostTrafficCounts(1, 1), sample.counts)
        assertFalse(sample.toString().contains(domain))
        history.flush(BoostJournal.DAY_MS + 60_000)
        assertTrue(history.record.value.periods.isEmpty())
    }

    @Test fun anAcknowledgementSettlesOnlyOneConnectionToTheOriginalServerEvenWhenDeliveredTwice() {
        val history = BoostTrafficHistory()
        val updated = exit.copy(fingerprint = "new-secret-reference")
        val first = requireNotNull(history.count("work", network, exit, 400, false))
        history.count("work", network, exit, 500, false)
        val next = requireNotNull(history.count("work", network, updated, 9_000, false))
        first.confirm()
        first.confirm()
        history.flush(11_000)
        val periods = history.record.value.periods
        assertEquals(2, periods.size)
        assertEquals(BoostTrafficCounts(2, 1), periods.single { it.exit == exit }.counts)
        assertEquals(BoostTrafficCounts(1, 0), periods.single { it.exit == updated }.counts)
        assertFalse(periods.toString().contains(updated.fingerprint))
        next.confirm()
        history.flush(11_500)
        val updatedPeriods = history.record.value.periods
        assertEquals(BoostTrafficCounts(2, 1), updatedPeriods.single { it.exit == exit }.counts)
        assertEquals(BoostTrafficCounts(1, 1), updatedPeriods.single { it.exit == updated }.counts)
    }

    @Test fun chartKeepsBoundaryMinutesAndTotalsConsistentAcrossExitsAndNetworks() {
        val now = 2_000_000_000L
        val minute = now - now.mod(60_000L)
        val mobile = BoostNetwork.identify("mobile", "Мобильная сеть")
        val rows = listOf(
            BoostPeriod("work", network, exit, minute, BoostTrafficCounts(7, 5)),
            BoostPeriod("work", network, exit, minute - 14 * 60_000L, BoostTrafficCounts(3, 0)),
            BoostPeriod("work", network, exit, minute - 15 * 60_000L, BoostTrafficCounts(19, 18)),
            BoostPeriod("work", mobile, spare, minute - 60_000L, BoostTrafficCounts(5, 5)),
            BoostPeriod("old", network, exit, minute - 60_000L, BoostTrafficCounts(1, 0)),
            BoostPeriod("work", network, exit, minute + 60_000L, BoostTrafficCounts(1, 1)),
        )
        val quarter = BoostTimeline.build(rows, "work", network.id, BoostRange.QUARTER, now)
        assertEquals(BoostTrafficCounts(10, 5), quarter.total)
        assertEquals(3L, quarter.bars.first().evaluated)
        assertEquals(7L, quarter.bars.last().evaluated)
        val hour = BoostTimeline.build(rows, "work", null, BoostRange.HOUR, now)
        assertEquals(BoostTrafficCounts(34, 28), hour.total)
        assertEquals(BoostTrafficCounts(5, 5), hour.totals.getValue(spare))
        for (timeline in listOf(quarter, hour)) {
            assertEquals(timeline.bars, timeline.exitsByBar.map { it.values.fold(BoostTrafficCounts(), BoostTrafficCounts::plus) })
            val combined = timeline.exitsByBar.flatMap { it.entries }.groupBy { it.key }.mapValues { (_, rows) ->
                rows.fold(BoostTrafficCounts()) { sum, row -> sum + row.value }
            }
            assertEquals(timeline.totals, combined)
        }
        assertEquals(setOf(exit, spare), hour.exitsByBar.last().keys)
        assertEquals(BoostTrafficCounts(7, 5), hour.exitsByBar.last()[exit])
    }

    @Test fun anOlderHourExpandsToItsOwnMinutesWithoutQuietGapsOrOtherNetworksBecomingFailures() {
        val minute = 60_000L
        val now = 15_011 * minute
        val start = now - 119 * minute
        val mobile = BoostNetwork.identify("mobile", "Мобильная сеть")
        val periods = listOf(
            BoostPeriod("work", network, exit, start - minute, BoostTrafficCounts(40, 35)),
            BoostPeriod("work", network, exit, start, BoostTrafficCounts(3, 2)),
            BoostPeriod("work", network, spare, start, BoostTrafficCounts(4, 4)),
            BoostPeriod("work", mobile, spare, start, BoostTrafficCounts(30, 2)),
            BoostPeriod("else", network, exit, start + minute, BoostTrafficCounts(22, 8)),
            BoostPeriod("work", network, exit, start + 59 * minute, BoostTrafficCounts(1, 1)),
            BoostPeriod("work", network, exit, start + 60 * minute, BoostTrafficCounts(8, 8)),
        )
        val observations = listOf(
            BoostMinute("work", network, start + minute, setOf(BoostMark.OBSERVED)),
            BoostMinute("work", network, start + 2 * minute, setOf(BoostMark.OBSERVED)),
            BoostMinute("work", network, start + 3 * minute, setOf(BoostMark.INTERRUPTED)),
            BoostMinute("work", mobile, start + 4 * minute, setOf(BoostMark.OVERLOAD)),
        )
        val chart = BoostTrafficChart(BoostHistory(periods, observations), "work", network.id, BoostRange.DAY, now)
        val rows = chart.minutesIn(22)
        assertEquals(5, rows.size)
        assertEquals(start, chart.startOf(22))
        assertEquals(start + 60 * minute - 1, chart.endOf(22))
        assertEquals(now, chart.endOf(23))
        assertEquals(BoostTrafficCounts(8, 7), rows.map { it.bar.counts }.fold(BoostTrafficCounts(), BoostTrafficCounts::plus))
        assertEquals(chart.timeline.exitsByBar[22].keys, rows.first().bar.exits.keys)
        assertEquals(listOf(start, start + 3 * minute), rows.filter { it.attention }.map { it.first })
        assertEquals(start + 2 * minute, rows[1].last)
        assertEquals(setOf(BoostMark.OBSERVED), rows[1].bar.marks)
        assertTrue(rows[3].bar.marks.isEmpty())
        assertEquals(start + 58 * minute, rows[3].last)
        assertEquals(BoostTrafficCounts(8, 8), chart.minutesIn(23).first().bar.counts)
    }

    @Test fun everyMinuteSelectionAddsUpToTheSameColumnIncludingBothRevisionsAndTheOpenMinute() {
        val now = 90_000_032L
        val minute = 60_000L
        val start = now - now.mod(minute)
        val old = BoostRevision(exit.profileId, "older")
        val samples = listOf(
            BoostPeriod("work", network, old, start, BoostTrafficCounts(3, 1)),
            BoostPeriod("work", network, exit, start, BoostTrafficCounts(7, 6)),
            BoostPeriod("work", network, exit, start - 4 * minute, BoostTrafficCounts(2, 1)),
            BoostPeriod("work", network, exit, start + minute, BoostTrafficCounts(9, 9)),
        )
        for (range in BoostRange.entries) {
            val chart = BoostTrafficChart(BoostHistory(samples), "work", null, range, now)
            val index = chart.timeline.bars.lastIndex
            val lines = chart.minutesIn(index)
            assertEquals(chart.timeline.bars[index], lines.map { it.bar.counts }.fold(BoostTrafficCounts(), BoostTrafficCounts::plus))
            assertEquals(setOf(exit, old), lines.last().bar.exits.keys)
            assertEquals(start, lines.last().first)
            assertEquals(now, chart.endOf(index))
            assertTrue(runCatching { chart.minutesIn(index + 1) }.isFailure)
            assertTrue(runCatching { chart.minutesIn(-1) }.isFailure)
        }
    }

    @Test fun clearingOneFolderSurvivesReopeningAndDoesNotAffectTheOthers() = runTest {
        val path = scratch.newFolder().toPath().resolve("boost.jsonl")
        val now = { 100_000L }
        val journal = BoostJournal(path, now)
        val runtime = BoostRuntime(backgroundScope, journal, now, StandardTestDispatcher(testScheduler))
        for (folder in listOf("private", "other")) {
            journal.record(BoostObservation(folder, "s", "https://$folder.example/", "exit", network, now(), BoostOutcome.REPLY, 12))
            runtime.history.count(folder, network, exit, now(), true)
        }
        runtime.history.flush(now())
        assertTrue(runtime.forgetHistory("private"))
        assertEquals("other", runtime.history.record.value.periods.single().folderId)
        assertEquals("other", BoostJournal(path, now).observations.value.single().folderId)
        assertFalse(Files.readString(path).contains("private"))
    }

    @Test fun clearingWhileAnUnansweredConnectionIsPendingCannotRestoreItsGraphPoint() = runTest {
        val now = { 119_000L + testScheduler.currentTime }
        val runtime = BoostRuntime(backgroundScope, now = now, dispatcher = StandardTestDispatcher(testScheduler))
        val pending = BoostTraffic("pending", domain, "primary-out", now(), null, 25, 0)
        var rows = listOf(pending)
        runtime.attach(
            "core", automaticPlan(),
            BoostAccess(
                { true }, { true }, { network },
                probe = { _, _ -> error("Only one incomplete flow") },
                select = { _, _ -> false }, traffic = { BoostTrafficSample(rows) }
            )
        )
        advanceTimeBy(2_001)
        assertEquals(1, runtime.activity.value.coverage!!.waiting)
        assertTrue(runtime.forgetHistory("folder"))
        val newer = pending.copy(id = "fresh", domain = "other.example", startedAt = now(), receivedBytes = 2)
        rows = listOf(pending, newer)
        advanceTimeBy(3_001)
        assertEquals(BoostTrafficCounts(2, 1), runtime.activity.value.traffic)
        val view = runtime.inspection
        val window = requireNotNull(view.available.value)
        assertEquals("other.example", view.read(window)?.rows?.single()?.domain)
        val history = runtime.history.record
        assertEquals(listOf(120_000L), history.value.periods.map { it.startMs })
        rows = listOf(pending.copy(receivedBytes = 8), newer)
        advanceTimeBy(1_001)
        assertEquals(BoostTrafficCounts(2, 2), runtime.activity.value.traffic)
        assertEquals(BoostTrafficCounts(1, 1), history.value.periods.single().counts)
        assertEquals(BoostTrafficCounts(1, 1), view.read(window)?.total)
        runtime.detach()
    }

    @Test fun aLateReplyAfterClearingHistoryCannotRewriteAnotherConnectionInTheSameMinute() = runTest {
        val now = { 1_000L + testScheduler.currentTime }
        val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
        val old = BoostTraffic("old", domain, "primary-out", now(), null, 25, 0)
        var rows = listOf(old)
        runtime.attach(
            "core", automaticPlan(),
            BoostAccess(
                { true }, { true }, { network },
                probe = { _, _ -> error("Unrelated connections must not trigger a probe") },
                select = { _, _ -> false }, traffic = { BoostTrafficSample(rows) }
            )
        )
        runCurrent()
        advanceTimeBy(5_001)
        fun chart() = runtime.history.record.value.periods.single().counts
        assertEquals(BoostTrafficCounts(1, 0), chart())
        assertTrue(runtime.forgetHistory("folder"))
        assertTrue(runtime.history.record.value.periods.isEmpty())
        val recent = old.copy(id = "new", domain = "other.example", startedAt = now())
        rows = listOf(old, recent)
        advanceTimeBy(5_001)
        assertEquals(BoostTrafficCounts(1, 0), chart())
        rows = listOf(old.copy(receivedBytes = 25), recent)
        advanceTimeBy(1_001)
        assertEquals(BoostTrafficCounts(2, 1), runtime.activity.value.traffic)
        assertEquals(BoostTrafficCounts(1, 0), chart())
        rows = listOf(recent.copy(receivedBytes = 1))
        advanceTimeBy(1_001)
        assertEquals(BoostTrafficCounts(2, 2), runtime.activity.value.traffic)
        assertEquals(BoostTrafficCounts(1, 1), chart())
        runtime.detach()
    }

    @Test fun aHandoverDuringTheReadCannotWriteTheNewBatchToTheOldNetwork() = runTest {
        val alternate = BoostNetwork.identify("other", "Другой кабель")
        for (sameId in listOf(false, true)) {
            val plan = automaticPlan()
            val tag = requireNotNull(plan.automatic).ordinaryTag
            val clock = { 1_000L + testScheduler.currentTime }
            val runtime = BoostRuntime(backgroundScope, BoostJournal(now = clock), clock, StandardTestDispatcher(testScheduler))
            var source = network
            var generation = 1L
            var armed = false
            var valid = false
            fun sample(id: String) = BoostTrafficSample(listOf(BoostTraffic(id, domain, tag, clock(), null, 47, 150)))
            runtime.attach(
                "test", plan,
                BoostAccess(
                    { true }, { true }, { source },
                    probe = { _, _ -> error("No checks") }, select = { _, _ -> error("No switches") },
                    traffic = {
                        when {
                            armed -> {
                                armed = false
                                if (sameId) generation++ else source = alternate
                                sample("ambiguous")
                            }
                            valid -> sample("current")
                            else -> BoostTrafficSample(emptyList())
                        }
                    }, networkRevision = { generation }
                )
            )
            try {
                runCurrent()
                armed = true
                advanceTimeBy(2_500)
                assertFalse(armed)
                assertTrue(runtime.history.record.value.periods.isEmpty())
                valid = true
                advanceTimeBy(2_000)
                val period = runtime.history.record.value.periods.single()
                assertEquals(source, period.network)
                assertEquals(BoostTrafficCounts(1, 1), period.counts)
            } finally {
                runtime.detach()
            }
        }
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

    @Test fun recoveryKeepsTotalsAndDoesNotConvertAListenerFailureIntoAPassiveCheck() = runTest {
        val now = { 1_000L + testScheduler.currentTime }
        val window = BoostTrafficWindow()
        val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
        runtime.attach(
            "core", automaticPlan(),
            BoostAccess(
                { true }, { true }, { network },
                probe = { _, _ -> error("No HTTPS checks across the gap") },
                select = { _, _ -> error("No exit change") }, traffic = { window.sample(now()) }
            )
        )
        runCurrent()
        assertEquals(BoostFeedState.SUBSCRIBING, runtime.activity.value.coverage!!.feed)
        val row = BoostTraffic("first", domain, "primary-out", now(), null, 20, 0)
        window.update(listOf(row, row.copy(id = "reply", receivedBytes = 20)), now(), reset = true)
        advanceTimeBy(5_100)
        assertEquals(BoostTrafficCounts(2, 1), runtime.activity.value.traffic)
        window.interrupt()
        advanceTimeBy(1_500)
        val interrupted = runtime.activity.value
        assertEquals(BoostFeedState.RESTORING, interrupted.coverage!!.feed)
        assertEquals("Boost · восстанавливаем наблюдение", interrupted.summary())
        assertEquals(BoostTrafficCounts(2, 1), interrupted.traffic)
        window.update(emptyList(), now(), reset = true)
        window.update(listOf(row.copy(id = "new", startedAt = now())), now())
        advanceTimeBy(8_000)
        val recovered = runtime.activity.value
        assertEquals(BoostFeedState.LIVE, recovered.coverage!!.feed)
        assertEquals(BoostTrafficCounts(3, 1), recovered.traffic)
        assertEquals("Boost · с ответом 1 из 3", recovered.summary())
        assertTrue(recovered.discovered.isEmpty())
        assertTrue(runtime.journal.observations.value.isEmpty())
        runtime.detach()
    }

    @Test fun networkHandoverRetiresPreviousDomainOverrideEvenForSameNetworkName() = runTest {
        val plan = automaticPlan()
        val now = { 1_000L + testScheduler.currentTime }
        val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
        val path = Paths.get(plan.automatic!!.exits.first().file)
        var networkRevision = 1L
        val flows = List(2) { BoostTraffic("$it", domain, "primary-out", now(), null, 20L, 0L) }
        runtime.attach(
            "core", plan,
            BoostAccess(
                { true }, { true }, { network },
                probe = { exit, _ -> if (exit == primary) timeout else BoostProbe.reply(22) },
                select = { _, _ -> error("No manual selector") },
                traffic = { BoostTrafficSample(flows) }, networkRevision = { networkRevision }
            )
        )
        advanceTimeBy(15_000)
        assertTrue(Files.readString(path).contains(domain))
        assertEquals(2L, runtime.history.record.value.periods.single().counts.unanswered)
        networkRevision++
        advanceTimeBy(3_000)
        assertFalse(Files.readString(path).contains(domain))
        assertTrue(runtime.activity.value.discovered.isEmpty())
        assertEquals(0L, runtime.activity.value.traffic!!.evaluated)
        assertEquals(2, runtime.journal.observations.value.size)
    }

    @Test fun sameDomainRuleCannotFollowANativeRetryOntoADifferentNetwork() = runTest {
        val mobile = BoostNetwork.identify("other", "Мобильная сеть")
        for (next in listOf(network, mobile, null)) {
            val plan = automaticPlan()
            val now = { 1_000L + testScheduler.currentTime }
            val runtime = BoostRuntime(backgroundScope, now = now, dispatcher = StandardTestDispatcher(testScheduler))
            val path = Paths.get(plan.automatic!!.exits.first().file)
            var current: BoostNetwork? = network
            var generation = 1L
            val flows = List(2) { BoostTraffic("$it", domain, "primary-out", now(), null, 20L, 0L) }
            val access = BoostAccess(
                { true }, { true }, { current },
                probe = { exit, _ -> if (exit == primary) timeout else BoostProbe.reply(22) },
                select = { _, _ -> error("No manual selector") }, traffic = { BoostTrafficSample(flows) },
                networkRevision = { generation }
            )
            runtime.attach("first", plan, access)
            advanceTimeBy(15_000)
            assertTrue(Files.readString(path).contains(domain))
            runtime.detach()
            current = next
            if (next == network) generation++
            runtime.attach("retry", plan, access)
            runCurrent()
            assertFalse("A previous network's rule survived on $next", Files.readString(path).contains(domain))
            assertTrue(runtime.activity.value.discovered.isEmpty())
            assertEquals(next, runtime.activity.value.network)
            if (next == null) {
                current = network
                advanceTimeBy(2_000)
                assertFalse(Files.readString(path).contains(domain))
            }
            assertEquals(0L, runtime.activity.value.traffic!!.evaluated)
            assertEquals(2L, runtime.history.record.value.periods.single().counts.unanswered)
            runtime.detach()
        }
    }

    @Test fun losingConnectivityDropsTheOverrideBeforeTheNextNetworkAppears() = runTest {
        val plan = automaticPlan()
        val rules = BoostAutoRoutes(plan.automatic!!)
        assertTrue(rules.select(domain, reserve.tag))
        var online = true
        val runtime = BoostRuntime(backgroundScope, dispatcher = StandardTestDispatcher(testScheduler))
        runtime.attach(
            "core", plan,
            BoostAccess(
                { true }, { true }, { network.takeIf { online } },
                probe = { _, _ -> error("No traffic to check") }, select = { _, _ -> error("No selector") }
            )
        )
        runCurrent()
        assertEquals(BoostPhase.RESERVE, runtime.activity.value.services.values.single().phase)
        online = false
        advanceTimeBy(1_100)
        assertNull(BoostAutoRoutes(plan.automatic).selected(domain))
        assertTrue(runtime.activity.value.discovered.isEmpty())
        assertNull(runtime.activity.value.network)
        online = true
        advanceTimeBy(1_100)
        assertEquals(network, runtime.activity.value.network)
        assertEquals(BoostTrafficCounts(), runtime.activity.value.traffic)
    }

    @Test fun recentTrafficKeepsExitRevisionsSeparateAndAgesOutEvenWhenPollingStops() {
        val tracker = BoostTrafficFailures(5_000)
        val exits = mapOf("old" to exit, "new" to exit.copy(fingerprint = "updated"))
        val row = BoostTraffic("one", "Video.Example.", "old", 5_000, 5_500, 35, 40)
        val rows = listOf(
            row, row.copy(id = "two", domain = domain, outbound = "new", startedAt = 5_100),
            row.copy(id = "three", domain = "router.local"),
            row.copy(id = "four", domain = "192.0.2.1"),
            row.copy(id = "five", domain = "https://private.example/path"),
        )
        tracker.detect(BoostTrafficSample(rows, limited = true), 6_000) { _, _ -> true }
        val both = requireNotNull(tracker.inspect(95_000, exits))
        assertEquals(2, both.rows.size)
        assertTrue(both.incomplete)
        assertEquals(listOf("updated", "current"), both.rows.map { it.exit.fingerprint })
        assertTrue(both.rows.all { it.domain == domain && it.counts == BoostTrafficCounts(1, 1) })
        assertEquals(1, tracker.inspect(95_001, exits)?.rows?.size)
        assertTrue(requireNotNull(tracker.inspect(95_101, exits)).rows.isEmpty())
        assertEquals(2L, tracker.counts.replied)
    }

    @Test fun anExplicitLookAtRecentHostsReadsOnlyVerdictsAndCannotTriggerARequest() = runTest {
        val now = { 1_000L + testScheduler.currentTime }
        val runtime = BoostRuntime(backgroundScope, now = now, dispatcher = StandardTestDispatcher(testScheduler))
        val row = BoostTraffic("socket-private", domain, "primary-out", now(), null, 25, 50)
        val silent = row.copy(id = "silent", domain = "cdn.example", receivedBytes = 0)
        var sample = BoostTrafficSample(
            listOf(
                row, row, row.copy(id = "repeat"), silent,
                row.copy(id = "other", domain = "direct.example", outbound = "direct"),
                row.copy(id = "bad", domain = "not a domain"),
            )
        )
        var reads = 0
        var generation = 1L
        runtime.attach(
            "core", automaticPlan(),
            BoostAccess(
                { true }, { true }, { network },
                probe = { _, _ -> error("The view must never probe a host") },
                select = { _, _ -> error("The view must never switch an exit") },
                traffic = {
                    reads++
                    sample
                }, networkRevision = { generation },
            )
        )
        runCurrent()
        val view = runtime.inspection
        val initial = requireNotNull(view.available.value)
        val before = reads
        val first = requireNotNull(view.read(initial))
        val single = first.rows.single()
        assertEquals(domain, single.domain)
        assertEquals(BoostTrafficCounts(2, 2), single.counts)
        assertEquals(BoostRevision(primary.profileId, primary.fingerprint), single.exit)
        val emptyChart = BoostProbeIndex("folder", emptyList(), emptyList(), now())
        val names = listOf(primary.profileId to "Кассета")
        val verified = mapOf(primary.profileId to primary.fingerprint)
        assertEquals("Кассета", emptyChart.labels(names, verified).liveTitle(single.exit))
        assertNull(emptyChart.labels(names, mapOf(primary.profileId to "changed")).liveTitle(single.exit))
        assertNull(emptyChart.labels(names, emptyMap()).liveTitle(single.exit))
        assertEquals(1, runtime.activity.value.coverage!!.waiting)
        assertEquals(before, reads)
        for (dump in listOf(first, first.rows, initial, runtime.activity.value, runtime.history.record.value)) {
            assertFalse(dump.toString().contains(domain))
            assertFalse(dump.toString().contains(row.id))
        }
        advanceTimeBy(5_001)
        val later = requireNotNull(view.read(initial))
        assertEquals(2, later.rows.size)
        assertEquals(BoostTrafficCounts(3, 2), later.total)
        assertEquals(BoostTrafficCounts(2, 2), first.total)
        sample = BoostTrafficSample(listOf(silent.copy(receivedBytes = 1)))
        advanceTimeBy(1_001)
        assertEquals(BoostTrafficCounts(3, 3), view.read(initial)?.total)
        assertEquals(BoostTrafficCounts(3, 2), later.total)
        assertTrue(runtime.journal.observations.value.isEmpty())
        assertTrue(runtime.activity.value.discovered.isEmpty())
        generation++
        advanceTimeBy(1_001)
        assertNull(view.read(initial))
        val next = requireNotNull(view.available.value)
        assertTrue(requireNotNull(view.read(next)).rows.isEmpty())
        val queued = async(start = CoroutineStart.UNDISPATCHED) { view.read(next) }
        assertFalse(queued.isCompleted)
        runtime.detach()
        assertNull(queued.await())
        assertNull(view.read(next))
        assertNull(view.available.value)
    }

    @Test fun clearingWhileTheFeedIsDownRetiresTheVisibleListButKeepsDeduplication() = runTest {
        val now = { 50_000L + testScheduler.currentTime }
        val runtime = BoostRuntime(backgroundScope, now = now, dispatcher = StandardTestDispatcher(testScheduler))
        val first = BoostTraffic("original", domain, "primary-out", now(), null, 9, 0)
        var sample = BoostTrafficSample(listOf(first))
        runtime.attach(
            "core", automaticPlan(),
            BoostAccess(
                { true }, { true }, { network },
                probe = { _, _ -> error("Unexpected probe") }, select = { _, _ -> false }, traffic = { sample }
            )
        )
        advanceTimeBy(5_001)
        val view = runtime.inspection
        val key = requireNotNull(view.available.value)
        assertTrue(runtime.forgetHistory("other"))
        assertEquals(1L, view.read(key)?.total?.unanswered)
        sample = BoostTrafficSample(emptyList(), BoostFeedState.RESTORING, interruption = 1)
        advanceTimeBy(1_001)
        assertNull(view.available.value)
        assertNull(view.read(key))
        assertTrue(runtime.forgetHistory("folder"))
        val next = first.copy(id = "current", domain = "ok.example", startedAt = now(), receivedBytes = 1)
        sample = BoostTrafficSample(listOf(first.copy(receivedBytes = 7), next), interruption = 1, resumedAt = now())
        advanceTimeBy(1_001)
        val second = requireNotNull(view.available.value)
        val visible = requireNotNull(view.read(second))
        assertTrue(visible.incomplete)
        assertEquals(next.domain, visible.rows.single().domain)
        assertEquals(BoostTrafficCounts(2, 2), runtime.activity.value.traffic)
        assertNull(view.read(key))
        // Inspect on the worker, then clear before that result can be presented.
        val loading = async(start = CoroutineStart.UNDISPATCHED) { view.read(second) }
        assertFalse(loading.isCompleted)
        assertTrue(runtime.forgetHistory("folder"))
        assertNull(loading.await())
        assertNull(view.read(second))
        val third = requireNotNull(view.available.value)
        advanceTimeBy(1_001)
        assertTrue(requireNotNull(view.read(third)).rows.isEmpty())
        assertEquals(BoostTrafficCounts(2, 2), runtime.activity.value.traffic)
        runtime.detach()
    }

    @Test fun twoQuietHoursShowRealRepliesWithoutProbesAndResetOnNetworkChange() = runTest {
        val plan = automaticPlan()
        val now = { 1_000L + testScheduler.currentTime }
        val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
        var current: BoostNetwork? = network
        var enabled = true
        var rows = emptyList<BoostTraffic>()
        var outboundActions = 0
        runtime.attach(
            "core", plan,
            BoostAccess(
                { true }, { enabled }, { current },
                probe = { _, _ ->
                    outboundActions++
                    error("Ordinary traffic must not cause background requests")
                },
                select = { _, _ ->
                    outboundActions++
                    error("No switch expected")
                }, traffic = { BoostTrafficSample(rows) }
            )
        )
        fun day(filter: String?): BoostTimeline = with(runtime.history.record.value) {
            BoostTimeline.build(periods, plan.folderId, filter, BoostRange.DAY, now(), minutes)
        }
        runCurrent()
        assertEquals(BoostTrafficCounts(), runtime.activity.value.traffic)
        repeat(120) { minute ->
            rows = listOf(BoostTraffic("id-$minute", domain, "primary-out", now(), null, 20, 84))
            advanceTimeBy(60_000)
        }
        assertEquals(BoostTrafficCounts(120, 120), runtime.activity.value.traffic)
        assertTrue(runtime.journal.observations.value.isEmpty())
        val view = runtime.inspection
        val currentWindow = requireNotNull(view.available.value)
        assertEquals(BoostTrafficCounts(1, 1), view.read(currentWindow)?.total)
        assertTrue(runtime.activity.value.discovered.isEmpty())
        val original = day(network.id)
        assertEquals(BoostTrafficCounts(120, 120), original.total)
        assertEquals(120, runtime.history.record.value.periods.size)
        assertTrue(original.observedMinutes >= 120)
        assertTrue(original.marks == setOf(BoostMark.OBSERVED))
        current = null
        advanceTimeBy(1_001)
        assertNull(view.read(currentWindow))
        assertNull(runtime.activity.value.traffic)
        current = BoostNetwork.identify("other", "Мобильная сеть")
        advanceTimeBy(1_001)
        assertEquals(BoostTrafficCounts(), runtime.activity.value.traffic)
        enabled = false
        advanceTimeBy(1_001)
        assertNotNull(runtime.activity.value.pauseReason)
        assertNull(runtime.activity.value.traffic)
        runtime.detach()
        assertNull(runtime.activity.value.folderId)
        assertEquals(0, outboundActions)
        assertEquals(BoostTrafficCounts(), day(requireNotNull(current).id).total)
        assertEquals(original.total, day(network.id).total)
        assertEquals(original.total, day(null).total)
    }

    @Test fun autoLearnsWithoutServicesAndOnlyInstallsAConfirmedExactDomain() = runTest {
        val plan = automaticPlan()
        val auto = requireNotNull(plan.automatic)
        val primaryTag = auto.ordinaryTag
        val file = Paths.get(auto.exits.single { it.outboundTag == reserve.tag }.file)
        val marked = mutableListOf<BoostCandidate>()
        val flows = mutableListOf<BoostTraffic>()
        var enabled = true
        val now = { 1_000L + testScheduler.currentTime }
        val journal = BoostJournal(now = now)
        val runtime = BoostRuntime(backgroundScope, journal, now, StandardTestDispatcher(testScheduler))
        val access = BoostAccess({ true }, { enabled }, { network }, probe = { candidate, url ->
            assertEquals("https://$domain/", url)
            marked += candidate
            if (candidate == primary) timeout else BoostProbe.reply(22)
        }, select = { _, _ -> error("Automatic routes never control a manual selector") }, traffic = { BoostTrafficSample(flows) })
        runtime.attach("first-core", plan, access)
        advanceTimeBy(2_000)
        flows += BoostTraffic("one", domain, primaryTag, now(), null, 150, 0)
        advanceTimeBy(6_000)
        assertTrue(marked.isEmpty())
        flows += BoostTraffic("two", domain, primaryTag, now(), null, 150, 0)
        advanceTimeBy(4_001)
        assertEquals(listOf(primary), marked)
        assertEquals("""{"version":3,"rules":[]}""", Files.readString(file))
        advanceTimeBy(3_100)
        assertEquals(listOf(primary, reserve), marked)
        assertEquals("""{"version":3,"rules":[{"domain":["video.example"]}]}""", Files.readString(file))
        val discovered = runtime.activity.value.discovered.single()
        assertEquals(domain, discovered.name)
        assertEquals(BoostPhase.RESERVE, runtime.activity.value.services[discovered.id]?.phase)
        assertEquals(listOf(BoostOutcome.TIMEOUT, BoostOutcome.REPLY), journal.observations.value.map { it.outcome })
        assertTrue(journal.observations.value.all { it.automaticDomain == domain && it.network == network })

        runtime.detach()
        runtime.attach("restarted-core", plan, access)
        runCurrent()
        assertEquals(reserve.profileId, runtime.activity.value.services[discovered.id]?.profileId)
        advanceTimeBy(30_000)
        assertEquals(2, marked.size)
        enabled = false
        advanceTimeBy(2_000)
        assertEquals("""{"version":3,"rules":[]}""", Files.readString(file))
        assertTrue(runtime.activity.value.discovered.isEmpty())
    }

    @Test fun twoNewRepliesRetireAStaleReserveWarningWithoutInventingAnHttpsCheck() = runTest {
        val plan = automaticPlan()
        val tag = requireNotNull(plan.automatic).ordinaryTag
        val now = { 1_000L + testScheduler.currentTime }
        val events = MutableList(2) { BoostTraffic("silent-$it", domain, tag, now() + it, null, 150, 0) }
        val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
        val checks = mutableListOf<String>()
        runtime.attach(
            "first", plan,
            BoostAccess(
                { true }, { true }, { network },
                probe = { exit, _ ->
                    checks += exit.profileId
                    timeout
                }, select = { _, _ -> error("Automatic route") },
                traffic = { BoostTrafficSample(events) }
            )
        )
        fun phase() = runtime.activity.value.services.values.single().phase
        try {
            advanceTimeBy(25_000)
            assertEquals(BoostPhase.NO_RESERVE, phase())
            val before = runtime.journal.observations.value.toList()
            assertEquals(3, before.size)
            val reply = BoostTraffic("one", domain, tag, now(), null, 24, 72)
            events += reply
            events += reply.copy(id = "foreign", outbound = reserve.tag)
            events += reply.copy(id = "other", domain = "other.example")
            events[0] = events[0].copy(receivedBytes = 9)
            advanceTimeBy(3_000)
            assertEquals(BoostPhase.NO_RESERVE, phase())
            events += reply.copy(id = "two", startedAt = now())
            advanceTimeBy(3_000)
            assertEquals(BoostPhase.OBSERVING, phase())
            assertEquals(primary.profileId, runtime.activity.value.services.values.single().profileId)
            assertEquals(BoostServiceSummary.State.NORMAL, runtime.activity.value.serviceSummary.state)
            assertEquals(before, runtime.journal.observations.value)
            assertEquals(3, checks.size)
        } finally {
            runtime.detach()
        }
    }

    @Test fun repliesInTheLastSampleAfterReserveConfirmationCanStillPreventAnIpChange() = runTest {
        val plan = automaticPlan()
        val auto = requireNotNull(plan.automatic)
        var elapsed = 0L
        val now = { 1_000L + testScheduler.currentTime + elapsed }
        val flows = MutableList(2) { BoostTraffic("silent-$it", domain, auto.ordinaryTag, now() + it, null, 150, 0) }
        val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
        val tried = mutableListOf<BoostCandidate>()
        var recovering = false
        runtime.attach(
            "first", plan,
            BoostAccess({ true }, { true }, { network }, probe = { candidate, _ ->
                tried += candidate
                recovering = candidate == reserve
                if (tried.size == 1) timeout else BoostProbe.reply(18)
            }, select = { _, _ -> error("Automatic route") }, traffic = {
                if (recovering) {
                    // The listener has published a fresh pair between recording the probe and consuming this sample.
                    elapsed += 8L
                    repeat(2) { flows += BoostTraffic("answer-$it", domain, auto.ordinaryTag, now(), null, 200, 80) }
                    recovering = false
                }
                BoostTrafficSample(flows)
            })
        )
        try {
            advanceTimeBy(25_000)
            assertEquals(listOf(primary, reserve, primary), tried)
            assertEquals(primary.profileId, runtime.activity.value.services.values.single().profileId)
            val target = auto.exits.single { it.outboundTag == reserve.tag }
            assertFalse(Files.readString(Paths.get(target.file)).contains(domain))
            assertEquals(BoostTrafficCounts(4, 2), runtime.activity.value.traffic)
        } finally {
            runtime.detach()
        }
    }

    @Test fun timeSpentReadingLiveRowsCannotBeCountedAsSilence() = runTest {
        val plan = automaticPlan()
        val auto = requireNotNull(plan.automatic)
        var elapsed = 0L
        val now = { 1_000L + testScheduler.currentTime + elapsed }
        val flows = List(2) { BoostTraffic("open-$it", domain, auto.ordinaryTag, now(), null, 150, 0) }
        val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
        var reads = 0
        runtime.attach(
            "first", plan,
            BoostAccess(
                { true }, { true }, { network }, probe = { _, _ -> error("Too soon") },
                select = { _, _ -> error("No switches") }, traffic = {
                    reads++
                    if (reads == 2) elapsed += 4_010L
                    BoostTrafficSample(flows)
                }
            )
        )
        try {
            runCurrent()
            assertEquals(2, reads)
            assertEquals(BoostTrafficCounts(), runtime.activity.value.traffic)
            assertTrue(runtime.journal.observations.value.isEmpty())
        } finally {
            runtime.detach()
        }
    }

    @Test fun aRecoveryWhileTheReserveIsBeingCheckedGetsOneVerifiedChanceToKeepTheSameIp() = runTest {
        for (recovers in listOf(true, false)) {
            val plan = automaticPlan()
            val auto = requireNotNull(plan.automatic)
            val now = { 1_000L + testScheduler.currentTime }
            val flows = MutableList(2) { BoostTraffic("silent-$it", domain, auto.ordinaryTag, now() + it, null, 150, 0) }
            val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
            val tried = mutableListOf<BoostCandidate>()
            runtime.attach(
                "first", plan,
                BoostAccess({ true }, { true }, { network }, probe = { candidate, _ ->
                    tried += candidate
                    if (candidate == primary) {
                        if (recovers && tried.size > 1) BoostProbe.reply(22) else timeout
                    } else {
                        repeat(2) {
                            flows += BoostTraffic("answered-${tried.size}-$it", domain, auto.ordinaryTag, now(), null, 200, 80)
                        }
                        BoostProbe.reply(31)
                    }
                }, select = { _, _ -> error("Automatic route") }, traffic = { BoostTrafficSample(flows) })
            )
            try {
                advanceTimeBy(32_000)
                val requests = if (recovers) listOf(primary, reserve, primary) else listOf(primary, reserve, primary, reserve)
                assertEquals(requests, tried)
                val active = if (recovers) primary else reserve
                assertEquals(active.profileId, runtime.activity.value.services.values.single().profileId)
                val target = auto.exits.single { it.outboundTag == reserve.tag }
                assertEquals(!recovers, Files.readString(Paths.get(target.file)).contains(domain))
                assertEquals(requests.map { it.profileId }, runtime.journal.observations.value.map { it.profileId })
            } finally {
                runtime.detach()
            }
        }
    }

    @Test fun answersOnTheOriginalPathDuringTheLastReserveTimeoutAreStillFresh() = runTest {
        val plan = automaticPlan()
        val tag = requireNotNull(plan.automatic).ordinaryTag
        val now = { 1_000L + testScheduler.currentTime }
        val flows = MutableList(2) { BoostTraffic("silent-$it", domain, tag, now() + it, null, 150, 0) }
        val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
        runtime.attach(
            "first", plan,
            BoostAccess({ true }, { true }, { network }, probe = { exit, _ ->
                if (exit == abroad) {
                    repeat(2) { flows += BoostTraffic("answered-$it", domain, tag, now(), null, 200, 80) }
                    delay(750L)
                }
                timeout
            }, select = { _, _ -> error("Automatic route") }, traffic = { BoostTrafficSample(flows) })
        )
        try {
            advanceTimeBy(25_000)
            val state = runtime.activity.value.services.values.single()
            assertEquals(BoostPhase.OBSERVING, state.phase)
            assertEquals(primary.profileId, state.profileId)
            val verified = runtime.journal.observations.value
            assertEquals(3, verified.size)
            assertTrue(verified.all { it.outcome == BoostOutcome.TIMEOUT })
        } finally {
            runtime.detach()
        }
    }

    @Test fun noDelayedProbeAfterTwoAnswersWhileWaitingForTheHandshakeBudget() = runTest {
        val plan = automaticPlan()
        val tag = requireNotNull(plan.automatic).ordinaryTag
        val now = { 1_000L + testScheduler.currentTime }
        val flows = MutableList(2) { BoostTraffic("silent-$it", domain, tag, now() + it, null, 88, 0) }
        val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
        var charged = false
        var attempts = 0
        runtime.attach(
            "test", plan,
            BoostAccess({ true }, { true }, { network }, probe = { _, _ ->
                attempts++
                if (charged) BoostProbe.reply(30) else null
            }, select = { _, _ -> error("Automatic route") }, traffic = { BoostTrafficSample(flows) })
        )
        try {
            advanceTimeBy(5_001)
            assertTrue(runtime.activity.value.services.values.single().waiting)
            repeat(2) { flows += BoostTraffic("working-$it", domain, tag, now(), null, 33, 225) }
            charged = true
            advanceTimeBy(12_000)
            assertTrue(runtime.journal.observations.value.isEmpty())
            assertEquals(1, attempts)
            assertEquals(BoostPhase.OBSERVING, runtime.activity.value.services.values.single().phase)
        } finally {
            runtime.detach()
        }
    }

    @Test fun recoveryRequiresIndependentRecentAnswersOnTheSameExitWithNoMissingPolls() {
        val monitor = BoostTrafficFailures(0)
        val first = BoostTraffic("first", domain, "exit", 1_000, null, 30, 95)
        fun inspect(at: Long, vararg flows: BoostTraffic, gap: Long = 0, crowded: Boolean = false): Long? {
            monitor.detect(BoostTrafficSample(flows.toList(), interruption = gap, limited = crowded), at) { _, _ -> true }
            return monitor.replyingSince(domain, "exit")
        }
        assertNull(inspect(1_100, first, first))
        assertNull(inspect(1_200, first.copy(id = "b", outbound = "other")))
        assertNull(inspect(1_300, first.copy(id = "c", domain = "other.example")))
        assertNull(inspect(1_400, first.copy(id = "d", startedAt = 1_400), gap = 1))
        assertNull(inspect(1_500, first.copy(id = "e", startedAt = 1_500), gap = 1, crowded = true))
        assertEquals(1_400L, inspect(1_600, gap = 1))
        assertNull(inspect(7_000, first.copy(id = "f", startedAt = 3_000, receivedBytes = 0), gap = 1))
        assertNull(inspect(7_100, first.copy(id = "g", startedAt = 7_000), gap = 1))
        assertEquals(7_000L, inspect(8_000, first.copy(id = "h", startedAt = 7_600), gap = 1))
        assertNull(inspect(97_001, gap = 1))
    }

    @Test fun anOldOrRelabelledReplyDoesNotEraseANewerPairOfFailures() {
        val monitor = BoostTrafficFailures(0)
        val old = BoostTraffic("earlier", domain, "main", 1_000, null, 99, 0)
        fun detect(time: Long, vararg flows: BoostTraffic) =
            monitor.detect(BoostTrafficSample(flows.toList()), time) { _, _ -> true }
        assertTrue(detect(5_000, old).isEmpty())
        assertTrue(detect(7_000, old.copy(domain = "other.example", receivedBytes = 90)).isEmpty())
        assertEquals(0L, monitor.counts.replied)
        assertEquals(setOf(domain), detect(11_000, old.copy(id = "previous", startedAt = 7_000)))
        val newer = old.copy(id = "newer", startedAt = 13_000)
        assertTrue(detect(17_100, newer).isEmpty())
        assertTrue(detect(19_000, old.copy(receivedBytes = 90)).isEmpty())
        assertEquals(1L, monitor.counts.replied)
        assertEquals(setOf(domain), detect(24_000, old.copy(id = "last", startedAt = 20_000)))
        assertFalse(old.toString().contains(domain))
    }

    @Test fun successfulPrimaryOrExhaustedReservesNeverCreateABlockingRule() = runTest {
        for (primaryReplies in listOf(true, false)) {
            val plan = automaticPlan()
            val auto = requireNotNull(plan.automatic)
            val now = { 1_000L + testScheduler.currentTime }
            val flows = List(2) { index ->
                BoostTraffic(index.toString(), domain, auto.ordinaryTag, now() + index, null, 150, 0)
            }
            val tested = mutableListOf<BoostCandidate>()
            val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
            runtime.attach(
                plan, plan,
                BoostAccess(
                    { true }, { true }, { network }, probe = { candidate, _ ->
                        tested += candidate
                        if (primaryReplies && candidate == primary) BoostProbe.reply(19) else timeout
                    }, select = { _, _ -> error("Automatic checks must neither block nor use a manual selector") },
                    traffic = { BoostTrafficSample(flows) }
                )
            )
            advanceTimeBy(25_000)
            val expected = if (primaryReplies) listOf(primary) else listOf(primary, reserve, abroad)
            assertEquals(expected, tested)
            val status = runtime.activity.value.services.values.single()
            assertEquals(primary.profileId, status.profileId)
            assertEquals(if (primaryReplies) BoostPhase.ONLINE else BoostPhase.NO_RESERVE, status.phase)
            assertTrue(auto.exits.all { Files.readString(Paths.get(it.file)) == """{"version":3,"rules":[]}""" })
            runtime.detach()
        }
    }
}
