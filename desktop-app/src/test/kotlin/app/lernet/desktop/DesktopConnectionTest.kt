package app.lernet.desktop

import app.lernet.config.net.AppTraffic
import app.lernet.engine.RunMode
import app.lernet.engine.policy.VpnStatus
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopConnectionTest : DesktopConnectionFixture() {
    @Test fun aClearConfirmationRemovesOnlyUnchangedClosedRowsOfThatSnapshot() = runBlocking {
        val dir = Files.createTempDirectory("lernet-history-clear")
        val store = DesktopStore(dir)
        val state = DesktopTransfer.merge(StoredState(), androidArchive())
        store.save(
            state.copy(
                selectedProfileId = state.profiles.single().id, rules = emptyList(),
                mode = "PROXY", crashGuard = false
            )
        )
        fun row(id: String) = LiveConnection(
            id, "$id.example", "", "", "", listOf("proxy"),
            100, 130, "", "tcp", port = 443
        )
        val frame = AtomicReference(CoreDiagnostics(100, 130, listOf(row("remove"), row("hidden"), row("stays"))))
        val process = simulatedProcess(dir)
        DesktopController(
            store,
            process = process,
            runtime = WindowsRuntime(
                readDiagnostics = frame::get,
                coreExecutable = { it.resolve("controlled.exe") },
            ),
            checks = WindowsLinkChecks(
                measureTunnel = { _, _, _ -> TunnelHealthResult(latencyMs = 15) },
                networkSignature = { "fixture" },
                physicalConnected = { true },
            ),
        ).use { controller ->
            try {
                controller.connect()
                val history = controller.trafficLog.history
                withTimeout(20_000) { history.first { it.size == 3 } }
                frame.set(CoreDiagnostics(200, 320, listOf(row("stays"), row("later"))))
                val snapshot = withTimeout(12_000) { history.first { list -> list.count { !it.active } == 2 } }
                val accepted = snapshot.filter { it.host != "hidden.example" }.toSet()
                frame.set(CoreDiagnostics(300, 450, listOf(row("stays"))))
                withTimeout(12_000) { history.first { list -> list.count { !it.active } == 3 } }
                controller.trafficLog.clear(accepted)
                val remaining = withTimeout(12_000) { history.first { it.size == 3 } }
                assertEquals(setOf("stays.example", "hidden.example", "later.example"), remaining.map { it.host }.toSet())
                assertEquals("stays.example", remaining.single { it.active }.host)
            } finally {
                controller.disconnect()
            }
        }
        Unit
    }

    @Test fun connectAfterConfirmedStopIsNotLostBehindTheStopCallback() = runBlocking {
        val dir = Files.createTempDirectory("lernet-stop-before-notice")
        val store = DesktopStore(dir)
        saveSingleProxy(store)
        val stop = CountDownLatch(1)
        val notices = StandardTestDispatcher()
        val process = WindowsBoxProcess(
            dir, { _, _ -> WindowsSimpleRestorationTest.FakeProcess(allowStop = stop) },
            { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0
        )
        DesktopController(
            store,
            process = process,
            runtime = WindowsRuntime(
                readDiagnostics = { CoreDiagnostics() },
                coreExecutable = { it.resolve("controlled.exe") },
                stopDispatcher = notices,
            ),
            checks = WindowsLinkChecks(
                measureTunnel = { _, _, _ -> TunnelHealthResult(latencyMs = 15) },
                networkSignature = { "fixture" },
                physicalConnected = { true },
            ),
        ).use { controller ->
            try {
                controller.connect()
                val first = withTimeout(12_000) { process.state.first { it.status == TunnelStatus.RUNNING } }
                withTimeout(12_000) { controller.state.first { !it.changingConnection } }
                controller.disconnect()
                assertEquals(TunnelStatus.STOPPING, process.state.value.status)
                controller.connect()
                assertEquals(TunnelStatus.STOPPING, process.state.value.status)
                stop.countDown()
                withTimeout(12_000) { process.state.first { it.status == TunnelStatus.STOPPED } }
                controller.connect()
                assertTrue(
                    "Start was ignored after the core confirmed Stop",
                    controller.state.value.changingConnection &&
                        controller.state.value.connectionWork == ConnectionWork.PREPARING ||
                        process.state.value.attemptId != first.attemptId
                )
                val second = withTimeout(12_000) { process.state.first { it.status == TunnelStatus.RUNNING } }
                notices.scheduler.runCurrent()
                assertTrue(second.attemptId > first.attemptId)
                assertEquals(TunnelStatus.RUNNING, process.state.value.status)
                assertNotNull(process.captureRunningLaunch())
            } finally {
                stop.countDown()
                notices.scheduler.runCurrent()
            }
        }
        Unit
    }

    @Test fun aDelayedDiagnosticsReplyCannotReopenAStoppedSessionOrEnterTheNextHistory() = runBlocking {
        val dir = Files.createTempDirectory("lernet-diagnostics-generation")
        val store = DesktopStore(dir)
        val active = saveSingleProxy(store)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reads = AtomicInteger()
        val process = simulatedProcess(dir)
        DesktopController(
            store,
            process = process,
            runtime = WindowsRuntime(
                readDiagnostics = { diagnosticsResponse(reads, entered, release) },
                coreExecutable = { it.resolve("controlled.exe") },
            ),
            checks = WindowsLinkChecks(
                measureTunnel = { _, _, _ -> TunnelHealthResult(latencyMs = 15) },
                networkSignature = { "fixture" },
                physicalConnected = { true },
            ),
        ).use { controller ->
            try {
                controller.connect()
                check(entered.await(22, TimeUnit.SECONDS))
                controller.disconnect()
                withTimeout(12_000) { controller.tunnel.state.first { it.status == TunnelStatus.STOPPED } }
                controller.connect()
                withTimeout(12_000) { controller.tunnel.state.first { it.status == TunnelStatus.RUNNING } }
                release.countDown()
                val history = withTimeout(15_000) { controller.trafficLog.history.first { rows -> rows.any { it.host == "new.example" } } }
                assertEquals(listOf("new.example"), history.map { it.host })
                assertTrue(DesktopSessionMarks(dir).matchesLaunch(controller.state.value.saved, elevated = false))
                verifyStableSessionLabel(controller, active)
                controller.disconnect()
                val stopping = controller.trafficLog.sessionTrail.latest.value?.status
                assertTrue(
                    "Unexpected history immediately after Stop: $stopping",
                    stopping == VpnStatus.STOPPING || stopping == VpnStatus.OFF
                )
                assertNull(controller.trafficLog.sessionTrail.latest.value?.counters)
                assertFalse(DesktopSessionMarks(dir).resumeWanted)
                val archived = withTimeout(12_000) { controller.trafficLog.history.first { list -> list.none { it.active } } }
                assertTrue(archived.single().observationEnded)
                assertTrue(!journalSilent(archived.single()))
                controller.trafficLog.clear()
                withTimeout(12_000) { controller.trafficLog.history.first { it.isEmpty() } }
                assertTrue(controller.trafficLog.diagnostics.value.connections.isEmpty())
            } finally {
                release.countDown()
                controller.disconnect()
            }
        }
        Unit
    }

    @Test fun noLinkWaitsAndDiscardsOldReplyBeforeRemeasuringTheSameAddress() = runBlocking {
        val dir = Files.createTempDirectory("lernet-wait-for-link")
        val store = DesktopStore(dir)
        val active = saveSingleProxy(store)
        val link = AtomicReference("fixture")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val checks = AtomicInteger()
        val launches = AtomicInteger()
        val process = simulatedProcess(dir, launches)
        DesktopController(
            store,
            process = process,
            runtime = WindowsRuntime(
                readDiagnostics = { CoreDiagnostics() },
                coreExecutable = { it.resolve("controlled.exe") },
            ),
            checks = WindowsLinkChecks(
                measureTunnel = { _, _, _ ->
                    if (checks.incrementAndGet() == 1) {
                        entered.countDown()
                        check(release.await(24, TimeUnit.SECONDS))
                        TunnelHealthResult(latencyMs = 999)
                    } else {
                        TunnelHealthResult(latencyMs = 27)
                    }
                },
                networkSignature = link::get,
                physicalConnected = { link.get().isNotEmpty() },
            ),
        ).use { controller ->
            try {
                controller.connect()
                check(entered.await(22, TimeUnit.SECONDS))
                val original = AppTraffic.bind()
                assertTrue(original.route is AppTraffic.Route.Through)
                link.set("")
                release.countDown()
                val held = withTimeout(12_000) { controller.state.first { it.waitingForNetwork } }
                assertFalse(original.current)
                assertEquals(AppTraffic.Route.Closed, AppTraffic.route)
                assertNull(held.tunnelLatencyMs)
                assertEquals(VpnStatus.WAITING_NETWORK, held.vpnStatus(controller.tunnel.state.value))
                assertEquals(TunnelStatus.RUNNING, controller.tunnel.state.value.status)
                delay(1_500)
                assertEquals(1, checks.get())
                link.set("fixture")
                val restored = withTimeout(28_000) { controller.state.first { it.tunnelLatencyMs == 27L } }
                val returned = AppTraffic.bind()
                assertTrue(returned.route is AppTraffic.Route.Through)
                assertEquals((original.route as AppTraffic.Route.Through).access, returned.proxy())
                assertFalse(restored.waitingForNetwork)
                assertEquals(1, launches.get())
                assertEquals(active.id, controller.liveSession.runningProfileId())
                repeat(6) { controller.checkPathNow() }
                withTimeout(12_000) { while (checks.get() < 3 || controller.pathReading.value?.busy == true) delay(50) }
                assertEquals(3, checks.get())
                assertEquals(1, launches.get())
            } finally {
                release.countDown()
                controller.disconnect()
            }
        }
        Unit
    }

    @Test fun aFailedSignInPreservesTheConfirmedLaunchUntilExplicitStop() = runBlocking {
        val directory = Files.createTempDirectory("lernet-sign-in-temporary")
        val store = DesktopStore(directory)
        val seed = DesktopTransfer.merge(StoredState(), androidArchive())
        store.save(
            seed.copy(
                selectedProfileId = seed.profiles.single().id, rules = emptyList(),
                mode = "PROXY", crashGuard = false, autostart = true
            )
        )
        DesktopController(
            store,
            runtime = WindowsRuntime(
                readDiagnostics = { CoreDiagnostics() },
                coreExecutable = { error("Файл временно занят") },
            ),
            checks = WindowsLinkChecks(
                measureTunnel = { _, _, _ -> error("no process") },
                networkSignature = { "fixture" },
                physicalConnected = { true },
            ),
        ).use { controller ->
            val saved = controller.state.value.saved
            val mark = DesktopSessionMarks(directory)
            assertTrue(
                mark.vpnWanted(
                    checkNotNull(WindowsRouteApply.resumeDigest(saved, RunMode.PROXY)),
                    systemTunnel = false
                )
            )
            controller.resumeAtSignIn()
            withTimeout(12_000) { controller.state.first { !it.busy && it.connectionError != null } }
            assertTrue(DesktopSessionMarks(directory).matchesLaunch(saved, elevated = false))
            assertFalse(DesktopSessionMarks(directory).previousSessionCrashed)
            controller.disconnect()
            assertFalse(DesktopSessionMarks(directory).resumeWanted)
        }
    }

    @Test fun resumingTheLastConfirmedFolderMemberCannotSilentlySwitchToTheFirstProxy() = runBlocking {
        val dir = Files.createTempDirectory("lernet-signin-folder")
        val store = DesktopStore(dir)
        val seed = DesktopTransfer.merge(StoredState(), androidArchive())
        val prior = seed.profiles.single()
        val alternative = prior.copy(id = "never", name = "Первый", modeOverride = "FULL_VPN")
        store.save(
            seed.copy(
                profiles = listOf(alternative, prior), selectedProfileId = prior.id, rules = emptyList(),
                selectedFolderId = prior.groupId, mode = "PROXY", crashGuard = false, autostart = true
            )
        )
        val starts = AtomicInteger()
        val process = WindowsBoxProcess(dir, { _, _ ->
            starts.incrementAndGet()
            WindowsSimpleRestorationTest.FakeProcess()
        }, { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0)
        DesktopController(
            store,
            process = process,
            runtime = WindowsRuntime(
                readDiagnostics = { CoreDiagnostics() },
                coreExecutable = { it.resolve("controlled.exe") },
            ),
            checks = WindowsLinkChecks(
                measureTunnel = { _, _, _ -> TunnelHealthResult(latencyMs = 15) },
                networkSignature = { "fixture" },
                physicalConnected = { true },
            ),
        ).use { controller ->
            val saved = controller.state.value.saved
            val marks = DesktopSessionMarks(dir)
            assertTrue(marks.vpnWanted("b".repeat(64)))
            controller.resumeAtSignIn()
            assertEquals(DesktopSessionMarks.RESUME_UNVERIFIED, controller.state.value.resumeWarning)
            assertFalse(controller.state.value.busy)
            assertEquals(0, starts.get())
            val digest = requireNotNull(WindowsRouteApply.resumeDigest(saved, RunMode.PROXY))
            assertTrue(marks.vpnWanted(digest))
            controller.resumeAtSignIn()
            withTimeout(20_000) { while (controller.liveSession.runningProfileId() == null) delay(25) }
            assertEquals(prior.id, controller.liveSession.runningProfileId())
            assertEquals(1, starts.get())
            assertNull(controller.state.value.resumeWarning)
        }
        // Exiting immediately after the launch can precede the diagnostics poll.
        val next = DesktopSessionMarks(dir)
        assertFalse(next.previousSessionCrashed)
        assertTrue(next.matchesLaunch(store.load(), elevated = false))
    }

    private suspend fun verifyStableSessionLabel(controller: DesktopController, active: StoredProfile) {
        val readings = controller.trafficLog.sessionTrail.latest.filterNotNull().filter { it.counters != null }
        val accepted = withTimeout(12_000) { readings.first() }
        assertEquals(active.name, accepted.exitName?.text)
        assertTrue(controller.library.rename(active.id, "После обновления"))
        assertEquals("После обновления", controller.state.value.saved.profiles.single().name)
        val refreshed = withTimeout(12_000) { readings.first { it.timeMs > accepted.timeMs } }
        assertEquals(active.name, refreshed.exitName?.text)
        assertEquals(accepted.counters?.generation, refreshed.counters?.generation)
    }

    private fun diagnosticsResponse(reads: AtomicInteger, entered: CountDownLatch, release: CountDownLatch): CoreDiagnostics {
        val first = reads.incrementAndGet() == 1
        if (first) {
            entered.countDown()
            check(release.await(24, TimeUnit.SECONDS))
        }
        val id = if (first) "expired" else "new"
        return CoreDiagnostics(
            100, 130,
            listOf(
                LiveConnection(
                    id, "$id.example", "", "", "", listOf("proxy"),
                    100, 130, "", "tcp", port = 443
                )
            )
        )
    }
}
