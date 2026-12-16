package app.lernet.engine.boost

import java.nio.file.Files
import java.nio.file.Paths
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
class BoostHandoverTest : BoostAutomaticFixture() {
    @Test fun aHandoverDuringTheReadCannotWriteTheNewBatchToTheOldNetwork() = runTest {
        val alternate = BoostNetwork.identify("other", "Другой кабель")
        for (sameId in listOf(false, true)) {
            val plan = automaticPlan()
            val tag = requireNotNull(plan.automatic).ordinaryTag
            val clock = { 1_000L + testScheduler.currentTime }
            val runtime = BoostRuntime(backgroundScope, BoostJournal(now = clock), clock, StandardTestDispatcher(testScheduler))
            var source = network
            var generation = 1L
            var armed = false
            var valid = false
            fun sample(id: String) = BoostTrafficSample(listOf(BoostTraffic(id, domain, tag, clock(), null, 47, 150)))
            runtime.attach(
                "test", plan,
                BoostAccess(
                    { true }, { true }, { source },
                    probe = { _, _ -> error("No checks") }, select = { _, _ -> error("No switches") },
                    traffic = {
                        when {
                            armed -> {
                                armed = false
                                if (sameId) generation++ else source = alternate
                                sample("ambiguous")
                            }
                            valid -> sample("current")
                            else -> BoostTrafficSample(emptyList())
                        }
                    }, networkRevision = { generation }
                )
            )
            try {
                runCurrent()
                armed = true
                advanceTimeBy(2_500)
                assertFalse(armed)
                assertTrue(runtime.history.record.value.periods.isEmpty())
                valid = true
                advanceTimeBy(2_000)
                val period = runtime.history.record.value.periods.single()
                assertEquals(source, period.network)
                assertEquals(BoostTrafficCounts(1, 1), period.counts)
            } finally {
                runtime.detach()
            }
        }
    }

    @Test fun recoveryKeepsTotalsAndDoesNotConvertAListenerFailureIntoAPassiveCheck() = runTest {
        val now = { 1_000L + testScheduler.currentTime }
        val window = BoostTrafficWindow()
        val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
        runtime.attach(
            "core", automaticPlan(),
            BoostAccess(
                { true }, { true }, { network },
                probe = { _, _ -> error("No HTTPS checks across the gap") },
                select = { _, _ -> error("No exit change") }, traffic = { window.sample(now()) }
            )
        )
        runCurrent()
        assertEquals(BoostFeedState.SUBSCRIBING, runtime.activity.value.coverage!!.feed)
        val row = BoostTraffic("first", domain, "primary-out", now(), null, 20, 0)
        window.update(listOf(row, row.copy(id = "reply", receivedBytes = 20)), now(), reset = true)
        advanceTimeBy(5_100)
        assertEquals(BoostTrafficCounts(2, 1), runtime.activity.value.traffic)
        window.interrupt()
        advanceTimeBy(1_500)
        val interrupted = runtime.activity.value
        assertEquals(BoostFeedState.RESTORING, interrupted.coverage!!.feed)
        assertEquals("Boost · восстанавливаем наблюдение", interrupted.summary())
        assertEquals(BoostTrafficCounts(2, 1), interrupted.traffic)
        window.update(emptyList(), now(), reset = true)
        window.update(listOf(row.copy(id = "new", startedAt = now())), now())
        advanceTimeBy(8_000)
        val recovered = runtime.activity.value
        assertEquals(BoostFeedState.LIVE, recovered.coverage!!.feed)
        assertEquals(BoostTrafficCounts(3, 1), recovered.traffic)
        assertEquals("Boost · с ответом 1 из 3", recovered.summary())
        assertTrue(recovered.discovered.isEmpty())
        assertTrue(runtime.journal.observations.value.isEmpty())
        runtime.detach()
    }

    @Test fun networkHandoverRetiresPreviousDomainOverrideEvenForSameNetworkName() = runTest {
        val plan = automaticPlan()
        val now = { 1_000L + testScheduler.currentTime }
        val runtime = BoostRuntime(backgroundScope, BoostJournal(now = now), now, StandardTestDispatcher(testScheduler))
        val path = Paths.get(plan.automatic!!.exits.first().file)
        var networkRevision = 1L
        val flows = List(2) { BoostTraffic("$it", domain, "primary-out", now(), null, 20L, 0L) }
        runtime.attach(
            "core", plan,
            BoostAccess(
                { true }, { true }, { network },
                probe = { exit, _ -> if (exit == primary) timeout else BoostProbe.reply(22) },
                select = { _, _ -> error("No manual selector") },
                traffic = { BoostTrafficSample(flows) }, networkRevision = { networkRevision }
            )
        )
        advanceTimeBy(15_000)
        assertTrue(Files.readString(path).contains(domain))
        assertEquals(2L, runtime.history.record.value.periods.single().counts.unanswered)
        networkRevision++
        advanceTimeBy(3_000)
        assertFalse(Files.readString(path).contains(domain))
        assertTrue(runtime.activity.value.discovered.isEmpty())
        assertEquals(0L, runtime.activity.value.traffic!!.evaluated)
        assertEquals(2, runtime.journal.observations.value.size)
    }

    @Test fun sameDomainRuleCannotFollowANativeRetryOntoADifferentNetwork() = runTest {
        val mobile = BoostNetwork.identify("other", "Мобильная сеть")
        for (next in listOf(network, mobile, null)) {
            val plan = automaticPlan()
            val now = { 1_000L + testScheduler.currentTime }
            val runtime = BoostRuntime(backgroundScope, now = now, dispatcher = StandardTestDispatcher(testScheduler))
            val path = Paths.get(plan.automatic!!.exits.first().file)
            var current: BoostNetwork? = network
            var generation = 1L
            val flows = List(2) { BoostTraffic("$it", domain, "primary-out", now(), null, 20L, 0L) }
            val access = BoostAccess(
                { true }, { true }, { current },
                probe = { exit, _ -> if (exit == primary) timeout else BoostProbe.reply(22) },
                select = { _, _ -> error("No manual selector") }, traffic = { BoostTrafficSample(flows) },
                networkRevision = { generation }
            )
            runtime.attach("first", plan, access)
            advanceTimeBy(15_000)
            assertTrue(Files.readString(path).contains(domain))
            runtime.detach()
            current = next
            if (next == network) generation++
            runtime.attach("retry", plan, access)
            runCurrent()
            assertFalse("A previous network's rule survived on $next", Files.readString(path).contains(domain))
            assertTrue(runtime.activity.value.discovered.isEmpty())
            assertEquals(next, runtime.activity.value.network)
            if (next == null) {
                current = network
                advanceTimeBy(2_000)
                assertFalse(Files.readString(path).contains(domain))
            }
            assertEquals(0L, runtime.activity.value.traffic!!.evaluated)
            assertEquals(2L, runtime.history.record.value.periods.single().counts.unanswered)
            runtime.detach()
        }
    }

    @Test fun losingConnectivityDropsTheOverrideBeforeTheNextNetworkAppears() = runTest {
        val plan = automaticPlan()
        val rules = BoostAutoRoutes(plan.automatic!!)
        assertTrue(rules.select(domain, reserve.tag))
        var online = true
        val runtime = BoostRuntime(backgroundScope, dispatcher = StandardTestDispatcher(testScheduler))
        runtime.attach(
            "core", plan,
            BoostAccess(
                { true }, { true }, { network.takeIf { online } },
                probe = { _, _ -> error("No traffic to check") }, select = { _, _ -> error("No selector") }
            )
        )
        runCurrent()
        assertEquals(BoostPhase.RESERVE, runtime.activity.value.services.values.single().phase)
        online = false
        advanceTimeBy(1_100)
        assertNull(BoostAutoRoutes(plan.automatic).selected(domain))
        assertTrue(runtime.activity.value.discovered.isEmpty())
        assertNull(runtime.activity.value.network)
        online = true
        advanceTimeBy(1_100)
        assertEquals(network, runtime.activity.value.network)
        assertEquals(BoostTrafficCounts(), runtime.activity.value.traffic)
    }
}
