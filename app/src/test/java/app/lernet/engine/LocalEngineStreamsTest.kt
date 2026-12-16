package app.lernet.engine

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LocalEngineStreamsTest {
    private val initial = EngineEvent.Connections(true, emptyList())
    private val delta = EngineEvent.Connections(false, emptyList())
    private val status = EngineEvent.Status(1, 2, 3, 4, 5)
    private val lost = EngineEvent.ConnectionFeedLost

    private class Listener(
        val retry: Boolean,
        val send: (EngineEvent) -> Unit,
        val disconnected: () -> Unit,
    ) : AutoCloseable {
        var closes = 0
        override fun close() {
            closes++
            disconnected()
        }
    }

    private val listeners = mutableListOf<Listener>()
    private val received = mutableListOf<EngineEvent>()
    private val attempts = mutableListOf<Long>()

    private fun TestScope.start(
        stream: LocalStream = LocalStream.CONNECTIONS,
        failures: Int = 0,
        onOpen: Listener.() -> Unit = {},
    ) = backgroundScope.launch {
        val pump = LocalEngineStreams(
            LocalSubscription { requested, retry, send, close ->
                assertEquals(stream, requested)
                attempts += testScheduler.currentTime
                if (attempts.size <= failures) return@LocalSubscription null
                Listener(retry, send, close).also {
                    listeners += it
                    it.onOpen()
                }
            }
        ) { testScheduler.currentTime }
        pump.watch(stream) { received += it }
    }

    @Test fun anEmptyInitialSnapshotIsLiveEvenAfterTwoSilentHours() = runTest {
        val job = start { send(initial) }
        advanceTimeBy(7_200_000)
        assertEquals(listOf(initial), received)
        val current = listeners.single()
        assertFalse(current.retry)
        assertEquals(0, current.closes)
        current.send(delta)
        runCurrent()
        job.cancelAndJoin()
        current.send(delta)
        advanceTimeBy(90_000)
        assertEquals(listOf(initial, delta), received)
        assertEquals(1, current.closes)
        assertEquals(1, listeners.size)
    }

    @Test fun startupFailuresBackOffAndOnlyAFreshResetReadmitsDeltas() = runTest {
        val job = start(failures = 2)
        advanceTimeBy(4_001)
        assertEquals(listOf(0L, 1_000L, 4_000L), attempts)
        val invalid = listeners.single()
        invalid.send(delta)
        runCurrent()
        assertEquals(1, invalid.closes)
        assertEquals(listOf(lost), received)
        advanceTimeBy(10_001)
        val replacement = listeners.last()
        assertTrue(replacement.retry)
        invalid.send(initial)
        invalid.disconnected()
        replacement.send(initial)
        replacement.send(delta)
        runCurrent()
        assertEquals(listOf(lost, initial, delta), received)
        job.cancelAndJoin()
        assertTrue(listeners.all { it.closes == 1 })
    }

    @Test fun theInitialSnapshotIsMandatoryAndFlappingDoesNotCauseATightLoop() = runTest {
        val job = start()
        advanceTimeBy(7_999)
        assertTrue(received.isEmpty())
        advanceTimeBy(1_002)
        assertEquals(listOf(lost), received)
        assertEquals(1, listeners.first().closes)
        val second = listeners.last()
        second.send(initial)
        runCurrent()
        second.disconnected()
        advanceTimeBy(3_001)
        assertEquals(listOf(0L, 9_000L, 12_001L), attempts)
        assertEquals(listOf(lost, initial, lost), received)
        listeners.last().send(initial)
        advanceTimeBy(31_000)
        listeners.last().disconnected()
        advanceTimeBy(1_001)
        assertEquals(4, attempts.size)
        assertEquals(44_002L, attempts.last())
        job.cancelAndJoin()
    }

    @Test fun lossOfOneDeltaRetiresTheSubscriptionAndDoesNotInventACompleteHistory() = runTest {
        val job = start { send(initial) }
        runCurrent()
        val previous = listeners.single()
        repeat(512) { previous.send(delta) }
        runCurrent()
        assertEquals(1, previous.closes)
        assertEquals(lost, received.last())
        assertEquals(1, received.count { it == lost })
        advanceTimeBy(1_001)
        assertEquals(initial, received.last())
        previous.disconnected()
        previous.send(delta)
        listeners.last().send(delta)
        runCurrent()
        assertEquals(listOf(lost, initial, delta), received.takeLast(3))
        job.cancelAndJoin()
    }

    @Test fun logsCannotConcealTheLossOfTheCounterHeartbeat() = runTest {
        val job = start(LocalStream.COUNTERS)
        runCurrent()
        val first = listeners.single()
        first.send(status)
        repeat(8) {
            first.send(EngineEvent.LogLine("message"))
            advanceTimeBy(1_000)
        }
        runCurrent()
        assertEquals(EngineEvent.StatusFeedLost, received.last())
        assertEquals(1, first.closes)
        advanceTimeBy(1_001)
        listeners.last().send(status)
        runCurrent()
        assertEquals(status, received.last())
        assertFalse(lost in received)
        job.cancelAndJoin()
    }

    @Test fun cancellationDuringBackoffPreventsLateReattachment() = runTest {
        val job = start(failures = 12)
        advanceTimeBy(49_000)
        assertEquals(listOf(0L, 1_000L, 4_000L, 14_000L, 44_000L), attempts)
        job.cancelAndJoin()
        advanceTimeBy(240_000)
        assertEquals(listOf(lost), received)
        assertEquals(5, attempts.size)
    }
}
