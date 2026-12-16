package app.lernet.engine.boost

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** An opaque reference to one observation on one network. It holds no reader or traffic. */
class BoostWindow internal constructor(val folderId: String, val network: BoostNetwork)

/** Ordinary TCP connections with a known verdict. Never a URL, a socket identifier or a throughput log. */
class BoostVisitedHost internal constructor(
    val domain: String,
    val exit: BoostRevision,
    val latestMs: Long,
    val counts: BoostTrafficCounts,
) {
    override fun toString() = "BoostVisitedHost"
}

class BoostRecentTraffic internal constructor(
    val atMs: Long,
    val rows: List<BoostVisitedHost>,
    val incomplete: Boolean,
) {
    val total = rows.fold(BoostTrafficCounts()) { sum, row -> sum + row.counts }
    override fun toString() = "BoostRecentTraffic(total=$total)"
}

/**
 * Publish availability only. Read from the detector's existing deduplication window on explicit request.
 * Neither a suspended UI nor a retained window key can keep the detector alive after a handover.
 */
class BoostTrafficInspection internal constructor(
    private val now: () -> Long,
    private val dispatcher: CoroutineDispatcher,
) {
    private class Source(
        val key: BoostWindow,
        val tracker: BoostTrafficFailures,
        val exits: Map<String, BoostRevision>,
    )

    @Volatile private var source: Source? = null
    private val current = MutableStateFlow<BoostWindow?>(null)
    val available = current.asStateFlow()

    @Synchronized internal fun offer(
        state: BoostActivity,
        tracker: BoostTrafficFailures?,
        exits: Map<String, BoostRevision>,
    ) {
        val folder = state.folderId
        val network = state.network
        if (tracker == null || network == null || folder == null || state.traffic == null) {
            close()
            return
        }
        val live = state.coverage?.feed == BoostFeedState.LIVE
        if (source?.tracker !== tracker || (!live && current.value != null)) {
            source = Source(BoostWindow(folder, network), tracker, exits.toMap())
        }
        current.value = if (live) source?.key else null
    }

    @Synchronized internal fun close() {
        source = null
        current.value = null
    }

    @Synchronized internal fun forget(folder: String) {
        val old = source?.takeIf { it.key.folderId == folder } ?: return
        old.tracker.hideObservations(now())
        val fresh = BoostWindow(folder, old.key.network)
        source = Source(fresh, old.tracker, old.exits)
        if (current.value != null) current.value = fresh
    }

    suspend fun read(window: BoostWindow): BoostRecentTraffic? {
        val active = source?.takeIf { it.key === window && current.value === window } ?: return null
        val observation = withContext(dispatcher) {
            if (source !== active) null else active.tracker.inspect(now(), active.exits)
        }
        // A dismiss, clear or handover can run while the caller waits to resume on its own thread.
        return observation.takeIf { source === active && current.value === window }
    }
}
