package app.lernet.engine.boost

import app.lernet.config.model.BoostService
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BoostRuntimeTest {
    private val video = BoostServiceRoute(BoostService("video", "Видео", listOf("video.test"), "https://video.test/"), "video-tag")
    private val mail = BoostServiceRoute(BoostService("mail", "Почта", listOf("mail.test"), "https://mail.test/"), "mail-tag")
    private val de = BoostCandidate("main", "de-vpn", "DE", "a", null)
    private val berlin = BoostCandidate("reserve", "de-other", "DE", "b", null)
    private val foreign = BoostCandidate("nl", "nl-vpn", "NL", "c", null)
    private val wifi = BoostNetwork.identify("test-net", "Тестовая Wi-Fi")
    private val mobile = BoostNetwork.identify("other-test-net", "Тестовая мобильная сеть")
    private val plan = BoostPlan("media", listOf(video, mail), listOf(de, foreign, berlin), "closed", true)
    private val timeout = BoostProbe(BoostOutcome.TIMEOUT)

    @Test fun oneMissPreservesTheCurrentExitAndAForeignReserveIsKeptAfterLocalFailure() {
        val progress = ServicePath(video, plan)
        progress.newNetwork(10)
        val ordered = progress.ranked(emptyList(), wifi, 10)
        assertEquals(listOf(de, berlin, foreign), ordered)
        assertNull(progress.consume(progress.nextCheck(ordered, 10), timeout, ordered, 10))
        assertEquals(de.profileId, progress.status.profileId)
        assertEquals(ServicePath.Kind.ACTIVE, progress.nextCheck(ordered, 3010).kind)
        assertNull(progress.consume(progress.nextCheck(ordered, 3010), timeout, ordered, 3010))
        val sameCountry = progress.nextCheck(ordered, 6010)
        assertEquals(berlin, sameCountry.candidate)
        assertNull(progress.consume(sameCountry, timeout, ordered, 6010))
        val abroad = progress.nextCheck(ordered, 9010)
        assertEquals(foreign, abroad.candidate)
        val next = requireNotNull(progress.consume(abroad, BoostProbe.reply(22), ordered, 9020))
        assertEquals(de.profileId, progress.status.profileId)
        progress.accept(next, 9020)
        assertEquals(BoostServiceStatus(foreign.profileId, BoostPhase.RESERVE, "DE", "NL"), progress.status)
        assertEquals(de.profileId, ServicePath(mail, plan).status.profileId)
    }

    @Test fun allFailedExitsCloseOnlyThisSelectorAndItCanRecover() {
        val short = plan.copy(candidates = listOf(de, foreign))
        val progress = ServicePath(video, short)
        progress.newNetwork(1)
        repeat(2) { assertNull(progress.consume(progress.nextCheck(short.candidates, 1), timeout, short.candidates, 1)) }
        val deny = requireNotNull(progress.consume(progress.nextCheck(short.candidates, 1), timeout, short.candidates, 1))
        assertEquals("closed", deny.tag)
        progress.accept(deny, 1)
        assertEquals(BoostPhase.BLOCKED, progress.status.phase)
        assertNull(progress.status.profileId)
        assertEquals(de.profileId, ServicePath(mail, short).status.profileId)
        val recovery = requireNotNull(progress.consume(progress.nextCheck(short.candidates, 31_000), BoostProbe.reply(19), short.candidates, 31_000))
        progress.accept(recovery, 31_000)
        assertEquals(BoostPhase.ONLINE, progress.status.phase)
    }

    @Test fun runtimeUsesConfirmedSelectionsAndDisablingRevertsToThePrimary() = runTest {
        var enabled = true
        var accepted = false
        val switches = mutableListOf<Pair<String, String>>()
        val runtime = BoostRuntime(backgroundScope, now = { testScheduler.currentTime + 1_000 }, dispatcher = StandardTestDispatcher(testScheduler))
        val access = BoostAccess({ true }, { enabled }, { wifi }, probe = { candidate, url ->
            if (candidate == de && url == video.service.probeUrl) timeout else BoostProbe.reply(20)
        }, select = { tag, candidate -> switches.add(tag to candidate); accepted })
        runtime.attach("lease", plan, access)
        advanceTimeBy(16_000)
        runCurrent()
        assertTrue(switches.isNotEmpty())
        assertTrue(switches.all { it.first == video.selector })
        assertEquals(de.profileId, runtime.activity.value.services[video.service.id]?.profileId)
        accepted = true
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(berlin.profileId, runtime.activity.value.services[video.service.id]?.profileId)
        enabled = false
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(video.selector to de.tag, switches.last())
        assertEquals(BoostPhase.PAUSED, runtime.activity.value.services[video.service.id]?.phase)
        val attempts = runtime.journal.observations.value.size
        advanceTimeBy(60_000)
        assertEquals(attempts, runtime.journal.observations.value.size)
        runtime.detach()
        assertTrue(runtime.activity.value.services.isEmpty())
    }

    @Test fun historyKeepsTimeAndNetworkSeparateAcrossRestarts() {
        val path = Files.createTempDirectory("boost-history-test").resolve("history.jsonl")
        val now = 120_000_000L
        val journal = BoostJournal(path) { now }
        fun record(network: BoostNetwork, outcome: BoostOutcome, at: Long, ms: Int? = null) {
            journal.record(BoostObservation(plan.folderId, video.service.id, video.service.probeUrl, de.profileId, network, at, outcome, ms))
        }
        record(wifi, BoostOutcome.REPLY, now - BoostJournal.DAY_MS - 1, 21)
        record(wifi, BoostOutcome.TIMEOUT, now - 50)
        record(mobile, BoostOutcome.REPLY, now - 10, 87)
        Files.writeString(path, "\n{", StandardOpenOption.APPEND)
        val repaired = BoostJournal(path) { now }
        assertTrue(repaired.storageError.value)
        repaired.record(BoostObservation(plan.folderId, video.service.id, video.service.probeUrl, de.profileId, wifi, now, BoostOutcome.ERROR))
        assertFalse(repaired.storageError.value)
        val restored = BoostJournal(path) { now }.observations.value
        assertEquals(3, restored.size)
        assertEquals(BoostCounts(0, 2, 1, null), BoostCounts.of(restored.filter { it.network == wifi }))
        assertEquals(BoostCounts(1, 1, 0, 87), BoostCounts.of(restored.filter { it.network == mobile }))
    }
}
