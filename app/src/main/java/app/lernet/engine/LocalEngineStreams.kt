package app.lernet.engine

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** Separate local subscriptions. A lost list of connections must never tear down a working VPN. */
internal enum class LocalStream { COUNTERS, CONNECTIONS }

internal fun interface LocalSubscription {
    /** The native callback may run before this call returns. Null means the local handshake failed. */
    fun open(stream: LocalStream, retry: Boolean, send: (EngineEvent) -> Unit, disconnected: () -> Unit): AutoCloseable?
}

internal class LocalEngineStreams(
    private val source: LocalSubscription,
    private val elapsed: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    /** Called on a worker, never from the Go callback. Each attempt owns its own mailbox,
     * so a late callback from an old subscription cannot append a delta to a new snapshot. */
    suspend fun watch(stream: LocalStream, publish: suspend (EngineEvent) -> Unit) {
        val connections = stream == LocalStream.CONNECTIONS
        var retry = false
        var reported = false
        var backoff = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val events = Channel<EngineEvent>(64)
            val client = source.open(stream, retry, { event ->
                val accepted = events.trySend(event)
                // Never block a native callback. A lost delta invalidates all later deltas.
                // Verbose log bursts are already persisted by the native adapter.
                if (accepted.isFailure && (connections || event is EngineEvent.Status)) events.cancel()
            }, { events.cancel() })
            var startedAt: Long? = null
            try {
                if (client != null) {
                    if (connections) {
                        // The daemon always sends a complete initial snapshot, including when
                        // it is empty. Once received, an idle stream may be silent for hours.
                        val first = withTimeoutOrNull(START_TIMEOUT_MS) { events.receiveCatching().getOrNull() }
                        if (first is EngineEvent.Connections && first.reset) {
                            startedAt = elapsed()
                            reported = false
                            publish(first)
                            while (true) {
                                val event = events.receiveCatching().getOrNull() as? EngineEvent.Connections ?: break
                                publish(event)
                            }
                        }
                    } else {
                        // Counters have a heartbeat independent of application traffic. DNS and
                        // log messages cannot stand in for a missing counter update.
                        var lastStatus = elapsed()
                        while (true) {
                            val remaining = START_TIMEOUT_MS - (elapsed() - lastStatus)
                            val event = withTimeoutOrNull(remaining) { events.receiveCatching().getOrNull() } ?: break
                            if (event is EngineEvent.Status) {
                                lastStatus = elapsed()
                                if (startedAt == null) startedAt = lastStatus
                                reported = false
                            }
                            publish(event)
                        }
                    }
                }
            } finally {
                events.cancel()
                client?.close()
            }
            currentCoroutineContext().ensureActive()
            if (!reported) {
                publish(if (connections) EngineEvent.ConnectionFeedLost else EngineEvent.StatusFeedLost)
                reported = true
            }
            if (startedAt != null && elapsed() - startedAt >= STABLE_MS) backoff = 0
            retry = true
            delay(RETRY_MS[backoff])
            backoff = (backoff + 1).coerceAtMost(RETRY_MS.lastIndex)
        }
    }

    private companion object {
        const val START_TIMEOUT_MS = 8_000L
        const val STABLE_MS = 30_000L
        val RETRY_MS = longArrayOf(1_000L, 3_000L, 10_000L, 30_000L, 60_000L)
    }
}
