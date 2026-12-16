package app.lernet.engine.policy

import app.lernet.engine.RunMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class QuickAccessTest {
    @Test fun anAnswerBelongsToOneRequestEvenWhenTheTwoSourceNamesMatch() = runTest {
        val gate = QuickModeGate()
        fun ask() = async { gate.confirm("Основной", "База", RunMode.PROXY, true) }
        val first = ask()
        val old = gate.pending.filterNotNull().first()
        assertFalse(ask().await())
        gate.reply(old, false)
        assertFalse(first.await())
        val second = ask()
        val shown = gate.pending.filterNotNull().first()
        assertNotSame(old, shown)
        gate.reply(old, true)
        assertSame(shown, gate.pending.value)
        assertFalse(second.isCompleted)
        gate.reply(shown, true)
        assertTrue(second.await())
        val third = ask()
        val stale = gate.pending.filterNotNull().first()
        gate.close()
        gate.reply(stale, true)
        assertFalse(third.await())
        assertNull(gate.pending.value)
        assertFalse(ask().await())
    }

    @Test fun cancellationReleasesTheQuestionWithoutMakingTheNextRequestInheritIt() = runTest {
        val gate = QuickModeGate()
        val first = async { gate.confirm("Первый", null, RunMode.FULL_VPN, false) }
        val question = gate.pending.filterNotNull().first()
        first.cancel()
        first.join()
        assertNull(gate.pending.value)
        val next = async { gate.confirm("Другой", null, RunMode.FULL_VPN, false) }
        val current = gate.pending.filterNotNull().first()
        gate.reply(question, true)
        assertFalse(next.isCompleted)
        gate.reply(current, true)
        assertTrue(next.await())
    }

    @Test fun onlyOneContinuousMeasuredLossOpensTheMarker() = runTest {
        val link = MutableStateFlow(EdgeLink.HEALTHY)
        val seen = mutableListOf<EdgeLight>()
        edgeLights(link, flowOf(false)) { testScheduler.currentTime }.onEach(seen::add).launchIn(backgroundScope)
        runCurrent()
        for (duration in listOf(300L, 7_000L, 7_000L)) {
            link.value = EdgeLink.LOST
            runCurrent()
            advanceTimeBy(duration)
            link.value = EdgeLink.HEALTHY
            runCurrent()
        }
        link.value = EdgeLink.LOST
        runCurrent()
        advanceTimeBy(11_999)
        runCurrent()
        assertEquals(listOf(EdgeLight.Hidden), seen)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(EdgeLight.Hidden, EdgeLight.Alert), seen)
        link.value = EdgeLink.INACTIVE
        runCurrent()
        assertEquals(EdgeLight.Hidden, seen.last())
        assertEquals(EdgeLink.CHECKING, VpnStatus.CHECKING.edgeLink)
        assertEquals(EdgeLink.INACTIVE, VpnStatus.STOP_FAILED.edgeLink)
        assertEquals(EdgeLink.LOST, VpnStatus.RESERVE_WAIT.edgeLink)
        assertEquals(EdgeLink.LOST, ExpertTunnelHealth.PENDING.edgeLink(networkLost = true))
        assertEquals(EdgeLink.CHECKING, ExpertTunnelHealth.PENDING.edgeLink(networkLost = false))
    }

    @Test fun fadeRemainsAvailableForFourSecondsAndRelapseReusesTheVisibleMarker() = runTest {
        val link = MutableStateFlow(EdgeLink.LOST)
        val values = mutableListOf<EdgeLight>()
        edgeLights(link, flowOf(false)) { testScheduler.currentTime }.onEach(values::add).launchIn(backgroundScope)
        advanceTimeBy(12_000)
        runCurrent()
        link.value = EdgeLink.HEALTHY
        runCurrent()
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(.5f, values.last().brightness, .02f)
        assertTrue(values.last().recovering)
        assertTrue(values.dropWhile { !it.recovering }.zipWithNext().all { (a, b) -> a.brightness >= b.brightness })
        link.value = EdgeLink.LOST
        runCurrent()
        assertEquals(EdgeLight.Alert, values.last())
        advanceTimeBy(3_000)
        runCurrent()
        assertEquals(EdgeLight.Alert, values.last())
        link.value = EdgeLink.HEALTHY
        runCurrent()
        advanceTimeBy(3_999)
        runCurrent()
        assertTrue(values.last().visible)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(EdgeLight.Hidden, values.last())
    }

    @Test fun reducedMotionDoesNotRestartEitherDeadline() = runTest {
        val link = MutableStateFlow(EdgeLink.LOST)
        val reduced = MutableStateFlow(false)
        val seen = mutableListOf<EdgeLight>()
        edgeLights(link, reduced) { testScheduler.currentTime }.onEach(seen::add).launchIn(backgroundScope)
        advanceTimeBy(6_000)
        reduced.value = true
        advanceTimeBy(6_000)
        runCurrent()
        assertEquals(EdgeLight.Alert, seen.last())
        link.value = EdgeLink.HEALTHY
        runCurrent()
        val fixed = seen.last()
        assertTrue(fixed.visible && fixed.recovering)
        val count = seen.size
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(count, seen.size)
        reduced.value = false
        runCurrent()
        assertEquals(.5f, seen.last().brightness, .02f)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(EdgeLight.Hidden, seen.last())
    }

    @Test fun anAcknowledgementCannotMigrateToAnotherSourceWithAHealthyLink() = runTest {
        val picker = QuickSwitch(this)
        for (result in listOf(QuickResult.Connected, QuickResult.Selected, QuickResult.Current)) {
            picker.pick("База", "same", folder = true) { result }
            runCurrent()
            val receipt = requireNotNull(picker.feedback.value)
            assertTrue(receipt.visibleFor("same", true))
            assertFalse(receipt.visibleFor("same", false))
            assertFalse(receipt.visibleFor("other", true))
            assertFalse(receipt.visibleFor(null, false))
        }
    }

    @Test fun twoImmediateRefusalsAreTwoEventsEvenIfTheUserChoseTheSameSource() = runTest {
        val picker = QuickSwitch(this)
        fun attempt(): QuickFeedback {
            picker.pick("База", "b") { QuickResult.Refused("Сбой") }
            runCurrent()
            return requireNotNull(picker.feedback.value)
        }
        val first = attempt()
        val second = attempt()
        assertTrue(second.visibleFor("a", false))
        assertEquals(first.text, second.text)
        assertNotEquals(first, second)
        first.dismiss()
        assertSame(second, picker.feedback.value)
        second.dismiss()
        assertNull(picker.feedback.value)
    }

    @Test fun switchAcknowledgesOnlyTrafficOnTheRequestedMemberAndCoalescesTaps() = runTest {
        val session = MutableStateFlow(QuickReading("A", VpnStatus.ONLINE))
        val picker = QuickSwitch(backgroundScope)
        var commands = 0
        picker.pick("B") {
            commands++
            session.awaitQuickResult("B")
        }
        picker.pick("B") { error("duplicate dispatch") }
        picker.pick("C") { error("concurrent dispatch") }
        runCurrent()
        assertEquals(1, commands)
        session.value = QuickReading("B", VpnStatus.CHECKING)
        runCurrent()
        assertTrue(picker.feedback.value!!.pending)
        picker.feedback.value!!.dismiss()
        assertTrue(picker.feedback.value!!.pending)
        session.value = QuickReading("B", VpnStatus.ONLINE)
        runCurrent()
        assertEquals(QuickResult.Connected, picker.feedback.value?.result)
        picker.pick("C") { session.awaitQuickResult("C") }
        runCurrent()
        session.value = QuickReading("C", VpnStatus.FAILED, "Ошибка DNS")
        runCurrent()
        assertEquals(QuickResult.Refused("Ошибка DNS"), picker.feedback.value?.result)
        picker.pick("B") { QuickResult.Current }
        runCurrent()
        assertEquals(QuickResult.Current, picker.feedback.value?.result)
    }

    @Test fun formerTerminalReadingsNeverFinishTheNewChoice() = runTest {
        val session = MutableStateFlow(QuickReading("primary", VpnStatus.FAILED, "old error"))
        val picker = QuickSwitch(backgroundScope)
        val results = mutableListOf<QuickResult>()
        picker.feedback.mapNotNull { it?.result }.onEach(results::add).launchIn(backgroundScope)
        picker.pick("reserve") { session.awaitQuickResult("reserve") }
        runCurrent()
        for (old in listOf(VpnStatus.STOP_FAILED, VpnStatus.OFF, VpnStatus.NO_REPLY, VpnStatus.ONLINE)) {
            session.value = QuickReading("primary", old)
            runCurrent()
            assertTrue(picker.feedback.value!!.pending)
        }
        session.value = QuickReading("reserve", VpnStatus.CHECKING)
        runCurrent()
        assertTrue(results.isEmpty())
        session.value = QuickReading("reserve", VpnStatus.ONLINE)
        runCurrent()
        session.value = QuickReading("primary", VpnStatus.FAILED)
        runCurrent()
        assertEquals(listOf(QuickResult.Connected), results)
    }

    @Test fun aDeferredProbeDoesNotFalselyTimeOutWhileItsHandshakeIsWithheld() = runTest {
        val attempt = QuickAttempt("new")
        val reply = async { attempt.await() }
        runCurrent()
        advanceTimeBy(1300)
        attempt.deferred(58_700)
        advanceTimeBy(59_000)
        runCurrent()
        assertTrue(reply.isActive)
        attempt.observe(QuickReading("other", VpnStatus.ONLINE))
        assertTrue(attempt.result.isActive)
        attempt.observe(QuickReading("new", VpnStatus.ONLINE))
        assertEquals(QuickResult.Connected, reply.await())
        val stalled = QuickAttempt("another")
        val noAnswer = async { stalled.await() }
        stalled.deferred(Long.MAX_VALUE)
        advanceTimeBy(119_999)
        stalled.deferred(60_000)
        assertTrue(noAnswer.isActive)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(noAnswer.isCompleted)
        assertTrue((noAnswer.await() as QuickResult.Refused).reason.contains("отложить"))
    }

    @Test fun absenceOfAcknowledgementIsReported() = runTest {
        val result = async { MutableStateFlow(QuickReading("old", VpnStatus.ONLINE)).awaitQuickResult("new") }
        advanceTimeBy(60_000)
        runCurrent()
        assertTrue(result.await() is QuickResult.Refused)
    }
}
