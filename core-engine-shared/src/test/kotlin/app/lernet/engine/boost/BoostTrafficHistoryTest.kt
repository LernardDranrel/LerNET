package app.lernet.engine.boost

import java.nio.file.Files
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BoostTrafficHistoryTest : BoostAutomaticFixture() {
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

    private fun assertVerifiedExitLabel(exit: BoostRevision, now: Long) {
        val emptyChart = BoostProbeIndex("folder", emptyList(), emptyList(), now)
        val names = listOf(primary.profileId to "Кассета")
        val verified = mapOf(primary.profileId to primary.fingerprint)
        assertEquals("Кассета", emptyChart.labels(names, verified).liveTitle(exit))
        assertNull(emptyChart.labels(names, mapOf(primary.profileId to "changed")).liveTitle(exit))
        assertNull(emptyChart.labels(names, emptyMap()).liveTitle(exit))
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
        assertVerifiedExitLabel(single.exit, now())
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
}
