package app.lernet.engine.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LivePathCheckTest {
    private val schedule = TunnelProbeSchedule(firstMs = { 5_000L }, confirmMs = { 10_000L }, cooldownMs = { 90_000L })
    private val panel = LivePathCheck()

    @Test fun deliberateCheckSharesTheFlightAndNeverUsesTheOldNetwork() {
        panel.request()
        assertNull(panel.reading.value)
        schedule.onStart(0)
        panel.attach(schedule)
        repeat(5) { panel.request() }
        assertEquals(PathReading.Checking, panel.reading.value)
        assertEquals(TunnelProbeSchedule.Reason.USER, panel.takeDue(schedule, 1_000))
        panel.request()
        assertNull(panel.takeDue(schedule, 2_000))
        schedule.onResult(2_200, ok = true)
        panel.complete(schedule, 2_200, 125)
        assertEquals(PathReading.Result(125, 2_200), panel.reading.value)
        assertNull(panel.takeDue(schedule, 6_000))
        panel.request()
        assertEquals(TunnelProbeSchedule.Reason.USER, panel.takeDue(schedule, 6_100))
        val next = TunnelProbeSchedule()
        panel.attach(next)
        panel.complete(schedule, 6_900, 2)
        assertEquals(PathReading.Ready, panel.reading.value)
        panel.attach(null)
        panel.request()
        assertNull(panel.reading.value)
    }

    @Test fun onlyACompletePathMayReportOriginStatus() {
        panel.attach(schedule)
        panel.complete(schedule, 1, 23, httpStatus = 503)
        assertEquals(PathReading.Result(23, 1, httpStatus = 503), panel.reading.value)
        panel.complete(schedule, 2, null, httpStatus = 504)
        assertEquals(PathReading.Result(null, 2), panel.reading.value)
        panel.complete(schedule, 3, 10, routeConflict = true, httpStatus = 200)
        assertEquals(PathReading.Result(null, 3, routeConflict = true), panel.reading.value)
    }

    @Test fun repeatsCannotShortenConfirmationOrSpendAnotherHandshakeDuringTheWait() {
        schedule.onStart(0)
        panel.attach(schedule)
        assertEquals(TunnelProbeSchedule.Reason.START, panel.takeDue(schedule, 5_000))
        assertEquals(TunnelProbeSchedule.Verdict.CONFIRM, schedule.onResult(5_001, ok = false))
        panel.complete(schedule, 5_001, null)
        panel.request()
        assertNull(panel.takeDue(schedule, 6_144))
        assertEquals(PathReading.Waiting(9), panel.reading.value)
        repeat(100) { panel.request() }
        assertNull(panel.takeDue(schedule, 15_000))
        val due = requireNotNull(panel.takeDue(schedule, 15_001))
        assertEquals(TunnelProbeSchedule.Reason.CONFIRM, due)
        panel.deferred(schedule, due, 15_001, 12_500)
        assertEquals(PathReading.Waiting(13), panel.reading.value)
        panel.request()
        assertNull(panel.takeDue(schedule, 27_500))
        assertEquals(due, panel.takeDue(schedule, 27_501))
        panel.complete(schedule, 27_600, 18, routeConflict = true)
        assertEquals(PathReading.Result(null, 27_600, true), panel.reading.value)
    }

    @Test
    fun aBudgetPauseCannotLoseTheRequestedReadingWhenOrdinaryRepliesReturn() {
        schedule.onStart(0)
        panel.attach(schedule)
        panel.takeDue(schedule, 5_000)
        schedule.onResult(5_001, ok = false)
        panel.complete(schedule, 5_001, null)

        panel.request()
        assertNull(panel.takeDue(schedule, 6_000))
        val due = requireNotNull(panel.takeDue(schedule, 15_001))
        assertEquals(TunnelProbeSchedule.Reason.CONFIRM, due)
        panel.deferred(schedule, due, 15_001, 12_500)
        schedule.onPrimaryReply(16_000)
        assertNull(panel.takeDue(schedule, 27_500))
        assertEquals(PathReading.Waiting(1), panel.reading.value)
        assertEquals(TunnelProbeSchedule.Reason.USER, panel.takeDue(schedule, 27_501))
        assertEquals(TunnelProbeSchedule.Verdict.HEALTHY, schedule.onResult(27_610, true))
        panel.complete(schedule, 27_610, 109)
        assertEquals(PathReading.Result(109, 27_610), panel.reading.value)
    }

    @Test
    fun recoveryDuringAnInterruptedConfirmationKeepsOnlyARequestedMeasurement() {
        for (requested in listOf(false, true)) {
            schedule.onStart(0)
            panel.attach(schedule)
            panel.takeDue(schedule, 5_000)
            schedule.onResult(5_001, ok = false)
            panel.complete(schedule, 5_001, null)
            if (requested) panel.request()
            assertNull(panel.takeDue(schedule, 6_000))
            val due = requireNotNull(panel.takeDue(schedule, 15_001))
            schedule.onPrimaryReply(15_200)
            panel.deferred(schedule, due, 15_300, 10_000)
            assertEquals(0, schedule.failureCount)
            assertNull(panel.takeDue(schedule, 25_299))
            if (requested) {
                assertEquals(TunnelProbeSchedule.Reason.USER, panel.takeDue(schedule, 25_300))
            } else {
                assertEquals(PathReading.Ready, panel.reading.value)
                assertNull(panel.takeDue(schedule, 25_300))
            }
        }
    }

    @Test
    fun aUserRequestDuringABudgetLimitedHoldSurvivesRecovery() {
        schedule.onStart(0)
        panel.attach(schedule)
        schedule.planHold(0, 5_000)
        val due = requireNotNull(panel.takeDue(schedule, 5_000))
        assertEquals(TunnelProbeSchedule.Reason.HOLD, due)
        panel.deferred(schedule, due, 5_000, 20_000)
        schedule.onRequest(6_000)
        schedule.onPrimaryReply(6_001)
        assertNull(panel.takeDue(schedule, 24_999))
        assertEquals(TunnelProbeSchedule.Reason.USER, panel.takeDue(schedule, 25_000))
    }

    @Test
    fun aRealReplyDuringAnInterruptedSilenceCheckDoesNotCallForAnotherProbe() {
        val fast = TunnelProbeSchedule(silenceMs = 100, minUnansweredUpBytes = 1)
        panel.attach(fast)
        fast.onTraffic(0, 0, 0)
        fast.onTraffic(1, 200, 0)
        fast.onTraffic(500, 300, 0)
        val due = requireNotNull(panel.takeDue(fast, 550))
        fast.onTraffic(600, 300, 1)
        panel.deferred(fast, due, 700, 4_000)
        assertNull(panel.takeDue(fast, 1_000))
        assertEquals(PathReading.Ready, panel.reading.value)
        assertNull(panel.takeDue(fast, 4_700))
    }

    @Test fun anAnsweredConnectionWithdrawsTheDeferredSilenceCheckAndFreesTheButton() {
        val fast = TunnelProbeSchedule(silenceMs = 100, minUnansweredUpBytes = 1)
        panel.attach(fast)
        fast.onTraffic(0, 0, 0)
        fast.onTraffic(1, 200, 0)
        fast.onTraffic(500, 300, 0)
        val due = requireNotNull(panel.takeDue(fast, 550))
        panel.deferred(fast, due, 550, 4_000)
        fast.onTraffic(700, 300, 1)
        assertNull(panel.takeDue(fast, 900))
        assertEquals(PathReading.Ready, panel.reading.value)
    }
}
