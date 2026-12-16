package app.lernet.engine.boost

import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.NormalizedOutbound
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class BoostRuntimeTest {
    @get:Rule val scratch = TemporaryFolder.builder().assureDeletion().build()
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
        progress.resetChecks(10)
        val ordered = progress.ranked(emptyList(), wifi, 10)
        assertEquals(listOf(de, berlin, foreign), ordered)
        assertNull(progress.consume(progress.nextCheck(ordered, 10), timeout, ordered, 10))
        assertEquals(de.profileId, progress.status.profileId)
        assertEquals(ServicePath.Kind.ACTIVE, progress.nextCheck(ordered, 3010).kind)
        assertNull(progress.consume(progress.nextCheck(ordered, 3010), timeout, ordered, 3010))
        assertFalse(progress.reconsider(3_011, 4_000))
        assertEquals(BoostPhase.DEGRADED, progress.status.phase)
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
        progress.resetChecks(1)
        repeat(2) { assertNull(progress.consume(progress.nextCheck(short.candidates, 1), timeout, short.candidates, 1)) }
        val deny = requireNotNull(progress.consume(progress.nextCheck(short.candidates, 1), timeout, short.candidates, 1))
        assertEquals("closed", deny.tag)
        progress.accept(deny, 1)
        assertFalse(progress.reconsider(100, 1_000))
        assertEquals(BoostPhase.BLOCKED, progress.status.phase)
        assertNull(progress.status.profileId)
        assertEquals(de.profileId, ServicePath(mail, short).status.profileId)
        val recovery = requireNotNull(
            progress.consume(progress.nextCheck(short.candidates, 31_000), BoostProbe.reply(19), short.candidates, 31_000)
        )
        progress.accept(recovery, 31_000)
        assertEquals(BoostPhase.ONLINE, progress.status.phase)
    }

    @Test fun newRepliesOnTheSelectedReserveCanCancelSuspicionButNeverProveASwitch() {
        val path = ServicePath(video, plan, automatic = true)
        path.resetChecks(1)
        path.accept(ServicePath.Selection(berlin.tag, berlin), 10)
        path.suspect(11)
        assertFalse(path.reconsider(11, 12))
        assertTrue(path.reconsider(12, 14))
        assertEquals(BoostPhase.RESERVE, path.status.phase)
        assertEquals(berlin.profileId, path.status.profileId)
        path.suspect(15)
        path.switchError()
        assertFalse(path.reconsider(16, 20))
        assertEquals(BoostPhase.SWITCH_ERROR, path.status.phase)
    }

    @Test fun runtimeUsesConfirmedSelectionsAndDisablingRevertsToThePrimary() = runTest {
        var enabled = true
        var accepted = false
        val switches = mutableListOf<Pair<String, String>>()
        val runtime = BoostRuntime(
            backgroundScope,
            now = { testScheduler.currentTime + 1_000 },
            dispatcher = StandardTestDispatcher(testScheduler)
        )
        val access = BoostAccess({ true }, { enabled }, { wifi }, probe = { candidate, url ->
            if (candidate == de && url == video.service.probeUrl) timeout else BoostProbe.reply(20)
        }, select = { tag, candidate ->
            switches.add(tag to candidate)
            accepted
        })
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

    @Test fun aProbeAlreadyInFlightDuringClearCannotRepopulateThatFoldersFile() = runTest {
        val file = scratch.newFolder().toPath().resolve("checks.jsonl")
        val now = { 100_000L + testScheduler.currentTime }
        val journal = BoostJournal(file, now)
        val runtime = BoostRuntime(backgroundScope, journal, now, StandardTestDispatcher(testScheduler))
        val response = CompletableDeferred<Unit>()
        val sent = mutableListOf<String>()
        runtime.attach(
            "core", plan,
            BoostAccess({ true }, { true }, { wifi }, probe = { _, url ->
                sent.add(url)
                response.await()
                BoostProbe.reply(31)
            }, select = { _, _ -> error("Keep the primary") })
        )
        runCurrent()
        assertEquals(listOf(video.service.probeUrl), sent)
        assertTrue(runtime.forgetHistory(plan.folderId))
        response.complete(Unit)
        runCurrent()
        assertEquals(de.profileId, runtime.activity.value.services[video.service.id]?.profileId)
        assertTrue(journal.observations.value.isEmpty())
        assertTrue(BoostJournal(file, now).observations.value.isEmpty())
        advanceTimeBy(2_501)
        assertEquals(listOf(video.service.probeUrl, mail.service.probeUrl), sent)
        assertEquals(mail.service.id, BoostJournal(file, now).observations.value.single().serviceId)
        runtime.detach()
    }

    @Test fun failedClearKeepsBothTheGraphAndAnOutstandingMeasurementUntilTheOwnerCanRetry() = runTest {
        val path = scratch.newFolder().toPath().resolve("unavailable")
        Files.createDirectory(path)
        val now = { 100_000L + testScheduler.currentTime }
        val journal = BoostJournal(path, now)
        val runtime = BoostRuntime(backgroundScope, journal, now, StandardTestDispatcher(testScheduler))
        val response = CompletableDeferred<BoostProbe>()
        runtime.attach(
            "core", plan,
            BoostAccess({ true }, { true }, { wifi }, probe = { _, _ -> response.await() }, select = { _, _ -> false })
        )
        runCurrent()
        runtime.history.count(plan.folderId, wifi, BoostRevision("main", "a"), now(), true)
        runtime.history.flush(now())
        assertFalse(runtime.forgetHistory(plan.folderId))
        response.complete(BoostProbe.reply(22))
        runCurrent()
        assertTrue(Files.isDirectory(path))
        assertEquals(plan.folderId, runtime.history.record.value.periods.single().folderId)
        assertEquals(plan.folderId, journal.observations.value.single().folderId)
        Files.delete(path)
        assertTrue(runtime.forgetHistory(plan.folderId))
        assertTrue(runtime.history.record.value.periods.isEmpty())
        assertTrue(journal.observations.value.isEmpty())
        assertTrue(BoostJournal(path, now).observations.value.isEmpty())
        runtime.detach()
    }

    @Test fun clearingAnUnrelatedFolderPreservesAnInFlightCheck() = runTest {
        val now = { 100_000L + testScheduler.currentTime }
        val runtime = BoostRuntime(backgroundScope, now = now, dispatcher = StandardTestDispatcher(testScheduler))
        val response = CompletableDeferred<Unit>()
        runtime.attach(
            "core", plan,
            BoostAccess({ true }, { true }, { wifi }, probe = { _, _ ->
                response.await()
                BoostProbe.reply(31)
            }, select = { _, _ -> false })
        )
        runCurrent()
        assertTrue(runtime.forgetHistory("different"))
        response.complete(Unit)
        runCurrent()
        assertEquals(plan.folderId, runtime.journal.observations.value.single().folderId)
        runtime.detach()
    }

    @Test fun rapidRestartsWaitForTheLastNativeCallEvenWhenTheMiddleObserverIsCancelled() = runTest {
        val runtime = BoostRuntime(
            backgroundScope, now = { testScheduler.currentTime + 1_000 },
            dispatcher = StandardTestDispatcher(testScheduler)
        )
        val finish = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        fun access(owner: String) = BoostAccess({ true }, { true }, { wifi }, probe = { _, _ ->
            calls += owner
            if (owner == "first") withContext(NonCancellable) { finish.await() }
            BoostProbe.reply(22)
        }, select = { _, _ -> error("No selector changes") })
        runtime.attach("first", plan, access("first"))
        runCurrent()
        runtime.attach("second", plan, access("second"))
        runCurrent()
        runtime.attach("third", plan, access("third"))
        runCurrent()
        val before = calls.toList()
        finish.complete(Unit)
        runCurrent()
        assertEquals(listOf("first"), before)
        assertEquals(listOf("first", "third"), calls)
        assertEquals(1, runtime.journal.observations.value.size)
    }

    @Test fun failedReturnToPrimaryIsRetriedEvenAfterAnExceptionAndNeverProbesWhileOff() = runTest {
        var enabled = true
        var restored = false
        var resets = 0
        val runtime = BoostRuntime(
            backgroundScope, now = { testScheduler.currentTime + 1_000 },
            dispatcher = StandardTestDispatcher(testScheduler)
        )
        val one = plan.copy(routes = listOf(video))
        runtime.attach(
            "lease", one,
            BoostAccess({ true }, { enabled }, { wifi }, probe = { candidate, _ ->
                if (candidate == de) timeout else BoostProbe.reply(19)
            }, select = { _, tag ->
                if (tag != de.tag) {
                    true
                } else {
                    if (++resets == 1) throw IOException("gone")
                    restored
                }
            })
        )
        advanceTimeBy(12_000)
        assertEquals(berlin.profileId, runtime.activity.value.services[video.service.id]?.profileId)
        enabled = false
        val attempts = runtime.journal.observations.value.size
        advanceTimeBy(5_000)
        val failed = runtime.activity.value
        assertTrue(failed.resetFailed)
        assertTrue(failed.summary().orEmpty().contains("не снято"))
        assertEquals(BoostPhase.SWITCH_ERROR, failed.services[video.service.id]?.phase)
        assertTrue(resets >= 2)
        restored = true
        advanceTimeBy(2_000)
        val success = runtime.activity.value
        assertFalse(success.resetFailed)
        assertEquals(BoostPhase.PAUSED, success.services[video.service.id]?.phase)
        assertEquals(de.profileId, success.services[video.service.id]?.profileId)
        assertEquals(attempts, runtime.journal.observations.value.size)
        runtime.detach()
    }

    @Test fun removingAServiceOrEditingAnExitRevokesFutureChecksAndDropsALateAnswer() = runTest {
        fun member(id: String, port: Int) = BoostMember(
            id,
            NormalizedOutbound(
                "$id-out", "vpn", "socks",
                """{"type":"socks","tag":"vpn","server":"127.0.0.1","server_port":$port}"""
            )
        )
        val members = listOf(member("main", 8001), member("reserve", 8002))
        val saved = FolderBoost(enabled = true, services = listOf(video.service))
        val live = plan.copy(
            routes = listOf(video), memberIds = setOf("main", "reserve"),
            candidates = listOf(de, berlin).zip(members) { candidate, item ->
                candidate.copy(fingerprint = boostFingerprint(item.outbound.singBoxJson))
            }
        )
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", boostFingerprint("abc"))
        fun source(items: List<BoostMember> = members, settings: FolderBoost = saved) = BoostSource("media", settings, items)
        var current = source()
        assertNull(current.pauseReason(live))
        assertNotNull(source(members.take(1)).pauseReason(live))
        assertNotNull(source(settings = saved.copy(services = listOf(mail.service))).pauseReason(live))
        assertNull(source(settings = saved.copy(services = listOf(video.service, mail.service))).pauseReason(live))
        assertNull(source(members.reversed()).pauseReason(live))
        val runtime = BoostRuntime(
            backgroundScope, now = { testScheduler.currentTime + 1_000 },
            dispatcher = StandardTestDispatcher(testScheduler)
        )
        var started = 0
        val ack = CompletableDeferred<BoostProbe>()
        runtime.attach(
            "lease", live,
            BoostAccess(
                { true }, { true }, { wifi },
                probe = { _, _ ->
                    started++
                    ack.await()
                }, select = { _, _ -> error("No reserve was confirmed") },
                pauseReason = { current.pauseReason(live) }
            )
        )
        advanceTimeBy(8_000)
        assertEquals(1, started)
        val installed = requireNotNull(runtime.activity.value.installed)
        val folder = FolderConnection(boost = saved, countries = mapOf("main" to "DE", "reserve" to "DE"))
        assertTrue(installed.matches(folder, live.memberIds))
        assertFalse(installed.matches(folder, live.memberIds + "another"))
        current = source(listOf(members.first(), member("reserve", 9002)))
        ack.complete(BoostProbe.reply(5))
        advanceTimeBy(60_000)
        assertEquals(1, started)
        assertTrue(runtime.journal.observations.value.isEmpty())
        assertTrue(runtime.activity.value.pauseReason.orEmpty().contains("переподключения"))
        assertEquals(BoostPhase.PAUSED, runtime.activity.value.services[video.service.id]?.phase)
        runtime.detach()
    }

    @Test fun aTemporarilyUnreadableJournalCannotBeReplacedByOneNewSample() {
        val path = scratch.newFolder().toPath().resolve("history.jsonl")
        val now = 120_000_000L
        val older = BoostObservation("other", mail.service.id, mail.service.probeUrl, de.profileId, wifi, now - 1, BoostOutcome.REPLY, 9)
        BoostJournal(path) { now }.record(older)
        // The first read fails, then the original file becomes readable at the same path.
        val backup = Files.move(path, path.resolveSibling("original"))
        Files.createDirectory(path)
        val journal = BoostJournal(path) { now }
        assertTrue(journal.storageError.value)
        val fresh = BoostObservation(
            plan.folderId, video.service.id, video.service.probeUrl, berlin.profileId, mobile, now,
            BoostOutcome.TIMEOUT
        )
        journal.record(fresh)
        assertTrue(Files.isDirectory(path))
        assertEquals(listOf(fresh), journal.observations.value)
        Files.delete(path)
        Files.move(backup, path)
        val latest = fresh.copy(outcome = BoostOutcome.REPLY, delayMs = 10)
        journal.record(latest)
        assertFalse(journal.storageError.value)
        assertEquals(listOf(older, fresh, latest), BoostJournal(path) { now }.observations.value)
        assertTrue(journal.clear(plan.folderId))
        assertEquals(listOf(older), BoostJournal(path) { now }.observations.value)
    }

    @Test fun historyKeepsTimeAndNetworkSeparateAcrossRestarts() {
        val path = scratch.newFolder().toPath().resolve("history.jsonl")
        val now = 120_000_000L
        val journal = BoostJournal(path) { now }
        fun record(network: BoostNetwork, outcome: BoostOutcome, at: Long, ms: Int? = null) {
            journal.record(
                BoostObservation(plan.folderId, video.service.id, video.service.probeUrl, de.profileId, network, at, outcome, ms)
            )
        }
        record(wifi, BoostOutcome.REPLY, now - BoostJournal.DAY_MS - 1, 21)
        record(wifi, BoostOutcome.TIMEOUT, now - 50)
        record(mobile, BoostOutcome.REPLY, now - 10, 87)
        Files.writeString(path, "\n{", StandardOpenOption.APPEND)
        val repaired = BoostJournal(path) { now }
        assertTrue(repaired.storageError.value)
        repaired.record(
            BoostObservation(plan.folderId, video.service.id, video.service.probeUrl, de.profileId, wifi, now, BoostOutcome.ERROR)
        )
        assertFalse(repaired.storageError.value)
        val restored = BoostJournal(path) { now }.observations.value
        assertEquals(3, restored.size)
        assertEquals(BoostCounts(0, 2, 1, null), BoostCounts.of(restored.filter { it.network == wifi }))
        assertEquals(BoostCounts(1, 1, 0, 87), BoostCounts.of(restored.filter { it.network == mobile }))
    }
}
