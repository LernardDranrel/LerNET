package app.lernet.engine.boost

import java.nio.file.Files
import java.nio.file.Paths
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BoostAutomaticTest {
    private val domain = "video.example"
    private val primary = BoostCandidate("main", "probe-main", "DE", "a", null)
    private val reserve = BoostCandidate("reserve", "reserve-out", "DE", "b", null)
    private val abroad = BoostCandidate("foreign", "foreign-out", "NL", "c", null)
    private val network = BoostNetwork.identify("fixture", "Тестовая сеть")
    private val timeout = BoostProbe(BoostOutcome.TIMEOUT)

    private fun automaticPlan(): BoostPlan {
        val directory = Files.createTempDirectory("lernet-auto-routes")
        val exits = listOf(reserve, abroad).map { BoostAutoExit(it.tag, it.tag, directory.resolve("${it.tag}.json").toString()) }
        return BoostPlan("folder", emptyList(), listOf(primary, abroad, reserve), "blocked", true,
            BoostAutoPlan("primary-out", exits)).also { assertTrue(it.prepareAutomaticRoutes()) }
    }

    @Test fun evidenceIsScopedToIndependentUnansweredUserHttpsConnections() {
        val detector = BoostTrafficFailures(1_000)
        val first = BoostTraffic("1", "Video.Example.", "primary-out", 1_100, null, 300, 0)
        val ready = first.copy(id = "2", startedAt = 3_000)
        fun inspect(at: Long, vararg flows: BoostTraffic) =
            detector.detect(flows.toList(), at) { _, exit -> exit == "primary-out" }
        assertTrue(inspect(5_100, first, first, ready).isEmpty())
        assertTrue(inspect(6_900, first, ready.copy(closedAt = 6_000)).isEmpty())
        assertTrue(inspect(6_900, first.copy(id = "older", startedAt = 999),
            first.copy(id = "private", domain = "intranet.local"), first.copy(id = "direct", outbound = "direct"),
            first.copy(id = "no-uplink", sentBytes = 0), first.copy(id = "unattributed", domain = "1.2.3.4")).isEmpty())
        assertEquals(setOf(domain), inspect(7_000, ready))
        assertTrue(inspect(10_000, first, ready).isEmpty())
        // A genuine reply aborts a new suspicion. Repeated observations of an old flow count only once.
        val slow = first.copy(id = "3", startedAt = 10_000)
        val next = first.copy(id = "4", startedAt = 15_000)
        assertTrue(inspect(14_001, slow).isEmpty())
        assertTrue(inspect(19_001, slow.copy(receivedBytes = 900), next).isEmpty())
        assertTrue(inspect(108_000, next).isEmpty())

        assertNull(BoostTraffic.userHttps("id", domain, 443, "tcp", "app-in", "primary-out", 1_000, null, 300, 0))
        assertNull(BoostTraffic.userHttps("id", domain, 443, "udp", "tun-in", "primary-out", 1_000, null, 300, 0))
        assertNull(BoostTraffic.userHttps("id", domain, 80, "tcp", "mixed-in", "primary-out", 1_000, null, 300, 0))
        assertNotNull(BoostTraffic.userHttps("id", domain, 443, "tcp", "mixed-in", "primary-out", 1_000, null, 300, 0))
    }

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
        }, select = { _, _ -> error("Automatic routes never control a manual selector") }, traffic = { flows })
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
            runtime.attach(plan, plan, BoostAccess({ true }, { true }, { network }, probe = { candidate, _ ->
                tested += candidate
                if (primaryReplies && candidate == primary) BoostProbe.reply(19) else timeout
            }, select = { _, _ -> error("Automatic checks must neither block nor use a manual selector") }, traffic = { flows }))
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
