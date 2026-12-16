package app.lernet.engine.boost

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Aggregated in memory, separate from the on-disk results of explicit HTTPS probes.
 * There is intentionally no host name, connection id, address or URL in this model. */
data class BoostPeriod(
    val folderId: String,
    val network: BoostNetwork,
    val exit: BoostRevision,
    val startMs: Long,
    val counts: BoostTrafficCounts,
)

enum class BoostRange(val minutes: Int, val buckets: Int) {
    QUARTER(15, 15),
    HOUR(60, 12),
    DAY(24 * 60, 24);

    /** Includes the current partial minute and the preceding complete minutes. */
    internal fun startAt(now: Long): Long {
        val minute = BoostTrafficHistory.PERIOD_MS
        return now - now.mod(minute) - (minutes - 1) * minute
    }
}

/** One immutable reading. A minute covered by two exits or two networks still counts as one minute. */
data class BoostBar(
    val counts: BoostTrafficCounts,
    val exits: Map<BoostRevision, BoostTrafficCounts>,
    val marks: Set<BoostMark>,
    val observedMinutes: Int,
)

/** Minute-aligned rolling window. Each period belongs to exactly one bar. */
data class BoostTimeline(
    val startMs: Long,
    val stepMs: Long,
    val readings: List<BoostBar>,
    val totals: Map<BoostRevision, BoostTrafficCounts>,
) {
    val bars = readings.map(BoostBar::counts)
    val exitsByBar = readings.map(BoostBar::exits)
    val coverage = readings.map(BoostBar::marks)
    val total = bars.fold(BoostTrafficCounts(), BoostTrafficCounts::plus)
    val marks = coverage.flatten().toSet()
    val observedMinutes = readings.sumOf(BoostBar::observedMinutes)

    companion object {
        fun build(
            samples: List<BoostPeriod>,
            folder: String,
            network: String?,
            range: BoostRange,
            nowMs: Long,
            minutes: List<BoostMinute> = emptyList(),
        ): BoostTimeline = TimelineWindow(
            folder, network, range.startAt(nowMs), nowMs, range.buckets, range.minutes / range.buckets
        ).aggregate(samples, minutes)
    }
}

/** Retains only the folder's immutable minute aggregates while the graph is open. */
class BoostTrafficChart(
    private val source: BoostHistory,
    private val folder: String,
    private val networkId: String?,
    range: BoostRange,
    val at: Long,
) {
    val timeline = BoostTimeline.build(source.periods, folder, networkId, range, at, source.minutes)

    fun startOf(index: Int): Long {
        require(index in timeline.readings.indices)
        return timeline.startMs + index * timeline.stepMs
    }

    /** The next bar owns its first minute, even at an exact hour boundary. */
    fun endOf(index: Int): Long = minOf(at, startOf(index) + timeline.stepMs - 1L)

    fun minutesIn(index: Int): List<BoostMinuteRow> {
        val start = startOf(index)
        val minute = BoostTrafficHistory.PERIOD_MS
        val count = (timeline.stepMs / minute).toInt()
        val detail = TimelineWindow(folder, networkId, start, endOf(index), count, 1)
            .aggregate(source.periods, source.minutes)
        val rows = mutableListOf<BoostMinuteRow>()
        detail.readings.forEachIndexed { i, bar ->
            val time = start + i * minute
            val previous = rows.lastOrNull()
            if (previous != null && previous.bar == bar && bar.counts.evaluated == 0L && !previous.attention) {
                rows[rows.lastIndex] = previous.copy(last = time)
            } else {
                rows += BoostMinuteRow(time, time, bar)
            }
        }
        return rows
    }
}

/** Only consecutive quiet minutes or minutes with no observation are combined. */
data class BoostMinuteRow(val first: Long, val last: Long, val bar: BoostBar) {
    val attention: Boolean get() = bar.counts.unanswered > 0L || bar.marks.any { it != BoostMark.OBSERVED }
}

private class TimelineWindow(
    private val folder: String,
    private val network: String?,
    private val start: Long,
    private val now: Long,
    bucketCount: Int,
    private val width: Int,
) {
    private val minute = BoostTrafficHistory.PERIOD_MS
    private val step = width * minute
    private val buckets = List(bucketCount) { Bucket() }
    private val totals = linkedMapOf<BoostRevision, BoostTrafficCounts>()

    private inner class Bucket {
        val exits = linkedMapOf<BoostRevision, BoostTrafficCounts>()
        val marks = mutableSetOf<BoostMark>()
        private val minutes = BooleanArray(width)
        var counts = BoostTrafficCounts()

        fun observe(at: Long) {
            marks += BoostMark.OBSERVED
            minutes[((at - start) % step / minute).toInt()] = true
        }

        fun reading() = BoostBar(counts, exits, marks, minutes.count { it })
    }

    private fun bucket(source: String, net: String, at: Long): Bucket? {
        if (source != folder || network != null && net != network || at !in start..now) return null
        return buckets[((at - start) / step).toInt()]
    }

    private fun observe(entry: BoostMinute) {
        val bucket = bucket(entry.folderId, entry.network.id, entry.startMs) ?: return
        bucket.marks += entry.marks
        if (BoostMark.OBSERVED in entry.marks) bucket.observe(entry.startMs)
    }

    private fun count(period: BoostPeriod) {
        val bucket = bucket(period.folderId, period.network.id, period.startMs) ?: return
        bucket.observe(period.startMs)
        bucket.counts += period.counts
        bucket.exits.add(period)
        totals.add(period)
    }

    private fun MutableMap<BoostRevision, BoostTrafficCounts>.add(period: BoostPeriod) {
        this[period.exit] = (this[period.exit] ?: BoostTrafficCounts()) + period.counts
    }

    fun aggregate(samples: List<BoostPeriod>, minutes: List<BoostMinute>): BoostTimeline {
        minutes.forEach(::observe)
        samples.forEach(::count)
        return BoostTimeline(start, step, buckets.map { it.reading() }, totals)
    }
}

/** An unanswered observation can only update the exact minute bucket it originally contributed to. */
internal fun interface BoostLateReply {
    fun confirm()
}

class BoostTrafficHistory {
    private data class Key(val folder: String, val networkId: String, val exit: BoostRevision, val at: Long)
    private class Bucket(var value: BoostPeriod)
    private val bins = linkedMapOf<Key, Bucket>()
    private val watch = BoostWatch()
    private val mutableRecord = MutableStateFlow(BoostHistory())
    val record = mutableRecord.asStateFlow()
    private var dirty = false

    @Synchronized internal fun observe(
        folder: String,
        network: BoostNetwork,
        at: Long,
        coverage: BoostCoverage,
        gap: Boolean,
    ) {
        fun mark(reason: BoostMark) {
            if (watch.mark(folder, network, at, reason)) dirty = true
        }
        if (coverage.feed == BoostFeedState.LIVE) mark(BoostMark.OBSERVED)
        if (gap) mark(BoostMark.INTERRUPTED)
        if (coverage.saturated) mark(BoostMark.OVERLOAD)
    }

    @Synchronized internal fun count(
        folder: String,
        network: BoostNetwork,
        exit: BoostRevision,
        at: Long,
        replied: Boolean,
    ): BoostLateReply? {
        val start = at - at.mod(PERIOD_MS)
        val key = Key(folder, network.id, exit, start)
        val bucket = bins.getOrPut(key) {
            Bucket(BoostPeriod(folder, network, exit, start, BoostTrafficCounts()))
        }
        val previous = bucket.value.counts
        bucket.value = bucket.value.copy(
            counts = BoostTrafficCounts(
                previous.evaluated + 1, previous.replied + if (replied) 1 else 0,
            )
        )
        dirty = true
        if (replied) return null
        // A retransmitted callback cannot settle a second missed connection in the same bucket.
        return object : BoostLateReply {
            private var pending = true

            override fun confirm() {
                synchronized(this@BoostTrafficHistory) {
                    if (!pending) return
                    pending = false
                    this@BoostTrafficHistory.confirm(key, bucket)
                }
            }
        }
    }

    private fun confirm(key: Key, original: Bucket) {
        // Clearing and then reusing the same key must not revive the old sample or fix a newer miss.
        if (bins[key] !== original) return
        val counts = original.value.counts
        if (counts.unanswered == 0L) return
        original.value = original.value.copy(counts = counts.copy(replied = counts.replied + 1))
        dirty = true
    }

    /** At most one UI emission per observation pass, even with hundreds of concurrent requests. */
    @Synchronized internal fun flush(now: Long) {
        val window = BoostRange.DAY.startAt(now)..now
        if (bins.entries.removeAll { it.key.at !in window }) dirty = true
        if (watch.prune(now)) dirty = true
        while (bins.size > MAX_PERIODS) {
            val oldestSlot = bins.remove(bins.keys.first())?.value ?: break
            watch.mark(oldestSlot.folderId, oldestSlot.network, oldestSlot.startMs, BoostMark.TRUNCATED)
        }
        if (dirty) publish()
    }

    private fun publish() {
        mutableRecord.value = BoostHistory(bins.values.map { it.value }, watch.snapshot())
        dirty = false
    }

    @Synchronized internal fun clear(folderId: String) {
        bins.entries.removeAll { it.key.folder == folderId }
        watch.clear(folderId)
        publish()
    }

    companion object {
        const val PERIOD_MS = 60_000L
        private const val MAX_PERIODS = 8192
    }
}

enum class BoostFeedState { SUBSCRIBING, LIVE, RESTORING }

/** A single read pairs the latest rows with the validity boundary of the same poll. */
data class BoostTrafficSample(
    val rows: List<BoostTraffic>,
    val state: BoostFeedState = BoostFeedState.LIVE,
    val interruption: Long = 0,
    val resumedAt: Long? = null,
    /** Polling can only confirm silence through the most recent successful sample. */
    val confirmedThrough: Long? = null,
    val limited: Boolean = false,
    val omissions: Map<BoostExclusion, Long> = emptyMap(),
)

/** Feed independent of the number of rows the UI can display. No entries survive a network or session change. */
class BoostTrafficWindow {
    private val rows = linkedMapOf<String, BoostTraffic>()
    private val omissions = mutableMapOf<BoostExclusion, Long>()
    private var lastSnapshot: Long? = null

    private var state = BoostFeedState.SUBSCRIBING
    private var interruption = 0L
    private var resumedAt: Long? = null
    private var droppedAt: Long? = null

    @Synchronized fun beginSession() {
        clear()
        state = BoostFeedState.SUBSCRIBING
        interruption = 0
        resumedAt = null
    }

    /** A discontinuity must also be visible if recovery finishes between two detector ticks. */
    @Synchronized fun interrupt() {
        if (state == BoostFeedState.RESTORING) return
        clear()
        state = BoostFeedState.RESTORING
        interruption++
    }

    @Synchronized fun update(
        flows: List<BoostTraffic>,
        now: Long,
        reset: Boolean = false,
        excluded: BoostOmissions? = null,
    ) {
        if (reset && state == BoostFeedState.LIVE) interrupt()
        if (state == BoostFeedState.RESTORING) resumedAt = now
        state = BoostFeedState.LIVE
        for (flow in flows) {
            if (flow.id.isBlank() || flow.startedAt !in (now - BOOST_OBSERVATION_MS)..now) continue
            rows[flow.id] = flow
        }
        excluded?.latest?.forEach { (reason, at) ->
            omissions[reason] = maxOf(omissions[reason] ?: Long.MIN_VALUE, at)
        }
        prune(now)
    }

    /** Read the clock inside the lock. A waiting reader must not prune a newer batch as if it were in the future. */
    @Synchronized fun sample(clock: () -> Long): BoostTrafficSample = sample(clock())

    @Synchronized fun sample(now: Long): BoostTrafficSample {
        prune(now)
        return BoostTrafficSample(
            rows.values.toList(), state, interruption, resumedAt, lastSnapshot, droppedAt != null, omissions.toMap(),
        )
    }

    /** A disappeared row was last proven open at the preceding poll. Do not invent extra silence. */
    @Synchronized fun snapshot(active: List<BoostTraffic>, now: Long, excluded: BoostOmissions? = null) {
        val ids = active.mapTo(hashSetOf()) { it.id }
        val last = lastSnapshot
        if (last != null) {
            rows.replaceAll { id, row ->
                if (id in ids || row.closedAt != null) row else row.copy(closedAt = last)
            }
        }
        update(active, now, excluded = excluded)
        lastSnapshot = now
    }

    /** Forget rows on an underlay change without pretending the native listener was re-opened. */
    @Synchronized fun clear() {
        rows.clear()
        omissions.clear()
        lastSnapshot = null
        droppedAt = null
    }

    private fun prune(now: Long) {
        val recent = (now - BOOST_OBSERVATION_MS)..now
        omissions.values.removeAll { it !in recent }
        rows.entries.removeAll { it.value.startedAt !in recent }
        // Once a discarded socket is outside the observation window it can no longer hide a reply.
        droppedAt = droppedAt?.takeIf { it in recent }
        while (rows.size > CAPACITY) {
            val dropped = rows.remove(rows.keys.first()) ?: break
            droppedAt = maxOf(droppedAt ?: Long.MIN_VALUE, dropped.startedAt)
        }
    }

    private companion object {
        const val CAPACITY = 4096
    }
}
