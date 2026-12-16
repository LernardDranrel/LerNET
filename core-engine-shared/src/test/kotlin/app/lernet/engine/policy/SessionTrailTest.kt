package app.lernet.engine.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTrailTest {
    private var now = 100_000L
    private val history = SessionTrail { now }

    @Test fun captionsStayWithTheirRecordedRunAndDoNotEnterDebugStrings() {
        val first = SessionTrail.ExitName.of("  Амстердам · №1  ")
        history.record(VpnStatus.ONLINE, "p", 8L, 10L, 150L, first)
        assertFalse(history.latest.value.toString().contains("Амстердам"))
        history.interruptSample()
        assertEquals("Амстердам · №1", history.latest.value?.exitName?.text)
        history.record(VpnStatus.OFF, null, exitName = first)
        assertNull(history.latest.value?.exitName)
        history.record(VpnStatus.ONLINE, "p", 9L, 1L, 0L, SessionTrail.ExitName.of("Рига"))
        assertEquals(listOf("Амстердам · №1", "Амстердам · №1", null, "Рига"), history.snapshot().map { it.exitName?.text })
        assertNull(SessionTrail.ExitName.of(null))
        assertNull(SessionTrail.ExitName.of(" \t "))
        for (invalid in listOf(
            "vless://hidden@demo.example", "password=hidden", "https://demo.example/?token=hidden",
            "Кассета\u202e1", "Кассета\n2", "User:pass@demo.example", "а".repeat(257),
        )) {
            val label = requireNotNull(SessionTrail.ExitName.of(invalid))
            assertEquals("Название скрыто", label.text)
            assertFalse(label.toString().contains(invalid))
        }
    }

    @Test fun exactIntervalsSkipGapsResetsAndThePartialLeftEdgeButKeepRealZero() {
        fun tick(bytes: Long, generation: Long = 1, delay: Long = 600L) {
            now += delay
            history.record(VpnStatus.ONLINE, "a", generation, bytes, 2 * bytes)
        }
        tick(200)
        tick(201)
        tick(201)
        tick(1_000, delay = 6_001)
        tick(2)
        tick(200_000, generation = 2)
        val beforeLoss = history.snapshot()
        history.interruptSample()
        assertEquals(400_000L, beforeLoss.last().counters?.down)
        assertNull(history.latest.value?.counters)
        assertNull(history.snapshot().last().counters)
        assertEquals(SessionTrail.Break.NEW_COUNTERS, history.latest.value?.interruption)
        assertEquals(beforeLoss.size, history.snapshot().size)
        tick(350_000, generation = 2)
        tick(350_010, generation = 2)
        val snapshot = history.snapshot()
        assertEquals(
            listOf(SessionTrail.Break.PAUSE, SessionTrail.Break.RESET, SessionTrail.Break.NEW_COUNTERS),
            snapshot.mapNotNull { it.interruption }
        )
        assertEquals(SessionTrail.Interval(1_800, 11, 22), SessionTrail.measured(snapshot))
        assertEquals(SessionTrail.Interval(1_200, 10, 20), SessionTrail.measured(snapshot.drop(1)))
        assertEquals(SessionTrail.Interval(600, 0, 0), SessionTrail.measured(snapshot.subList(1, 3)))
        assertNull(SessionTrail.measured(snapshot.takeLast(1)))
        now -= 1
        assertTrue(history.snapshot().isEmpty())
    }

    @Test fun stoppedSessionDoesNotCreateAnAutomaticSwitchOrBorrowADeclaredInvalidCounter() {
        history.record(VpnStatus.ONLINE, "a", 1, 10, 20)
        now += 1_000
        history.record(VpnStatus.ONLINE, "a", 1, -1, 0)
        now += 1_000
        history.record(VpnStatus.ONLINE, "a", 1, 90, 800)
        assertNull(history.latest.value?.upBps)
        history.record(VpnStatus.STOPPING, "a")
        history.record(VpnStatus.ONLINE, "b", 2, 1, 1)
        assertEquals(false, history.latest.value?.changedExit)
    }

    @Test fun aLaterFailureOrNetworkChangeIsNotFoldedIntoTheCounterReset() {
        for (moved in listOf(false, true)) {
            history.clear()
            history.record(VpnStatus.ONLINE, "a", 9L, 10L, 150L)
            now += 1_000
            history.record(VpnStatus.ONLINE, "a", 9L, 1L, 2L)
            if (!moved) now++
            history.interruptSample(moved)
            val gaps = history.snapshot().mapNotNull { it.interruption }
            assertEquals(listOf(SessionTrail.Break.RESET, if (moved) SessionTrail.Break.NETWORK else SessionTrail.Break.UNAVAILABLE), gaps)
            assertNull(history.latest.value?.counters)
        }
    }

    @Test fun losingTheFeedAfterJustOneCounterWithdrawsThatTotalAsWell() {
        for (moved in listOf(false, true)) {
            history.clear()
            history.record(VpnStatus.CHECKING, "a", 9L, 10L, 150L)
            assertEquals(150L, history.latest.value?.counters?.down)
            now += 100
            history.interruptSample(moved)
            val point = requireNotNull(history.latest.value)
            assertNull(point.counters)
            assertNull(point.interval)
            assertEquals(if (moved) SessionTrail.Break.NETWORK else SessionTrail.Break.UNAVAILABLE, point.interruption)
            history.interruptSample(moved)
            assertEquals(2, history.snapshot().size)
            now += 1_000
            history.record(VpnStatus.ONLINE, "a", 9L, 20L, 170L)
            assertNull(history.latest.value?.downBps)
        }
    }

    @Test fun aMissingOrInvalidReadImmediatelyWithdrawsTheLiveSpeedWithoutInventingZero() {
        for (invalid in listOf(false, true)) {
            history.clear()
            fun tick(bytes: Long) {
                history.record(VpnStatus.ONLINE, "a", 9L, bytes, 2 * bytes)
                now += 1_000L
            }
            tick(0)
            tick(17)
            assertEquals(17L, history.latest.value?.upBps)
            if (invalid) tick(-1) else history.interruptSample()
            assertNull(history.latest.value?.upBps)
            assertNull(history.latest.value?.downBps)
            assertNull(history.latest.value?.interval)
            assertEquals("a", history.latest.value?.exitId)
            val interrupted = history.snapshot()
            repeat(10) { history.interruptSample() }
            assertEquals(interrupted, history.snapshot())
            tick(30_000)
            assertNull(history.latest.value?.downBps)
            tick(30_000)
            assertEquals(0L, history.latest.value?.upBps)
            assertEquals(SessionTrail.Interval(2_000, 17, 34), SessionTrail.measured(history.snapshot()))
        }
    }

    @Test fun aNewNetworkStartsANewIntervalEvenIfTheSameCoreStaysOnline() {
        fun read(bytes: Long) {
            now += 1_000
            history.record(VpnStatus.ONLINE, "a", 9L, 0L, bytes)
        }
        read(3L)
        read(40L)
        history.interruptSample(networkChanged = true)
        assertEquals(SessionTrail.Break.NETWORK, history.latest.value?.interruption)
        assertNull(history.latest.value?.counters)
        read(150_000L)
        assertNull(history.latest.value?.downBps)
        read(150_123L)
        val renewed = history.latest.value!!
        assertEquals(123L, renewed.downBps)
        assertEquals(150_123L, renewed.counters?.down)
        assertEquals(9L, renewed.counters?.generation)
        assertEquals(SessionTrail.Interval(2_000, 0L, 160L), SessionTrail.measured(history.snapshot()))
    }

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
