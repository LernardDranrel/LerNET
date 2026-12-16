package app.lernet.engine.boost

import java.nio.file.Files
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class BoostCheckQueueTest {
    @get:Rule val scratch = TemporaryFolder.builder().assureDeletion().build()

    private inner class Fixture(scope: TestScope) : AutoCloseable {
        private val primary = BoostCandidate("main", "primary-probe", "DE", "a", null)
        private val reserve = BoostCandidate("reserve", "reserve-out", "DE", "b", null)
        private val rule = scratch.newFolder().toPath().resolve("reserve.json")
        private val auto = BoostAutoPlan("primary-out", listOf(BoostAutoExit(reserve.tag, reserve.tag, rule.toString())))
        private val plan = BoostPlan("folder", emptyList(), listOf(primary, reserve), "blocked", true, auto)
        private val now = { 1_000L + scope.testScheduler.currentTime }
        private val rows = mutableListOf<BoostTraffic>()
        private val runtime = BoostRuntime(scope.backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(scope.testScheduler))
        val status get() = runtime.activity.value
        val checks get() = runtime.journal.observations.value
        val reserveUsed get() = Files.readString(rule).contains("site-0.example")
        val requests = mutableListOf<Long>()
        var allowed = true
        var probeDuration = 0L
        var primaryOnline = true
        var network = BoostNetwork.identify("wifi", "Дом")

        fun burst(count: Int = 1, reservePath: Boolean = false) {
            val tag = if (reservePath) reserve.tag else auto.ordinaryTag
            repeat(count) { index ->
                repeat(2) { rows += BoostTraffic("flow-${rows.size}", "site-$index.example", tag, now(), null, 36, 0) }
            }
        }

        init {
            assertTrue(plan.prepareAutomaticRoutes())
            runtime.attach(
                "test", plan,
                BoostAccess({ true }, { true }, { network }, probe = { exit, _ ->
                    if (!allowed) {
                        null
                    } else {
                        requests += now()
                        delay(probeDuration)
                        if (exit == primary && !primaryOnline) BoostProbe(BoostOutcome.TIMEOUT) else BoostProbe.reply(22)
                    }
                }, select = { _, _ -> error("Automatic route") }, traffic = { BoostTrafficSample(rows) })
            )
        }

        override fun close() = runtime.detach()
    }

    @Test fun onlyTheRunningProbeIsShownAsCheckingWhileOthersWait() = runTest {
        Fixture(this).use { case ->
            case.probeDuration = 400
            case.burst(3)
            advanceTimeBy(4_001)
            val group = case.status.services.values
            assertEquals(2, group.count { it.waiting })
            assertEquals(BoostPhase.CHECKING, group.single { !it.waiting }.phase)
            advanceTimeBy(500)
            val updated = case.status.services.values
            assertEquals(2, updated.count { it.waiting })
            assertEquals(BoostPhase.ONLINE, updated.single { !it.waiting }.phase)
            advanceTimeBy(12_000)
            assertTrue(case.status.services.values.all { it.phase == BoostPhase.ONLINE && !it.waiting })
        }
    }

    @Test fun aBurstNeverQueuesUnboundedOrBelatedRequestsAndThePassiveCountIsIntact() = runTest {
        Fixture(this).use { case ->
            case.burst(129)
            advanceTimeBy(4_001)
            assertEquals(128, case.status.discovered.size)
            assertEquals(BoostTrafficCounts(258, 0), case.status.traffic)
            assertEquals(false, case.status.coverage?.saturated)
            advanceTimeBy(105_000)
            // First check at 4s and at most one every 2.5s, including the 90s boundary.
            assertEquals((0..36).map { 5_000L + 2_500L * it }, case.requests)
            assertEquals(37, case.checks.size)
            assertEquals(91L, case.status.expiredChecks)
            assertEquals(1L, case.status.skippedChecks)
            assertEquals(37, case.status.discovered.size)
            assertFalse(case.status.discovered.any { it.name == "site-128.example" })
            assertFalse(case.status.summary().orEmpty().contains("example"))
            case.network = BoostNetwork.identify("lan", "Кабель")
            advanceTimeBy(2_000)
            assertTrue(case.status.discovered.isEmpty())
            assertEquals(0L, case.status.expiredChecks)
            assertEquals(0L, case.status.skippedChecks)
        }
    }

    @Test fun expiredSilenceCannotSendANewProbeAfterTheBudgetReturns() = runTest {
        Fixture(this).use { case ->
            case.allowed = false
            case.burst()
            advanceTimeBy(110_000)
            case.allowed = true
            advanceTimeBy(10_000)
            assertTrue(case.checks.isEmpty())
            assertEquals(1L, case.status.expiredChecks)
            assertTrue(case.status.discovered.isEmpty())
            assertTrue(case.requests.isEmpty())
            case.burst()
            advanceTimeBy(10_000)
            assertEquals(1, case.checks.size)
        }
    }

    @Test fun aNewIndependentPairInTheQueueRefreshesItsLifetime() = runTest {
        Fixture(this).use { case ->
            case.allowed = false
            case.burst()
            advanceTimeBy(70_000)
            case.burst()
            advanceTimeBy(32_000)
            case.allowed = true
            advanceTimeBy(10_000)
            assertEquals(1, case.requests.size)
            assertEquals(1, case.checks.size)
        }
    }

    @Test fun timingOutWhileWaitingNeverRetiresAnInstalledRoute() = runTest {
        Fixture(this).use { case ->
            case.primaryOnline = false
            case.burst()
            advanceTimeBy(15_000)
            assertTrue(case.reserveUsed)
            case.allowed = false
            case.burst(reservePath = true)
            advanceTimeBy(100_000)
            case.allowed = true
            advanceTimeBy(9_000)
            assertTrue(case.reserveUsed)
            assertEquals(2, case.checks.size)
            assertEquals(BoostPhase.RESERVE, case.status.services.values.single().phase)
        }
    }
}
