package app.lernet.engine.boost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BoostWatchTest {
    private val cable = BoostNetwork.identify("one", "Кабель")
    private val mobile = BoostNetwork.identify("two", "Мобильная сеть")
    private val exit = BoostRevision("key", "first")
    private val minute = BoostTrafficHistory.PERIOD_MS
    private val now = 100_000 * minute + 10_000
    private val live = BoostCoverage()

    @Test fun expiredBoundaryMinuteCannotLeaveAnEmptyChartOrANetworkInTheFolder() {
        val history = BoostTrafficHistory()
        val trailingMinute = now - BoostJournal.DAY_MS
        history.count("base", cable, exit, trailingMinute, replied = true)
        history.observe("base", cable, trailingMinute, live, false)
        history.flush(trailingMinute)
        val saved = history.record.value
        val before = now - now.mod(minute) - 1
        assertTrue(saved.recent("base", before).hasHistory)
        val graph = BoostTimeline.build(saved.periods, "base", null, BoostRange.DAY, now, saved.minutes)
        assertTrue(graph.marks.isEmpty())
        assertFalse(saved.recent("base", now).hasHistory)
        history.flush(now)
        assertFalse(history.record.value.hasHistory)
    }

    @Test fun firstViewFindsOlderConnectionsWithoutBorrowingOtherNetworksOrFolders() {
        val base = BoostTrafficHistory()
        base.count("base", cable, exit, now - 60 * minute, replied = true)
        base.observe("base", cable, now, live, false)
        base.count("base", mobile, exit, now - 59 * minute, replied = false)
        base.count("other", cable, exit, now, replied = true)
        base.flush(now)
        val snapshot = base.record.value
        assertEquals(BoostRange.DAY, snapshot.initialRange("base", cable.id, now))
        assertEquals(BoostRange.HOUR, snapshot.initialRange("base", mobile.id, now))
        assertEquals(BoostRange.HOUR, snapshot.initialRange("base", null, now))
        assertEquals(BoostRange.HOUR, snapshot.initialRange("other", cable.id, now))
        val older = snapshot.initialRange("base", cable.id, now)
        val chart = BoostTimeline.build(snapshot.periods, "base", cable.id, older, now, snapshot.minutes)
        assertEquals(BoostTrafficCounts(1, 1), chart.total)
        assertEquals(2, chart.observedMinutes)
        val quiet = snapshot.copy(periods = emptyList())
        assertEquals(BoostRange.HOUR, quiet.initialRange("base", cable.id, now))
        assertEquals(BoostRange.DAY, quiet.initialRange("base", cable.id, now + 2 * 60 * minute))
        assertEquals(BoostRange.HOUR, quiet.initialRange("base", cable.id, now + BoostJournal.DAY_MS))
    }

    @Test fun noFeedQuietGapAndCapacityAreDifferentAndDoNotSynthesizeTraffic() {
        val history = BoostTrafficHistory()
        history.observe("base", cable, now - 7 * minute, BoostCoverage(feed = BoostFeedState.SUBSCRIBING), false)
        history.observe("base", cable, now - 6 * minute, live, false)
        history.observe("base", cable, now - 5 * minute, BoostCoverage(feed = BoostFeedState.RESTORING), true)
        history.observe("base", cable, now - 5 * minute, live.copy(interrupted = true), false)
        history.observe("base", cable, now - 4 * minute, live.copy(interrupted = true), false)
        history.observe("base", mobile, now - 3 * minute, live.copy(saturated = true), false)
        history.observe("base", mobile, now - 2 * minute, live.copy(earlierOverflow = true), false)
        history.observe("other", mobile, now, live, false)
        history.flush(now)
        val snapshot = history.record.value.recent("base", now)
        assertTrue(snapshot.periods.isEmpty())
        assertEquals(5, snapshot.minutes.size)
        assertTrue(snapshot.hasHistory)
        fun timeline(network: BoostNetwork?) = BoostTimeline.build(
            snapshot.periods, "base", network?.id, BoostRange.QUARTER, now, snapshot.minutes,
        )
        val all = timeline(null)
        val watched = setOf(BoostMark.OBSERVED)
        assertTrue(all.coverage[7].isEmpty())
        assertEquals(watched, all.coverage[8])
        assertEquals(watched + BoostMark.INTERRUPTED, all.coverage[9])
        assertEquals(watched, all.coverage[10])
        assertEquals(watched + BoostMark.OVERLOAD, all.coverage[11])
        assertEquals(watched, all.coverage[12])
        assertEquals(BoostTrafficCounts(), all.total)
        assertTrue(all.totals.isEmpty())
        assertTrue(timeline(cable).coverage[11].isEmpty())
        assertTrue(timeline(mobile).coverage[9].isEmpty())
        assertTrue(BoostMark.INTERRUPTED !in timeline(mobile).marks)
        history.clear("base")
        assertFalse(history.record.value.recent("base", now).hasHistory)
        assertEquals(1, history.record.value.recent("other", now).minutes.size)
        assertEquals(5, snapshot.minutes.size)
        history.flush(now + BoostJournal.DAY_MS + minute)
        assertFalse(history.record.value.hasHistory)
    }

    @Test fun partialHoursCountDistinctMinutesAcrossRepliesNetworksAndListenerReports() {
        val history = BoostTrafficHistory()
        history.observe("base", cable, now, live, false)
        history.observe("base", mobile, now, live, false)
        history.count("base", cable, exit, now, replied = true)
        history.count("base", mobile, BoostRevision("two", "other"), now, replied = true)
        history.count("base", mobile, exit, now - minute, replied = false)
        history.observe("base", mobile, now - 2 * minute, BoostCoverage(feed = BoostFeedState.RESTORING), true)
        history.observe("base", cable, now - 5 * minute, live, false)
        history.observe("base", cable, now - 59 * minute, live, false)
        history.observe("base", mobile, now - 60 * minute, live, false)
        history.observe("other", mobile, now - 3 * minute, live, false)
        history.flush(now)
        val snapshot = history.record.value
        fun chart(range: BoostRange, network: BoostNetwork? = null) =
            BoostTimeline.build(snapshot.periods, "base", network?.id, range, now, snapshot.minutes)
        val hour = chart(BoostRange.HOUR)
        assertEquals(4, hour.observedMinutes)
        assertEquals(2, hour.readings.last().observedMinutes)
        assertEquals(1, hour.readings[10].observedMinutes)
        assertEquals(1, hour.readings.first().observedMinutes)
        assertEquals(BoostTrafficCounts(3, 2), hour.readings.last().counts)
        assertTrue(BoostMark.INTERRUPTED in hour.readings.last().marks)
        assertEquals(3, chart(BoostRange.HOUR, cable).observedMinutes)
        assertEquals(2, chart(BoostRange.HOUR, mobile).observedMinutes)
        assertEquals(3, chart(BoostRange.QUARTER).observedMinutes)
        val day = chart(BoostRange.DAY)
        assertEquals(5, day.observedMinutes)
        assertEquals(4, day.readings.last().observedMinutes)
        assertEquals(1, day.readings[22].observedMinutes)
    }

    @Test fun aListenerGapBetweenTicksIsReportedOnceAndNotReplayedAfterANetworkChange() {
        val detector = BoostTrafficFailures(now)
        val live = BoostTrafficSample(emptyList(), interruption = 3, resumedAt = now + 300)
        detector.detect(live, now + 400) { _, _ -> true }
        assertTrue(detector.gapAtPoll)
        assertTrue(detector.coverage.interrupted)
        detector.detect(live, now + 500) { _, _ -> true }
        assertFalse(detector.gapAtPoll)
        assertTrue(detector.coverage.interrupted)
        val next = BoostTrafficFailures(now + 600)
        next.detect(live, now + 600) { _, _ -> true }
        assertFalse(next.gapAtPoll)
        assertFalse(next.coverage.interrupted)
    }

    @Test fun losingOldestBucketOnlyMarksItsOwnNetworkAndNeverChangesAnotherMinute() {
        val history = BoostTrafficHistory()
        history.count("base", cable, exit, now - minute, replied = true)
        repeat(8_192) { n ->
            history.count("base", mobile, BoostRevision(n.toString(), "same"), now, replied = true)
        }
        history.flush(now)
        val snapshot = history.record.value
        assertEquals(8_192, snapshot.periods.size)
        val dropped = snapshot.minutes.single()
        assertEquals(cable, dropped.network)
        assertEquals(now - 10_000 - minute, dropped.startMs)
        assertEquals(setOf(BoostMark.TRUNCATED), dropped.marks)
        val kept = BoostTimeline.build(snapshot.periods, "base", mobile.id, BoostRange.HOUR, now, snapshot.minutes)
        assertEquals(8_192L, kept.total.replied)
        assertEquals(setOf(BoostMark.OBSERVED), kept.marks)
    }
}
