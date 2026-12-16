package app.lernet.engine.boost

import java.nio.file.Files
import java.nio.file.Paths
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BoostAutomaticTest : BoostAutomaticFixture() {
    @Test fun autoLearnsWithoutServicesAndOnlyInstallsAConfirmedExactDomain() = runTest {
        val plan = automaticPlan()
        val auto = requireNotNull(plan.automatic)
        val primaryTag = auto.ordinaryTag
        val file = Paths.get(auto.exits.single { it.outboundTag == reserve.tag }.file)
        val marked = mutableListOf<BoostCandidate>()
        val flows = mutableListOf<BoostTraffic>()
        var enabled = true
        val now = { 1_000L + testScheduler.currentTime }
        val journal = BoostJournal(now = now)
        val runtime = BoostRuntime(backgroundScope, journal, now, StandardTestDispatcher(testScheduler))
        val access = BoostAccess({ true }, { enabled }, { network }, probe = { candidate, url ->
            assertEquals("https://$domain/", url)
            marked += candidate
            if (candidate == primary) timeout else BoostProbe.reply(22)
        }, select = { _, _ -> error("Automatic routes never control a manual selector") }, traffic = { BoostTrafficSample(flows) })
        runtime.attach("first-core", plan, access)
        advanceTimeBy(2_000)
        flows += BoostTraffic("one", domain, primaryTag, now(), null, 150, 0)
        advanceTimeBy(6_000)
        assertTrue(marked.isEmpty())
        flows += BoostTraffic("two", domain, primaryTag, now(), null, 150, 0)
        advanceTimeBy(4_001)
        assertEquals(listOf(primary), marked)
        assertEquals("""{"version":3,"rules":[]}""", Files.readString(file))
        advanceTimeBy(3_100)
        assertEquals(listOf(primary, reserve), marked)
        assertEquals("""{"version":3,"rules":[{"domain":["video.example"]}]}""", Files.readString(file))
        val discovered = runtime.activity.value.discovered.single()
        assertEquals(domain, discovered.name)
        assertEquals(BoostPhase.RESERVE, runtime.activity.value.services[discovered.id]?.phase)
        assertEquals(listOf(BoostOutcome.TIMEOUT, BoostOutcome.REPLY), journal.observations.value.map { it.outcome })
        assertTrue(journal.observations.value.all { it.automaticDomain == domain && it.network == network })

        runtime.detach()
        runtime.attach("restarted-core", plan, access)
        runCurrent()
        assertEquals(reserve.profileId, runtime.activity.value.services[discovered.id]?.profileId)
        advanceTimeBy(30_000)
        assertEquals(2, marked.size)
        enabled = false
        advanceTimeBy(2_000)
        assertEquals("""{"version":3,"rules":[]}""", Files.readString(file))
        assertTrue(runtime.activity.value.discovered.isEmpty())
    }

    @Test fun twoNewRepliesRetireAStaleReserveWarningWithoutInventingAnHttpsCheck() = runTest {
        val plan = automaticPlan()
        val tag = requireNotNull(plan.automatic).ordinaryTag
        val now = { 1_000L + testScheduler.currentTime }
        val events = MutableList(2) { BoostTraffic("silent-$it", domain, tag, now() + it, null, 150, 0) }
        val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
        val checks = mutableListOf<String>()
        runtime.attach(
            "first", plan,
            BoostAccess(
                { true }, { true }, { network },
                probe = { exit, _ ->
                    checks += exit.profileId
                    timeout
                }, select = { _, _ -> error("Automatic route") },
                traffic = { BoostTrafficSample(events) }
            )
        )
        fun phase() = runtime.activity.value.services.values.single().phase
        try {
            advanceTimeBy(25_000)
            assertEquals(BoostPhase.NO_RESERVE, phase())
            val before = runtime.journal.observations.value.toList()
            assertEquals(3, before.size)
            val reply = BoostTraffic("one", domain, tag, now(), null, 24, 72)
            events += reply
            events += reply.copy(id = "foreign", outbound = reserve.tag)
            events += reply.copy(id = "other", domain = "other.example")
            events[0] = events[0].copy(receivedBytes = 9)
            advanceTimeBy(3_000)
            assertEquals(BoostPhase.NO_RESERVE, phase())
            events += reply.copy(id = "two", startedAt = now())
            advanceTimeBy(3_000)
            assertEquals(BoostPhase.OBSERVING, phase())
            assertEquals(primary.profileId, runtime.activity.value.services.values.single().profileId)
            assertEquals(BoostServiceSummary.State.NORMAL, runtime.activity.value.serviceSummary.state)
            assertEquals(before, runtime.journal.observations.value)
            assertEquals(3, checks.size)
        } finally {
            runtime.detach()
        }
    }

    @Test fun repliesInTheLastSampleAfterReserveConfirmationCanStillPreventAnIpChange() = runTest {
        val plan = automaticPlan()
        val auto = requireNotNull(plan.automatic)
        var elapsed = 0L
        val now = { 1_000L + testScheduler.currentTime + elapsed }
        val flows = MutableList(2) { BoostTraffic("silent-$it", domain, auto.ordinaryTag, now() + it, null, 150, 0) }
        val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
        val tried = mutableListOf<BoostCandidate>()
        var recovering = false
        runtime.attach(
            "first", plan,
            BoostAccess({ true }, { true }, { network }, probe = { candidate, _ ->
                tried += candidate
                recovering = candidate == reserve
                if (tried.size == 1) timeout else BoostProbe.reply(18)
            }, select = { _, _ -> error("Automatic route") }, traffic = {
                if (recovering) {
                    // The listener has published a fresh pair between recording the probe and consuming this sample.
                    elapsed += 8L
                    repeat(2) { flows += BoostTraffic("answer-$it", domain, auto.ordinaryTag, now(), null, 200, 80) }
                    recovering = false
                }
                BoostTrafficSample(flows)
            })
        )
        try {
            advanceTimeBy(25_000)
            assertEquals(listOf(primary, reserve, primary), tried)
            assertEquals(primary.profileId, runtime.activity.value.services.values.single().profileId)
            val target = auto.exits.single { it.outboundTag == reserve.tag }
            assertFalse(Files.readString(Paths.get(target.file)).contains(domain))
            assertEquals(BoostTrafficCounts(4, 2), runtime.activity.value.traffic)
        } finally {
            runtime.detach()
        }
    }

    @Test fun timeSpentReadingLiveRowsCannotBeCountedAsSilence() = runTest {
        val plan = automaticPlan()
        val auto = requireNotNull(plan.automatic)
        var elapsed = 0L
        val now = { 1_000L + testScheduler.currentTime + elapsed }
        val flows = List(2) { BoostTraffic("open-$it", domain, auto.ordinaryTag, now(), null, 150, 0) }
        val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
        var reads = 0
        runtime.attach(
            "first", plan,
            BoostAccess(
                { true }, { true }, { network }, probe = { _, _ -> error("Too soon") },
                select = { _, _ -> error("No switches") }, traffic = {
                    reads++
                    if (reads == 2) elapsed += 4_010L
                    BoostTrafficSample(flows)
                }
            )
        )
        try {
            runCurrent()
            assertEquals(2, reads)
            assertEquals(BoostTrafficCounts(), runtime.activity.value.traffic)
            assertTrue(runtime.journal.observations.value.isEmpty())
        } finally {
            runtime.detach()
        }
    }

    @Test fun aRecoveryWhileTheReserveIsBeingCheckedGetsOneVerifiedChanceToKeepTheSameIp() = runTest {
        for (recovers in listOf(true, false)) {
            val plan = automaticPlan()
            val auto = requireNotNull(plan.automatic)
            val now = { 1_000L + testScheduler.currentTime }
            val flows = MutableList(2) { BoostTraffic("silent-$it", domain, auto.ordinaryTag, now() + it, null, 150, 0) }
            val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
            val tried = mutableListOf<BoostCandidate>()
            runtime.attach(
                "first", plan,
                BoostAccess({ true }, { true }, { network }, probe = { candidate, _ ->
                    tried += candidate
                    if (candidate == primary) {
                        if (recovers && tried.size > 1) BoostProbe.reply(22) else timeout
                    } else {
                        repeat(2) {
                            flows += BoostTraffic("answered-${tried.size}-$it", domain, auto.ordinaryTag, now(), null, 200, 80)
                        }
                        BoostProbe.reply(31)
                    }
                }, select = { _, _ -> error("Automatic route") }, traffic = { BoostTrafficSample(flows) })
            )
            try {
                advanceTimeBy(32_000)
                val requests = if (recovers) listOf(primary, reserve, primary) else listOf(primary, reserve, primary, reserve)
                assertEquals(requests, tried)
                val active = if (recovers) primary else reserve
                assertEquals(active.profileId, runtime.activity.value.services.values.single().profileId)
                val target = auto.exits.single { it.outboundTag == reserve.tag }
                assertEquals(!recovers, Files.readString(Paths.get(target.file)).contains(domain))
                assertEquals(requests.map { it.profileId }, runtime.journal.observations.value.map { it.profileId })
            } finally {
                runtime.detach()
            }
        }
    }

    @Test fun answersOnTheOriginalPathDuringTheLastReserveTimeoutAreStillFresh() = runTest {
        val plan = automaticPlan()
        val tag = requireNotNull(plan.automatic).ordinaryTag
        val now = { 1_000L + testScheduler.currentTime }
        val flows = MutableList(2) { BoostTraffic("silent-$it", domain, tag, now() + it, null, 150, 0) }
        val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
        runtime.attach(
            "first", plan,
            BoostAccess({ true }, { true }, { network }, probe = { exit, _ ->
                if (exit == abroad) {
                    repeat(2) { flows += BoostTraffic("answered-$it", domain, tag, now(), null, 200, 80) }
                    delay(750L)
                }
                timeout
            }, select = { _, _ -> error("Automatic route") }, traffic = { BoostTrafficSample(flows) })
        )
        try {
            advanceTimeBy(25_000)
            val state = runtime.activity.value.services.values.single()
            assertEquals(BoostPhase.OBSERVING, state.phase)
            assertEquals(primary.profileId, state.profileId)
            val verified = runtime.journal.observations.value
            assertEquals(3, verified.size)
            assertTrue(verified.all { it.outcome == BoostOutcome.TIMEOUT })
        } finally {
            runtime.detach()
        }
    }

    @Test fun noDelayedProbeAfterTwoAnswersWhileWaitingForTheHandshakeBudget() = runTest {
        val plan = automaticPlan()
        val tag = requireNotNull(plan.automatic).ordinaryTag
        val now = { 1_000L + testScheduler.currentTime }
        val flows = MutableList(2) { BoostTraffic("silent-$it", domain, tag, now() + it, null, 88, 0) }
        val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
        var charged = false
        var attempts = 0
        runtime.attach(
            "test", plan,
            BoostAccess({ true }, { true }, { network }, probe = { _, _ ->
                attempts++
                if (charged) BoostProbe.reply(30) else null
            }, select = { _, _ -> error("Automatic route") }, traffic = { BoostTrafficSample(flows) })
        )
        try {
            advanceTimeBy(5_001)
            assertTrue(runtime.activity.value.services.values.single().waiting)
            repeat(2) { flows += BoostTraffic("working-$it", domain, tag, now(), null, 33, 225) }
            charged = true
            advanceTimeBy(12_000)
            assertTrue(runtime.journal.observations.value.isEmpty())
            assertEquals(1, attempts)
            assertEquals(BoostPhase.OBSERVING, runtime.activity.value.services.values.single().phase)
        } finally {
            runtime.detach()
        }
    }

    @Test fun recoveryRequiresIndependentRecentAnswersOnTheSameExitWithNoMissingPolls() {
        val monitor = BoostTrafficFailures(0)
        val first = BoostTraffic("first", domain, "exit", 1_000, null, 30, 95)
        fun inspect(at: Long, vararg flows: BoostTraffic, gap: Long = 0, crowded: Boolean = false): Long? {
            monitor.detect(BoostTrafficSample(flows.toList(), interruption = gap, limited = crowded), at) { _, _ -> true }
            return monitor.replyingSince(domain, "exit")
        }
        assertNull(inspect(1_100, first, first))
        assertNull(inspect(1_200, first.copy(id = "b", outbound = "other")))
        assertNull(inspect(1_300, first.copy(id = "c", domain = "other.example")))
        assertNull(inspect(1_400, first.copy(id = "d", startedAt = 1_400), gap = 1))
        assertNull(inspect(1_500, first.copy(id = "e", startedAt = 1_500), gap = 1, crowded = true))
        assertEquals(1_400L, inspect(1_600, gap = 1))
        assertNull(inspect(7_000, first.copy(id = "f", startedAt = 3_000, receivedBytes = 0), gap = 1))
        assertNull(inspect(7_100, first.copy(id = "g", startedAt = 7_000), gap = 1))
        assertEquals(7_000L, inspect(8_000, first.copy(id = "h", startedAt = 7_600), gap = 1))
        assertNull(inspect(97_001, gap = 1))
    }

    @Test fun anOldOrRelabelledReplyDoesNotEraseANewerPairOfFailures() {
        val monitor = BoostTrafficFailures(0)
        val old = BoostTraffic("earlier", domain, "main", 1_000, null, 99, 0)
        fun detect(time: Long, vararg flows: BoostTraffic) =
            monitor.detect(BoostTrafficSample(flows.toList()), time) { _, _ -> true }
        assertTrue(detect(5_000, old).isEmpty())
        assertTrue(detect(7_000, old.copy(domain = "other.example", receivedBytes = 90)).isEmpty())
        assertEquals(0L, monitor.counts.replied)
        assertEquals(setOf(domain), detect(11_000, old.copy(id = "previous", startedAt = 7_000)))
        val newer = old.copy(id = "newer", startedAt = 13_000)
        assertTrue(detect(17_100, newer).isEmpty())
        assertTrue(detect(19_000, old.copy(receivedBytes = 90)).isEmpty())
        assertEquals(1L, monitor.counts.replied)
        assertEquals(setOf(domain), detect(24_000, old.copy(id = "last", startedAt = 20_000)))
        assertFalse(old.toString().contains(domain))
    }

    @Test fun successfulPrimaryOrExhaustedReservesNeverCreateABlockingRule() = runTest {
        for (primaryReplies in listOf(true, false)) {
            val plan = automaticPlan()
            val auto = requireNotNull(plan.automatic)
            val now = { 1_000L + testScheduler.currentTime }
            val flows = List(2) { index ->
                BoostTraffic(index.toString(), domain, auto.ordinaryTag, now() + index, null, 150, 0)
            }
            val tested = mutableListOf<BoostCandidate>()
            val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
            runtime.attach(
                plan, plan,
                BoostAccess(
                    { true }, { true }, { network }, probe = { candidate, _ ->
                        tested += candidate
                        if (primaryReplies && candidate == primary) BoostProbe.reply(19) else timeout
                    }, select = { _, _ -> error("Automatic checks must neither block nor use a manual selector") },
                    traffic = { BoostTrafficSample(flows) }
                )
            )
            advanceTimeBy(25_000)
            val expected = if (primaryReplies) listOf(primary) else listOf(primary, reserve, abroad)
            assertEquals(expected, tested)
            val status = runtime.activity.value.services.values.single()
            assertEquals(primary.profileId, status.profileId)
            assertEquals(if (primaryReplies) BoostPhase.ONLINE else BoostPhase.NO_RESERVE, status.phase)
            assertTrue(auto.exits.all { Files.readString(Paths.get(it.file)) == """{"version":3,"rules":[]}""" })
            runtime.detach()
        }
    }
}
