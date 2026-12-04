package app.lernet.engine.policy

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class QuickAccessTest {
    @Test fun onlyOneContinuousMeasuredLossOpensTheMarker() = runTest {
        val link = MutableStateFlow(EdgeLink.HEALTHY)
        val seen = mutableListOf<EdgeLight>()
        edgeLights(link, flowOf(false)) { testScheduler.currentTime }.onEach(seen::add).launchIn(backgroundScope)
        runCurrent()
        for (duration in listOf(300L, 7_000L, 7_000L)) {
            link.value = EdgeLink.LOST; runCurrent(); advanceTimeBy(duration)
            link.value = EdgeLink.HEALTHY; runCurrent()
        }
        link.value = EdgeLink.LOST; runCurrent(); advanceTimeBy(11_999); runCurrent()
        assertEquals(listOf(EdgeLight.Hidden), seen)
        advanceTimeBy(1); runCurrent()
        assertEquals(listOf(EdgeLight.Hidden, EdgeLight.Alert), seen)
        link.value = EdgeLink.INACTIVE; runCurrent()
        assertEquals(EdgeLight.Hidden, seen.last())
        assertEquals(EdgeLink.CHECKING, VpnStatus.CHECKING.edgeLink)
        assertEquals(EdgeLink.INACTIVE, VpnStatus.STOP_FAILED.edgeLink)
        assertEquals(EdgeLink.LOST, ExpertTunnelHealth.PENDING.edgeLink(networkLost = true))
        assertEquals(EdgeLink.CHECKING, ExpertTunnelHealth.PENDING.edgeLink(networkLost = false))
    }

    @Test fun fadeRemainsAvailableForFourSecondsAndRelapseReusesTheVisibleMarker() = runTest {
        val link = MutableStateFlow(EdgeLink.LOST)
        val values = mutableListOf<EdgeLight>()
        edgeLights(link, flowOf(false)) { testScheduler.currentTime }.onEach(values::add).launchIn(backgroundScope)
        advanceTimeBy(12_000); runCurrent()
        link.value = EdgeLink.HEALTHY; runCurrent(); advanceTimeBy(2_000); runCurrent()
        assertEquals(.5f, values.last().brightness, .02f)
        assertTrue(values.last().recovering)
        assertTrue(values.dropWhile { !it.recovering }.zipWithNext().all { (a,b) -> a.brightness >= b.brightness })
        link.value = EdgeLink.LOST; runCurrent()
        assertEquals(EdgeLight.Alert, values.last())
        advanceTimeBy(3_000); runCurrent()
        assertEquals(EdgeLight.Alert, values.last())
        link.value = EdgeLink.HEALTHY; runCurrent(); advanceTimeBy(3_999); runCurrent()
        assertTrue(values.last().visible)
        advanceTimeBy(1); runCurrent()
        assertEquals(EdgeLight.Hidden, values.last())
    }

    @Test fun reducedMotionDoesNotRestartEitherDeadline() = runTest {
        val link = MutableStateFlow(EdgeLink.LOST)
        val reduced = MutableStateFlow(false)
        val seen = mutableListOf<EdgeLight>()
        edgeLights(link, reduced) { testScheduler.currentTime }.onEach(seen::add).launchIn(backgroundScope)
        advanceTimeBy(6_000); reduced.value = true; advanceTimeBy(6_000); runCurrent()
        assertEquals(EdgeLight.Alert, seen.last())
        link.value = EdgeLink.HEALTHY; runCurrent()
        val fixed = seen.last()
        assertTrue(fixed.visible && fixed.recovering)
        val count = seen.size
        advanceTimeBy(2_000); runCurrent()
        assertEquals(count, seen.size)
        reduced.value = false; runCurrent()
        assertEquals(.5f, seen.last().brightness, .02f)
        advanceTimeBy(2_000); runCurrent()
        assertEquals(EdgeLight.Hidden, seen.last())
    }

    @Test fun switchAcknowledgesOnlyTrafficOnTheRequestedMemberAndCoalescesTaps() = runTest {
        val session = MutableStateFlow(QuickReading("A", VpnStatus.ONLINE))
        val picker = QuickSwitch(backgroundScope)
        var commands = 0
        picker.pick("B") { commands++; session.awaitQuickResult("B") }
        picker.pick("B") { error("duplicate dispatch") }
        picker.pick("C") { error("concurrent dispatch") }
        runCurrent()
        assertEquals(1, commands)
        session.value = QuickReading("B", VpnStatus.CHECKING); runCurrent()
        assertTrue(picker.feedback.value!!.pending)
        session.value = QuickReading("B", VpnStatus.ONLINE); runCurrent()
        assertEquals(QuickResult.Connected, picker.feedback.value?.result)
        picker.pick("C") { session.awaitQuickResult("C") }; runCurrent()
        session.value = QuickReading("C", VpnStatus.FAILED, "Ошибка DNS"); runCurrent()
        assertEquals(QuickResult.Refused("Ошибка DNS"), picker.feedback.value?.result)
        picker.pick("B") { QuickResult.Current }; runCurrent()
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
        session.value = QuickReading("reserve", VpnStatus.CHECKING); runCurrent()
        assertTrue(results.isEmpty())
        session.value = QuickReading("reserve", VpnStatus.ONLINE); runCurrent()
        session.value = QuickReading("primary", VpnStatus.FAILED); runCurrent()
        assertEquals(listOf(QuickResult.Connected), results)
    }

    @Test fun absenceOfAcknowledgementIsReported() = runTest {
        val result = async { MutableStateFlow(QuickReading("old", VpnStatus.ONLINE)).awaitQuickResult("new") }
        advanceTimeBy(60_000); runCurrent()
        assertTrue(result.await() is QuickResult.Refused)
    }
}
