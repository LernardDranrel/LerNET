package app.lernet.engine.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TunnelProbeScheduleTest {
    private fun schedule() = TunnelProbeSchedule(firstMs = { 5_000L }, confirmMs = { 4_000L }, cooldownMs = { 60_000L })

    @Test
    fun onlyOneCheckAfterStartAndNoneWhileTrafficIsAnswered() {
        val s = schedule()
        s.onStart(0)
        assertNull(s.takeDue(4_999))
        assertEquals(TunnelProbeSchedule.Reason.START, s.takeDue(5_000))
        assertEquals(TunnelProbeSchedule.Verdict.HEALTHY, s.onResult(5_200, ok = true))
        var up = 0L
        var replies = 0L
        for (t in 6_000L..600_000L step 1_000L) {
            up += 2_000
            replies += 1
            s.onTraffic(t, up, replies)
            assertNull("no check at $t while replies keep coming", s.takeDue(t))
        }
    }

    @Test
    fun unansweredTrafficTriggersACheckAfterSilenceAndCooldown() {
        val s = schedule()
        s.onStart(0)
        s.takeDue(5_000)
        s.onResult(5_000, ok = true)
        s.onTraffic(6_000, 10_000, 3)
        for (t in 7_000L..64_000L step 1_000L) {
            s.onTraffic(t, 10_000 + t, 3)
            assertNull("cooldown holds at $t", s.takeDue(t))
        }
        s.onTraffic(65_000, 80_000, 3)
        assertEquals(TunnelProbeSchedule.Reason.SILENCE, s.takeDue(65_000))
    }

    @Test
    fun idleTimeDoesNotCountAsWaitingForTheFirstUpload() {
        val s = schedule()
        s.onStart(0)
        s.takeDue(5_000)
        s.onResult(5_200, ok = true)
        s.onTraffic(6_000, 10_000, 2)
        s.onTraffic(600_000, 10_080, 2)
        s.onTraffic(601_000, 15_000, 2)
        assertNull(s.takeDue(601_000))
        s.onTraffic(608_999, 15_000, 2)
        assertNull(s.takeDue(608_999))
        s.onTraffic(609_000, 15_000, 2)
        assertEquals(TunnelProbeSchedule.Reason.SILENCE, s.takeDue(609_000))
    }

    @Test
    fun repliesAndCounterResetsWithdrawDeferredSilenceButKeepIndependentChecks() {
        for ((upload, replies) in listOf(10_000L to 3L, 10_000L to 0L, 7_000L to 2L)) {
            val s = schedule()
            s.onTraffic(0, 1_000, 2)
            s.onTraffic(1_000, 10_000, 2)
            s.onTraffic(9_000, 10_000, 2)
            val reason = requireNotNull(s.takeDue(9_000))
            s.defer(reason, 10_000)
            s.onTraffic(9_300, upload, replies)
            assertNull(s.takeDue(10_000))
            s.onNetworkChanged(11_000)
            s.onTraffic(12_000, 11_000, 4)
            assertEquals(TunnelProbeSchedule.Reason.NETWORK, s.takeDue(16_000))
        }
    }

    @Test fun anInterruptedFeedCannotAgeTheOldWaitOrAbandonAConfirmation() {
        val s = schedule()
        s.onTraffic(0, 0, 0)
        s.onTraffic(1_000, 3_000, 0)
        s.onFeedInterrupted()
        s.onTraffic(61_000, 3_000, 0)
        s.onTraffic(69_000, 3_000, 0)
        assertNull(s.takeDue(70_000))
        s.onHint(75_000)
        s.takeDue(75_000)
        s.onResult(75_000, false)
        s.onFeedInterrupted()
        assertEquals(TunnelProbeSchedule.Reason.CONFIRM, s.takeDue(79_000))
    }

    @Test
    fun idleTunnelIsNeverChecked() {
        val s = schedule()
        s.onStart(0)
        s.takeDue(5_000)
        s.onResult(5_000, ok = true)
        for (t in 6_000L..3_600_000L step 5_000L) {
            s.onTraffic(t, 1_000, 2)
            assertNull(s.takeDue(t))
        }
    }

    @Test
    fun failureIsConfirmedOnceAfterJitterNotTwoSeconds() {
        val s = schedule()
        s.onStart(0)
        s.takeDue(5_000)
        assertEquals(TunnelProbeSchedule.Verdict.CONFIRM, s.onResult(5_500, ok = false))
        assertNull(s.takeDue(7_500))
        assertEquals(TunnelProbeSchedule.Reason.CONFIRM, s.takeDue(9_500))
        assertEquals(TunnelProbeSchedule.Verdict.FAILED, s.onResult(9_700, ok = false))
        assertNull(s.takeDue(20_000))
    }

    @Test fun aSecondSignalDoesNotCountAsIndependentConfirmation() {
        val s = schedule()
        s.onStart(0)
        s.takeDue(5_000)
        assertEquals(TunnelProbeSchedule.Verdict.CONFIRM, s.onResult(5_000, ok = false))
        s.onHint(5_001)
        s.onRequest(5_002)
        assertNull(s.takeDue(8_999))
        assertEquals(TunnelProbeSchedule.Reason.CONFIRM, s.takeDue(9_000))
        s.defer(TunnelProbeSchedule.Reason.CONFIRM, 40_000)
        s.onHint(9_010)
        assertNull(s.takeDue(39_999))
        assertEquals(TunnelProbeSchedule.Reason.CONFIRM, s.takeDue(40_000))
    }

    @Test fun anotherHintCannotStealAReservedHandshakeBeforeTheBudgetResets() {
        val s = schedule()
        s.onHint(1_000)
        assertEquals(TunnelProbeSchedule.Reason.HINT, s.takeDue(1_000))
        s.defer(TunnelProbeSchedule.Reason.HINT, 40_000)
        s.onHint(2_000)
        assertNull(s.takeDue(39_999))
        assertEquals(TunnelProbeSchedule.Reason.HINT, s.takeDue(40_000))
    }

    @Test fun anExplicitRequestCanJoinADeferredCheckWithoutSkippingItsBudget() {
        val s = schedule()
        s.onTraffic(0, 0, 0)
        s.onTraffic(1_000, 3_000, 0)
        s.onTraffic(9_000, 3_000, 0)
        val due = requireNotNull(s.takeDue(9_000))
        s.defer(due, 40_000)
        s.onRequest(12_000)
        s.onTraffic(14_000, 3_000, 1)
        assertNull(s.takeDue(39_999))
        assertEquals(TunnelProbeSchedule.Reason.USER, s.takeDue(40_000))
    }

    @Test fun aUserReplyInterruptsTwoMissesButNeverFakesAnHttpsTime() {
        val s = schedule()
        s.onStart(0)
        s.takeDue(5_000)
        s.onResult(5_100, ok = false)
        s.onPrimaryReply(6_000)
        assertNull(s.takeDue(9_100))
        assertEquals(0, s.failureCount)
        s.onHint(75_000)
        assertEquals(TunnelProbeSchedule.Reason.HINT, s.takeDue(75_000))
        s.onPrimaryReply(75_150)
        assertEquals(TunnelProbeSchedule.Verdict.TRAFFIC, s.onResult(79_000, ok = false))
        assertEquals(0, s.failureCount)
        assertNull(s.takeDue(83_000))
    }

    @Test fun passiveRecoveryStillCompletesAnExplicitReadingAtThePlannedTime() {
        val s = schedule()
        s.onStart(0)
        s.takeDue(5_000)
        s.onResult(5_100, ok = false)
        s.onRequest(5_600)
        s.onPrimaryReply(6_000)
        assertNull(s.takeDue(9_099))
        assertEquals(TunnelProbeSchedule.Reason.USER, s.takeDue(9_100))
        assertEquals(TunnelProbeSchedule.Verdict.CONFIRM, s.onResult(11_000, ok = false))
    }

    @Test
    fun networkChangeSkipsCooldown() {
        val s = schedule()
        s.onStart(0)
        s.takeDue(5_000)
        s.onResult(5_000, ok = true)
        s.onNetworkChanged(10_000)
        assertEquals(TunnelProbeSchedule.Reason.NETWORK, s.takeDue(15_000))
    }

    @Test
    fun defaultTimingsAreRandomWithinBounds() {
        val s = TunnelProbeSchedule()
        repeat(50) {
            s.onStart(0)
            val at = s.nextCheckAt()!!
            assert(at in 3_000L..8_000L) { "first check at $at" }
        }
    }

    @Test
    fun hintChecksSoonButRespectsTheCooldownAfterASuccess() {
        val s = schedule()
        s.onStart(0)
        s.takeDue(5_000)
        s.onResult(5_000, ok = true)
        s.onHint(10_000)
        assertNull("cooldown after a passed check", s.takeDue(10_000))
        s.onHint(70_000)
        assertEquals(TunnelProbeSchedule.Reason.HINT, s.takeDue(70_000))
        // While a check runs, more hints add nothing.
        s.onHint(70_500)
        assertNull(s.takeDue(70_500))
    }

    @Test
    fun aHoldWaitsItsPauseAndSilenceDoesNotCutItShort() {
        val s = schedule()
        s.onStart(0)
        s.takeDue(5_000)
        s.onResult(5_000, ok = false)
        s.takeDue(9_000)
        assertEquals(TunnelProbeSchedule.Verdict.FAILED, s.onResult(9_000, ok = false))
        s.planHold(9_000, 120_000)
        var up = 0L
        for (t in 10_000L until 129_000L step 1_000L) {
            up += 5_000
            s.onTraffic(t, up, 0)
            s.onHint(t)
            assertNull("held at $t", s.takeDue(t))
        }
        assertEquals(TunnelProbeSchedule.Reason.HOLD, s.takeDue(129_000))
    }

    @Test
    fun aNetworkChangeStillChecksSoonDuringAHold() {
        val s = schedule()
        s.onStart(0)
        s.takeDue(5_000)
        s.onResult(5_000, ok = true)
        s.planHold(6_000, 600_000)
        s.onNetworkChanged(7_000)
        assertEquals(TunnelProbeSchedule.Reason.NETWORK, s.takeDue(12_000))
    }

    @Test
    fun aFailedRoundStartsACooldownSoSilenceDoesNotRetestAtOnce() {
        val s = schedule()
        s.onStart(0)
        s.takeDue(5_000)
        s.onResult(5_000, ok = false)
        s.takeDue(9_000)
        s.onResult(9_000, ok = false)
        var up = 0L
        for (t in 10_000L until 69_000L step 1_000L) {
            up += 5_000
            s.onTraffic(t, up, 0)
            assertNull("cooldown at $t", s.takeDue(t))
        }
    }

    @Test
    fun aCheckBlockedByTheBudgetIsMovedNotDropped() {
        val s = schedule()
        s.onStart(0)
        val reason = s.takeDue(5_000)!!
        s.defer(reason, 40_000)
        assertNull(s.takeDue(39_999))
        assertEquals(TunnelProbeSchedule.Reason.START, s.takeDue(40_000))
    }

    @Test
    fun checkLimitsAllowAJammedHandshake() {
        assertEquals(15_000L, TunnelProbeSchedule.CHECK_TIMEOUT_MS)
        assertEquals(20_000L, TunnelProbeSchedule.CALL_TIMEOUT_MS)
        val s = TunnelProbeSchedule()
        s.onStart(0)
        s.takeDue(s.nextCheckAt()!!)
        s.onResult(10_000, ok = false)
        val confirmAt = s.nextCheckAt()!! - 10_000
        assert(confirmAt in 10_000L..20_000L) { "confirm after $confirmAt" }
    }
}
