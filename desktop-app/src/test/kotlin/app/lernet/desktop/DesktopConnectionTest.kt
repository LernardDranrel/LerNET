package app.lernet.desktop

import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.net.AppTraffic
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.config.transfer.TransferRule
import app.lernet.engine.RunMode
import app.lernet.engine.boost.BoostExclusion
import app.lernet.engine.boost.BoostFeedState
import app.lernet.engine.boost.BoostIssue
import app.lernet.engine.boost.BoostOutcome
import app.lernet.engine.boost.BoostProbe
import app.lernet.engine.policy.HandshakeBudget
import app.lernet.engine.policy.HandshakeKey
import app.lernet.engine.policy.PathReading
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.QuickSwitch
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.site.SiteAddress
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionCodec
import app.lernet.routing.ConditionKind
import app.lernet.routing.RuleConditions
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** No native process or system routes. Local control tests use a private loopback HTTP listener. */
class DesktopConnectionTest {
    @Test fun windowsBoostOnlyAcceptsStructuredDelayResponsesAndRecognisedCauses() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val response = AtomicReference(503 to """{"message":"certificate verification failed"}""")
        server.createContext("/proxies/exit/delay") { exchange ->
            val (code, message) = response.get()
            val bytes = message.toByteArray()
            val local = exchange.requestHeaders.getFirst("Authorization") == "Bearer fixture" &&
                "url=https%3A%2F%2Fvideo.example%2F" in exchange.requestURI.rawQuery
            exchange.sendResponseHeaders(if (local) code else 403, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val controller = LocalCoreApi(server.address.port, "fixture")
            fun checkExit() = controller.probeBoost("exit", "https://video.example/", 1_500)
            assertEquals(BoostIssue.CERTIFICATE, checkExit()?.issue)
            response.set(503 to """{"message":"timeout.example/private-token"}""")
            assertEquals(BoostOutcome.ERROR, checkExit()?.outcome)
            assertNull(checkExit()?.issue)
            response.set(503 to "invalid")
            assertEquals(BoostOutcome.ERROR, checkExit()?.outcome)
            response.set(504 to "{}")
            assertEquals(BoostOutcome.TIMEOUT, checkExit()?.outcome)
            response.set(200 to """{"delay":18}""")
            assertEquals(BoostProbe.reply(18), checkExit())
            response.set(200 to "{}")
            assertNull(checkExit())
        } finally {
            server.stop(0)
        }
    }

    @Test fun anOldWindowsReserveCannotSwitchAfterTheUserHasTurnedItOffAndBackOn() =
        verifyReserveRevision(ReserveCase.WITHDRAW)

    @Test fun savingAnUnchangedFolderStillAllowsTheCheckedWindowsReserve() =
        verifyReserveRevision(ReserveCase.SAME)

    @Test fun windowsKeepsThePrimaryUntilTheCheckedBackupHasRoomForItsOwnConnection() =
        verifyReserveRevision(ReserveCase.WAIT)

    @Test fun withdrawingASpareDuringItsBudgetWaitKeepsTheOriginalProcessAndChoice() =
        verifyReserveRevision(ReserveCase.CANCEL_WAIT)

    @Test fun aChangedLibraryDuringBackupPreparationCannotStopTheActiveProcess() =
        verifyReserveRevision(ReserveCase.EDIT_DURING_PREPARATION)

    @Test fun aBackupPreparationErrorLeavesThePrimaryAndSourceIntact() =
        verifyReserveRevision(ReserveCase.PREPARATION_ERROR)

    @Test fun liveRepliesInvalidateAnAlreadyVerifiedWindowsReserveDuringTheWait() =
        verifyReserveRevision(ReserveCase.LIVE_REPLY)

    @Test fun changingLinksInvalidatesAnAlreadyVerifiedWindowsReserveDuringTheWait() =
        verifyReserveRevision(ReserveCase.NEW_NETWORK)

    @Test fun stopInvalidatesAnAlreadyVerifiedWindowsReserveDuringTheWait() =
        verifyReserveRevision(ReserveCase.STOP)

    @Test fun aSecondLibraryWriterCannotStopThePrimaryOrLoseItsChangeToAReserve() =
        verifyReserveRevision(ReserveCase.ANOTHER_WRITER)

    @Test fun aManualConnectionTakingTheLastSlotDuringAssemblyCannotStrandThePrimary() =
        verifyReserveRevision(ReserveCase.LATE_SPEND)

    private enum class ReserveCase {
        WITHDRAW,
        SAME,
        WAIT,
        CANCEL_WAIT,
        EDIT_DURING_PREPARATION,
        PREPARATION_ERROR,
        LIVE_REPLY,
        NEW_NETWORK,
        STOP,
        ANOTHER_WRITER,
        LATE_SPEND
    }

    private fun verifyReserveRevision(scenario: ReserveCase) = runBlocking {
        val desk = ReserveDesk(scenario)
        try {
            desk.checkSession()
        } finally {
            desk.close()
        }
        Unit
    }

    private class ReserveDesk(private val scenario: ReserveCase) {
        private val dir = Files.createTempDirectory("lernet-reserve-revision")
        private val store = DesktopStore(dir)
        private val local = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        private val launch = AtomicInteger()
        private val changes = CountDownLatch(1)
        private val proof = CountDownLatch(1)
        private val preparing = CountDownLatch(1)
        private val finishPreparation = CountDownLatch(1)
        private val offset = AtomicLong()
        private val budget = HandshakeBudget()
        private fun elapsed() = System.nanoTime() / 1_000_000L + offset.get()
        private val diagnostics = AtomicReference(CoreDiagnostics())
        private val signature = AtomicReference("fixture")
        private val worker = AtomicReference<Thread>()
        private val delayed = scenario in setOf(
            ReserveCase.WAIT, ReserveCase.CANCEL_WAIT, ReserveCase.LIVE_REPLY, ReserveCase.NEW_NETWORK, ReserveCase.STOP
        )
        private val intercept = scenario in setOf(ReserveCase.EDIT_DURING_PREPARATION, ReserveCase.LATE_SPEND)
        private val profiles = listOf(member("de", 1), member("nl", local.address.port))
        private val endpoint = checkNotNull(HandshakeKey.fromOutboundJson(profiles.last().selectedOutbound?.singBoxJson))

        private fun member(id: String, port: Int) = StoredProfile(
            id, id, "JSON_PASTE",
            listOf(
                StoredOutbound(
                    id, "proxy", "socks",
                    """{"type":"socks","tag":"proxy","server":"127.0.0.1","server_port":$port,"version":"5"}"""
                )
            ),
            id, groupId = "base"
        )

        private fun configure() {
            local.createContext("/") { exchange ->
                exchange.sendResponseHeaders(503, -1)
                exchange.close()
            }
            local.start()
            if (delayed || scenario == ReserveCase.LATE_SPEND) budget.record(endpoint, elapsed() - 24_000L)
            if (delayed) budget.record(endpoint, elapsed() - 1_000L)
            store.save(
                StoredState(
                    profiles = profiles, groups = listOf(StoredGroup("base", "База", autoSwap = true)),
                    mode = "PROXY", selectedProfileId = "de", selectedFolderId = "base", crashGuard = false
                )
            )
        }

        private fun controller(): DesktopController {
            val process = WindowsBoxProcess(
                dir, { _, _ ->
                    launch.incrementAndGet()
                    WindowsSimpleRestorationTest.FakeProcess()
                }, { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0
            )
            return DesktopController(
                store, process = process, coreApi = LocalCoreApi(local.address.port, "fixture"),
                readDiagnostics = diagnostics::get, handshakeBudget = budget, elapsedMs = ::elapsed,
                coreExecutable = {
                    if (launch.get() == 1) {
                        if (scenario == ReserveCase.PREPARATION_ERROR) error("test-only preparation interruption")
                        if (intercept) {
                            preparing.countDown()
                            check(finishPreparation.await(12, TimeUnit.SECONDS))
                        }
                    }
                    it.resolve("controlled.exe")
                },
                networkSignature = signature::get, physicalConnected = { true },
                probeScheduleFactory = { TunnelProbeSchedule(firstMs = { 0L }, confirmMs = { 1_000L }) },
                measureTunnel = { _, _, _ ->
                    if (launch.get() == 1) TunnelHealthResult(error = "timeout") else TunnelHealthResult(latencyMs = 18)
                },
                diagnosticCheck = { candidate, _ ->
                    check(candidate.id == "nl")
                    worker.set(Thread.currentThread())
                    proof.countDown()
                    check(changes.await(12, TimeUnit.SECONDS))
                    OutboundProbeResult(latencyMs = 32)
                },
            )
        }

        suspend fun checkSession() {
            configure()
            controller().use { owner ->
                try {
                    owner.connect()
                    assertTrue("No spare was checked", proof.await(24, TimeUnit.SECONDS))
                    val initial = owner.state.value.saved
                    if (scenario == ReserveCase.WITHDRAW) assertTrue(owner.setGroupSwap("base", false))
                    assertTrue(owner.setGroupSwap("base", true))
                    assertEquals(initial, owner.state.value.saved)
                    if (scenario == ReserveCase.ANOTHER_WRITER) {
                        val other = DesktopStore(dir)
                        other.save(other.load().copy(quickAttempts = 17))
                    }
                    changes.countDown()
                    if (intercept) duringAssembly(owner)
                    if (delayed || scenario == ReserveCase.LATE_SPEND) duringWait(owner)
                    val thread = checkNotNull(worker.get())
                    thread.join(12_000)
                    assertFalse("Failover did not complete", thread.isAlive)
                    when (scenario) {
                        ReserveCase.SAME, ReserveCase.WAIT, ReserveCase.LATE_SPEND -> switched(owner)
                        ReserveCase.STOP -> {
                            withTimeout(12_000) { owner.tunnel.state.first { it.status == TunnelStatus.STOPPED } }
                            assertEquals("de", DesktopStore(dir).load().selectedProfileId)
                            assertEquals(1, launch.get())
                        }
                        else -> retained(owner)
                    }
                } finally {
                    changes.countDown()
                    finishPreparation.countDown()
                    owner.disconnect()
                    assertNull(owner.state.value.replacement)
                }
            }
        }

        private fun duringAssembly(owner: DesktopController) {
            assertTrue(preparing.await(12, TimeUnit.SECONDS))
            primary(owner)
            if (scenario == ReserveCase.LATE_SPEND) {
                assertTrue(budget.tryTake(endpoint, elapsed()))
            } else {
                assertTrue(owner.setGroupSwap("base", false))
            }
            finishPreparation.countDown()
        }

        private suspend fun duringWait(owner: DesktopController) {
            withTimeout(12_000) {
                owner.state.first { it.saved.selectedProfileId != "de" || it.healthMessage.contains("Резерв проверен") }
            }
            primary(owner)
            assertTrue(budget.waitMs(endpoint, elapsed()) > 0L)
            val ui = owner.state.value
            assertEquals(VpnStatus.RESERVE_WAIT, ui.vpnStatus(owner.tunnel.state.value))
            assertEquals(VpnStatus.WAITING_NETWORK, ui.copy(waitingForNetwork = true).vpnStatus(owner.tunnel.state.value))
            assertTrue(checkNotNull(ui.reserveNotBeforeMs) > elapsed())
            when (scenario) {
                ReserveCase.CANCEL_WAIT -> assertTrue(owner.setGroupSwap("base", false))
                ReserveCase.NEW_NETWORK -> signature.set("fixture-replaced")
                ReserveCase.STOP -> owner.disconnect()
                ReserveCase.LIVE_REPLY -> {
                    val flow = LiveConnection(
                        "id", "example.test", "", "", "", listOf("proxy"),
                        100, 130, "", "tcp", port = 443, inbound = "mixed-in"
                    )
                    diagnostics.set(CoreDiagnostics(100, 130, listOf(flow)))
                    withTimeout(10_000) { owner.state.first { it.reachability == TunnelReachability.VERIFIED } }
                }
                else -> Unit
            }
            offset.addAndGet(39_000L)
        }

        private fun primary(owner: DesktopController) {
            assertNull(owner.state.value.replacement)
            assertEquals("de", owner.state.value.saved.selectedProfileId)
            assertEquals("de", DesktopStore(dir).load().selectedProfileId)
            assertEquals(1, launch.get())
            assertEquals(TunnelStatus.RUNNING, owner.tunnel.state.value.status)
        }

        private fun retained(owner: DesktopController) {
            primary(owner)
            assertFalse(owner.folderReadings().resting.contains("nl"))
            assertNull(owner.state.value.tried)
            val ui = owner.state.value
            assertNull(ui.reserveNotBeforeMs)
            when (scenario) {
                ReserveCase.WITHDRAW -> {
                    assertFalse(ui.probes.containsKey("nl"))
                    assertFalse(owner.folderReadings().paths.containsKey("nl"))
                    assertTrue(ui.healthMessage.contains("Настройки папки"))
                }
                ReserveCase.CANCEL_WAIT, ReserveCase.EDIT_DURING_PREPARATION ->
                    assertTrue(ui.healthMessage.contains("Настройки папки"))
                ReserveCase.PREPARATION_ERROR -> assertTrue(ui.healthMessage.contains("Не удалось подготовить резерв"))
                ReserveCase.ANOTHER_WRITER -> {
                    assertTrue(ui.healthMessage.contains("Не удалось сохранить"))
                    assertEquals(17, DesktopStore(dir).load().quickAttempts)
                }
                ReserveCase.LIVE_REPLY -> assertEquals(TunnelReachability.VERIFIED, ui.reachability)
                else -> Unit
            }
        }

        private suspend fun switched(owner: DesktopController) {
            withTimeout(14_000) {
                owner.state.first { it.saved.selectedProfileId == "nl" }
                owner.tunnel.state.first { it.status == TunnelStatus.RUNNING && launch.get() == 2 }
            }
            assertEquals("nl", DesktopStore(dir).load().selectedProfileId)
            assertTrue(owner.folderReadings().paths.containsKey("nl"))
            assertEquals(2, launch.get())
            assertNull(owner.state.value.reserveNotBeforeMs)
            if (delayed || scenario == ReserveCase.LATE_SPEND) assertEquals(3, budget.used(endpoint, elapsed()))
            val shown = checkNotNull(owner.state.value.replacement)
            assertEquals("nl", shown.profileId)
            assertEquals("de", shown.fromName)
            assertEquals("nl", shown.toName)
            assertEquals("База", shown.groupName)
            assertFalse(shown.toString().contains("База"))
            if (scenario == ReserveCase.SAME) verifyNotice(owner, shown)
        }

        private suspend fun verifyNotice(owner: DesktopController, shown: DesktopReplacement) {
            withTimeout(12_000) { owner.state.first { it.reachability == TunnelReachability.VERIFIED } }
            assertTrue(owner.rename("nl", "Изменено в библиотеке"))
            assertTrue(owner.renameGroup("base", "Новая папка"))
            owner.dismissReplacement(DesktopReplacement("nl", "de", "nl", "База"))
            assertTrue(owner.state.value.replacement === shown)
            assertEquals("nl", shown.toName)
            assertEquals("База", shown.groupName)
            owner.dismissReplacement(shown)
            assertNull(owner.state.value.replacement)
            assertEquals("nl", owner.runningProfileId())
            assertEquals(TunnelStatus.RUNNING, owner.tunnel.state.value.status)
            assertEquals(2, launch.get())
        }

        fun close() {
            local.stop(0)
        }
    }

    @Test fun aSlowNodeComparisonAfterTwoMissesCannotUndoRestoredTraffic() = runBlocking {
        val dir = Files.createTempDirectory("lernet-probe-confirmation")
        val store = DesktopStore(dir)
        val state = DesktopTransfer.merge(StoredState(), androidArchive())
        val active = state.profiles.single()
        store.save(state.copy(selectedProfileId = active.id, rules = emptyList(), mode = "PROXY", crashGuard = false))
        val frame = AtomicReference(CoreDiagnostics())
        val launches = AtomicInteger()
        val checks = AtomicInteger()
        val process = WindowsBoxProcess(dir, { _, _ ->
            launches.incrementAndGet()
            WindowsSimpleRestorationTest.FakeProcess()
        }, { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val secret = UUID.randomUUID().toString()
        server.createContext("/proxies/proxy/delay") { exchange ->
            calls.incrementAndGet()
            val allowed = exchange.requestHeaders.getFirst("Authorization") == "Bearer $secret"
            entered.countDown()
            release.await(14, TimeUnit.SECONDS)
            val body = """{"delay":51}""".toByteArray()
            exchange.sendResponseHeaders(if (allowed) 200 else 403, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            DesktopController(
                store, process = process, coreApi = LocalCoreApi(server.address.port, secret),
                readDiagnostics = frame::get, coreExecutable = { it.resolve("controlled.exe") },
                networkSignature = { "fixture" }, physicalConnected = { true },
                probeScheduleFactory = { TunnelProbeSchedule(firstMs = { 0L }, confirmMs = { 1_000L }) },
                measureTunnel = { _, _, _ ->
                    checks.incrementAndGet()
                    TunnelHealthResult(error = "target")
                }
            ).use { controller ->
                try {
                    controller.connect()
                    check(entered.await(20, TimeUnit.SECONDS))
                    assertEquals(2, checks.get())
                    assertEquals(1, calls.get())
                    assertEquals(TunnelReachability.NO_REPLY, controller.state.value.reachability)
                    frame.set(
                        CoreDiagnostics(
                            200, 320,
                            listOf(
                                LiveConnection(
                                    "new", "paper.example", "", "", "",
                                    listOf("proxy"), 200, 320, "", "tcp", port = 443, inbound = "mixed-in"
                                )
                            )
                        )
                    )
                    val verified = TunnelReachability.VERIFIED
                    withTimeout(8_000) { controller.state.first { it.reachability == verified } }
                    release.countDown()
                    delay(3_300)
                    assertEquals(verified, controller.state.value.reachability)
                    assertNull(controller.state.value.hold)
                    assertEquals(1, launches.get())
                    assertEquals(1, calls.get())
                } finally {
                    release.countDown()
                    controller.disconnect()
                }
            }
        } finally {
            server.stop(0)
        }
        Unit
    }

    @Test fun slowHttpsDoesNotFreezeDiagnosticsOrMakeAMissStrongerThanLiveReplies() = runBlocking {
        val dir = Files.createTempDirectory("lernet-probe-overlap")
        val store = DesktopStore(dir)
        val state = DesktopTransfer.merge(StoredState(), androidArchive())
        val active = state.profiles.single()
        store.save(state.copy(selectedProfileId = active.id, rules = emptyList(), mode = "PROXY", crashGuard = false))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val frame = AtomicReference(CoreDiagnostics())
        val launches = AtomicInteger()
        val checks = AtomicInteger()
        val process = WindowsBoxProcess(dir, { _, _ ->
            launches.incrementAndGet()
            WindowsSimpleRestorationTest.FakeProcess()
        }, { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0)
        DesktopController(
            store, process = process, readDiagnostics = frame::get, coreExecutable = { it.resolve("controlled.exe") },
            networkSignature = { "fixture" }, physicalConnected = { true }, measureTunnel = { _, _, _ ->
                checks.incrementAndGet()
                entered.countDown()
                check(release.await(30, TimeUnit.SECONDS))
                TunnelHealthResult(error = "Test endpoint unavailable")
            }
        ).use { controller ->
            try {
                controller.connect()
                check(entered.await(22, TimeUnit.SECONDS))
                val flow = LiveConnection(
                    "id", "example.test", "", "", "", listOf("proxy"),
                    100, 130, "", "tcp", port = 443, inbound = "mixed-in"
                )
                frame.set(CoreDiagnostics(100, 130, listOf(flow)))
                withTimeout(8_000) {
                    controller.connectionHistory.first { it.any { row -> row.primaryViaVpn && row.download == 130L } }
                    controller.state.first { it.reachability == TunnelReachability.VERIFIED }
                }
                repeat(6) { controller.checkPathNow() }
                release.countDown()
                val measurement = withTimeout(8_000) {
                    controller.pathReading.filterIsInstance<PathReading.Result>().first()
                }
                assertNull(measurement.latencyMs)
                assertNull(controller.state.value.tunnelLatencyMs)
                assertEquals(VpnStatus.ONLINE, controller.state.value.vpnStatus(controller.tunnel.state.value))
                assertEquals(1, checks.get())
                assertEquals(1, launches.get())
            } finally {
                release.countDown()
                controller.disconnect()
            }
        }
        Unit
    }

    @Test fun aRestoredPollAndPrivateControlBytesCannotClearARealPathWarning() = runBlocking {
        val dir = Files.createTempDirectory("lernet-probe-baseline")
        val store = DesktopStore(dir)
        val state = DesktopTransfer.merge(StoredState(), androidArchive())
        val active = state.profiles.single()
        store.save(state.copy(selectedProfileId = active.id, rules = emptyList(), mode = "PROXY", crashGuard = false))
        val frame = AtomicReference(CoreDiagnostics())
        val process = WindowsBoxProcess(
            dir, { _, _ -> WindowsSimpleRestorationTest.FakeProcess() },
            { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0
        )
        DesktopController(
            store, process = process, readDiagnostics = frame::get, coreExecutable = { it.resolve("controlled.exe") },
            networkSignature = { "fixture" }, physicalConnected = { true }, measureTunnel = { _, _, _ ->
                TunnelHealthResult(error = "fixture path conflict", routeConflict = true)
            }
        ).use { controller ->
            try {
                controller.connect()
                val miss = TunnelReachability.NO_REPLY
                withTimeout(22_000) { controller.state.first { it.reachability == miss } }
                frame.set(CoreDiagnostics(error = "interrupted"))
                withTimeout(8_000) { controller.diagnostics.first { it.error.isNotBlank() } }
                val flow = LiveConnection(
                    "old", "example.test", "", "", "", listOf("proxy"),
                    100, 130, "", "tcp", port = 443, inbound = "mixed-in"
                )
                frame.set(CoreDiagnostics(100, 130, listOf(flow)))
                withTimeout(8_000) { controller.diagnostics.first { it.downloadTotal == 130L } }
                val internal = flow.copy(id = "own", inbound = "mixed/app-in")
                frame.set(CoreDiagnostics(200, 260, listOf(flow, internal)))
                withTimeout(8_000) { controller.diagnostics.first { it.downloadTotal == 260L } }
                assertFalse(controller.diagnostics.value.connections.last().primaryViaVpn)
                assertEquals(miss, controller.state.value.reachability)
                frame.set(CoreDiagnostics(300, 390, listOf(flow.copy(download = 260), internal)))
                withTimeout(8_000) {
                    controller.state.first { it.reachability == TunnelReachability.VERIFIED }
                }
                assertEquals(TunnelStatus.RUNNING, controller.tunnel.state.value.status)
            } finally {
                controller.disconnect()
            }
        }
        Unit
    }

    @Test fun realLocalPollRestoresBoostAfterMalformedOrMissingSnapshotsWithoutRestart() = runBlocking {
        val dir = Files.createTempDirectory("lernet-proxy-polls")
        val store = DesktopStore(dir)
        fun member(id: String, port: Int) = StoredProfile(
            id, "Площадка", "JSON_PASTE",
            listOf(
                StoredOutbound(
                    id, "proxy", "socks",
                    """{"type":"socks","tag":"proxy","server":"127.0.0.1","server_port":$port,"version":"5"}"""
                )
            ),
            id, groupId = "base"
        )
        store.save(
            StoredState(
                profiles = listOf(member("de", 39001), member("nl", 39002)),
                groups = listOf(
                    StoredGroup(
                        "base", "База",
                        connection = FolderConnection(
                            boost = FolderBoost(enabled = true)
                        )
                    )
                ),
                mode = "PROXY", selectedProfileId = "de", selectedFolderId = "base", crashGuard = false
            )
        )
        val launches = AtomicInteger()
        val forbidden = AtomicInteger()
        val process = WindowsBoxProcess(dir, { _, _ ->
            launches.incrementAndGet()
            WindowsSimpleRestorationTest.FakeProcess()
        }, { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val result = AtomicReference("""{"uploadTotal":0,"downloadTotal":0,"connections":[]}""")
        val secret = UUID.randomUUID().toString()
        server.createContext("/") { exchange ->
            val allowed = exchange.requestMethod == "GET" &&
                exchange.requestURI.path == "/connections" &&
                exchange.requestHeaders.getFirst("Authorization") == "Bearer $secret"
            if (!allowed) forbidden.incrementAndGet()
            val body = result.get().toByteArray()
            exchange.sendResponseHeaders(if (allowed) 200 else 403, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val api = LocalCoreApi(server.address.port, secret)
            for (bad in listOf(
                "{}", """{"uploadTotal":0,"downloadTotal":0,"connections":{}}""",
                """{"uploadTotal":-1,"downloadTotal":0,"connections":[]}""",
                """{"uploadTotal":1,"downloadTotal":1,"connections":[{}]}"""
            )) {
                result.set(bad)
                assertTrue(runCatching { api.poll() }.isFailure)
            }
            result.set(
                """{"uploadTotal":1,"downloadTotal":1,"connections":[{
                "id":"ip","upload":1,"download":1,
                "metadata":{"destinationIP":"2001:db8::7","destinationPort":8443,"host":"radio.example"}
            }]}"""
            )
            val actual = api.poll().connections.single()
            assertEquals("[2001:db8::7]:8443", actual.destination)
            assertEquals("radio.example", actual.siteObservation()?.address?.host)
            assertEquals(8443, actual.port)
            assertEquals(
                SiteAddress.parse("2001:db8::7"),
                actual.copy(host = "").siteObservation()?.address
            )
            val bare = actual.copy(host = "", destination = "2001:db8::8443").siteObservation()
            assertEquals(SiteAddress.parse("2001:db8::8443"), bare?.address)
            assertEquals(8443, bare?.port)
            assertEquals(8443, actual.copy(host = "", port = 0).siteObservation()?.port)
            result.set("""{"uploadTotal":0,"downloadTotal":0,"connections":null}""")
            assertEquals(CoreDiagnostics(), api.poll())
            DesktopController(
                store, process = process, coreApi = api, coreExecutable = { it.resolve("controlled.exe") },
                networkSignature = { "fixture" }, physicalConnected = { true },
                measureTunnel = { _, _, _ -> TunnelHealthResult(latencyMs = 10) }
            ).use { controller ->
                val runtime = controller.boostRuntime
                suspend fun awaitState(state: BoostFeedState, count: Long) = withTimeout(24_000) {
                    runtime.activity.first { it.coverage?.feed == state && it.traffic?.evaluated == count }
                }
                try {
                    controller.connect()
                    val live = BoostFeedState.LIVE
                    val restoring = BoostFeedState.RESTORING
                    awaitState(live, 0)
                    val captions = checkNotNull(controller.siteExitNames())
                    assertEquals("Площадка · №1", captions.mainName)
                    assertEquals(setOf("Площадка · №1", "Площадка · №2"), captions.boostByTag.values.toSet())
                    val at = Instant.now().toString()
                    fun frame(n: Int): String {
                        val entries = (1..n).joinToString(",") {
                            """{"id":"id-$it","start":"$at","upload":21,"download":80,"chains":["proxy"],""" +
                                """"metadata":{"host":"healthy.example","destinationPort":"443",""" +
                                """"network":"tcp","type":"mixed/mixed-in"}}"""
                        }
                        return """{"uploadTotal":${21 * n},"downloadTotal":${80 * n},"connections":[$entries]}"""
                    }
                    result.set(frame(120))
                    assertEquals(120L, awaitState(live, 120).traffic!!.replied)
                    result.set("""{"uploadTotal":0,"downloadTotal":0}""")
                    assertEquals(120L, awaitState(restoring, 120).traffic!!.replied)
                    assertTrue(controller.diagnostics.value.error.isNotEmpty())
                    assertEquals(120, controller.connectionHistory.value.size)
                    assertTrue(controller.connectionHistory.value.all { it.observedExit == "Площадка · №1" })
                    assertTrue(controller.connectionHistory.value.all { it.observationEnded && !it.active && !journalSilent(it) })
                    result.set(frame(121))
                    val next = awaitState(live, 121)
                    assertTrue(next.coverage!!.interrupted)
                    assertEquals(121L, next.traffic!!.replied)
                    assertEquals(121, controller.connectionHistory.value.count { it.active })
                    val reserve = captions.boostByTag.entries.single { it.value == "Площадка · №2" }.key
                    val marker = Instant.now().toString()
                    result.set(
                        """{
                        "uploadTotal":21,"downloadTotal":80,"connections":[
                         {"id":"direct","start":"$marker","upload":10,"download":30,"chains":["direct","$reserve"],
                          "metadata":{"host":"local.example","destinationPort":"443","network":"tcp","type":"mixed/mixed-in"}},
                         {"id":"vpn","start":"$marker","upload":11,"download":50,"chains":["$reserve"],
                          "metadata":{"host":"back.example","destinationPort":"443","network":"tcp","type":"mixed/mixed-in"}}
                        ]
                    }"""
                    )
                    val paths = withTimeout(12_000) {
                        controller.connectionHistory.first { connections -> connections.any { it.host == "local.example" } }
                    }
                    assertEquals("Площадка · №2", paths.single { it.host == "back.example" }.observedExit)
                    assertEquals(null, paths.single { it.host == "local.example" }.observedExit)
                    result.set(
                        """{
                        "uploadTotal":21,"downloadTotal":80,"connections":[
                            {"id":"outside-1","start":"$marker","upload":10,"download":30,"chains":["proxy"],
                             "metadata":{"host":"excluded.example","destinationPort":"443","network":"udp","type":"mixed/mixed-in"}},
                            {"id":"outside-2","start":"$marker","upload":11,"download":50,"chains":["proxy","selector"],
                             "metadata":{"host":"excluded.example","destinationPort":"443","network":"tcp","type":"mixed/mixed-in"}}
                        ]
                    }"""
                    )
                    val observed = withTimeout(12_000) {
                        runtime.activity.first { it.coverage?.exclusions?.size == 2 }
                    }
                    assertEquals(
                        setOf(
                            BoostExclusion.UDP_443,
                            BoostExclusion.UNKNOWN_EXIT
                        ),
                        observed.coverage!!.exclusions
                    )
                    assertEquals(121L, observed.traffic!!.evaluated)
                    assertTrue(controller.diagnostics.value.error.isEmpty())
                    assertEquals(1, launches.get())
                    assertEquals(0, forbidden.get())
                    assertTrue(runtime.journal.observations.value.isEmpty())
                    assertEquals(TunnelStatus.RUNNING, controller.tunnel.state.value.status)
                } finally {
                    controller.disconnect()
                }
            }
        } finally {
            server.stop(0)
        }
        Unit
    }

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
        val process = WindowsBoxProcess(
            dir, { _, _ -> WindowsSimpleRestorationTest.FakeProcess() },
            { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0
        )
        DesktopController(
            store, process = process, readDiagnostics = frame::get,
            coreExecutable = { it.resolve("controlled.exe") }, networkSignature = { "fixture" },
            physicalConnected = { true }, measureTunnel = { _, _, _ -> TunnelHealthResult(latencyMs = 15) }
        ).use { controller ->
            try {
                controller.connect()
                val history = controller.connectionHistory
                withTimeout(20_000) { history.first { it.size == 3 } }
                frame.set(CoreDiagnostics(200, 320, listOf(row("stays"), row("later"))))
                val snapshot = withTimeout(12_000) { history.first { list -> list.count { !it.active } == 2 } }
                val accepted = snapshot.filter { it.host != "hidden.example" }.toSet()
                frame.set(CoreDiagnostics(300, 450, listOf(row("stays"))))
                withTimeout(12_000) { history.first { list -> list.count { !it.active } == 3 } }
                controller.clearRequestHistory(accepted)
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
        val state = DesktopTransfer.merge(StoredState(), androidArchive())
        store.save(state.copy(selectedProfileId = state.profiles.single().id, rules = emptyList(), mode = "PROXY", crashGuard = false))
        val stop = CountDownLatch(1)
        val notices = StandardTestDispatcher()
        val process = WindowsBoxProcess(
            dir, { _, _ -> WindowsSimpleRestorationTest.FakeProcess(allowStop = stop) },
            { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0
        )
        DesktopController(
            store, process = process, readDiagnostics = { CoreDiagnostics() }, stopDispatcher = notices,
            coreExecutable = { it.resolve("controlled.exe") }, networkSignature = { "fixture" },
            physicalConnected = { true }, measureTunnel = { _, _, _ -> TunnelHealthResult(latencyMs = 15) }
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
        val state = DesktopTransfer.merge(StoredState(), androidArchive())
        val active = state.profiles.single()
        store.save(state.copy(selectedProfileId = active.id, rules = emptyList(), mode = "PROXY", crashGuard = false))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reads = AtomicInteger()
        val process = WindowsBoxProcess(
            dir, { _, _ -> WindowsSimpleRestorationTest.FakeProcess() },
            { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0
        )
        DesktopController(
            store, process = process, readDiagnostics = {
                val first = reads.incrementAndGet() == 1
                if (first) {
                    entered.countDown()
                    check(release.await(24, TimeUnit.SECONDS))
                }
                val id = if (first) "expired" else "new"
                CoreDiagnostics(
                    100, 130,
                    listOf(
                        LiveConnection(
                            id, "$id.example", "", "", "", listOf("proxy"),
                            100, 130, "", "tcp", port = 443
                        )
                    )
                )
            }, coreExecutable = { it.resolve("controlled.exe") }, networkSignature = { "fixture" },
            physicalConnected = { true }, measureTunnel = { _, _, _ -> TunnelHealthResult(latencyMs = 15) }
        ).use { controller ->
            try {
                controller.connect()
                check(entered.await(22, TimeUnit.SECONDS))
                controller.disconnect()
                withTimeout(12_000) { controller.tunnel.state.first { it.status == TunnelStatus.STOPPED } }
                controller.connect()
                withTimeout(12_000) { controller.tunnel.state.first { it.status == TunnelStatus.RUNNING } }
                release.countDown()
                val history = withTimeout(15_000) { controller.connectionHistory.first { rows -> rows.any { it.host == "new.example" } } }
                assertEquals(listOf("new.example"), history.map { it.host })
                assertTrue(DesktopSessionMarks(dir).matchesLaunch(controller.state.value.saved, elevated = false))
                val readings = controller.sessionTrail.latest.filterNotNull().filter { it.counters != null }
                val accepted = withTimeout(12_000) { readings.first() }
                assertEquals(active.name, accepted.exitName?.text)
                assertTrue(controller.rename(active.id, "После обновления"))
                assertEquals("После обновления", controller.state.value.saved.profiles.single().name)
                val refreshed = withTimeout(12_000) { readings.first { it.timeMs > accepted.timeMs } }
                assertEquals(active.name, refreshed.exitName?.text)
                assertEquals(accepted.counters?.generation, refreshed.counters?.generation)
                controller.disconnect()
                val stopping = controller.sessionTrail.latest.value?.status
                assertTrue(
                    "Unexpected history immediately after Stop: $stopping",
                    stopping == VpnStatus.STOPPING || stopping == VpnStatus.OFF
                )
                assertNull(controller.sessionTrail.latest.value?.counters)
                assertFalse(DesktopSessionMarks(dir).resumeWanted)
                val archived = withTimeout(12_000) { controller.connectionHistory.first { list -> list.none { it.active } } }
                assertTrue(archived.single().observationEnded)
                assertTrue(!journalSilent(archived.single()))
                controller.clearRequestHistory()
                withTimeout(12_000) { controller.connectionHistory.first { it.isEmpty() } }
                assertTrue(controller.diagnostics.value.connections.isEmpty())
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
        val state = DesktopTransfer.merge(StoredState(), androidArchive())
        val active = state.profiles.single()
        store.save(state.copy(selectedProfileId = active.id, rules = emptyList(), mode = "PROXY", crashGuard = false))
        val link = AtomicReference("fixture")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val checks = AtomicInteger()
        val launches = AtomicInteger()
        val process = WindowsBoxProcess(dir, { _, _ ->
            launches.incrementAndGet()
            WindowsSimpleRestorationTest.FakeProcess()
        }, { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0)
        DesktopController(
            store, process = process, readDiagnostics = { CoreDiagnostics() },
            coreExecutable = { it.resolve("controlled.exe") }, networkSignature = link::get,
            physicalConnected = { link.get().isNotEmpty() }, measureTunnel = { _, _, _ ->
                if (checks.incrementAndGet() == 1) {
                    entered.countDown()
                    check(release.await(24, TimeUnit.SECONDS))
                    TunnelHealthResult(latencyMs = 999)
                } else {
                    TunnelHealthResult(latencyMs = 27)
                }
            }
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
                assertEquals(active.id, controller.runningProfileId())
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

    @Test fun quickSelectionUsesThePersistedFolderPolicyAndRejectsRemovedSources() = runBlocking {
        val store = DesktopStore(Files.createTempDirectory("lernet-quick-sources"))
        val imported = DesktopTransfer.merge(StoredState(), androidArchive())
        val member = imported.profiles.single()
        val folder = imported.groups.single()
        store.save(imported.copy(selectedProfileId = member.id, selectedFolderId = null, mode = "PROXY"))
        DesktopController(store).use { controller ->
            assertEquals(QuickResult.Current, controller.quickSelect(member.id, false))
            assertEquals(QuickResult.Selected, controller.quickSelect(folder.id, true))
            assertEquals(folder.id, store.load().selectedFolderId)
            assertEquals(QuickResult.Current, controller.quickSelect(folder.id, true))
            assertTrue(controller.quickSelect("removed", false) is QuickResult.Refused)
            assertEquals(folder.id, store.load().selectedFolderId)
            assertEquals(TunnelStatus.STOPPED, controller.tunnel.state.value.status)
        }
    }

    @Test fun pickerAwaitsItsOwnHealthAndIgnoresACompletedProbeFromTheFormerProcess() = runBlocking {
        val dir = Files.createTempDirectory("lernet-quick-health")
        val store = DesktopStore(dir)
        val state = DesktopTransfer.merge(StoredState(), androidArchive())
        val primary = state.profiles.single()
        val reserve = primary.copy(id = "reserve", name = "Резерв")
        store.save(
            state.copy(
                profiles = listOf(primary, reserve), rules = emptyList(),
                selectedProfileId = primary.id, mode = "PROXY", crashGuard = false
            )
        )
        val oldCheck = CountDownLatch(1)
        val returnOld = CountDownLatch(1)
        val targetCheck = CountDownLatch(1)
        val returnTarget = CountDownLatch(1)
        val checked = AtomicInteger()
        val launches = AtomicInteger()
        val process = WindowsBoxProcess(dir, { _, _ ->
            launches.incrementAndGet()
            WindowsSimpleRestorationTest.FakeProcess()
        }, { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0)
        DesktopController(
            store, process = process, readDiagnostics = { CoreDiagnostics() },
            coreExecutable = { it.resolve("controlled.exe") }, measureTunnel = { _, _, _ ->
                if (checked.incrementAndGet() == 1) {
                    oldCheck.countDown()
                    check(returnOld.await(25, TimeUnit.SECONDS))
                    TunnelHealthResult(error = "obsolete route", routeConflict = true)
                } else {
                    targetCheck.countDown()
                    check(returnTarget.await(25, TimeUnit.SECONDS))
                    TunnelHealthResult(latencyMs = 21)
                }
            }
        ).use { controller ->
            val picker = QuickSwitch(this)
            val outcomes = mutableListOf<QuickResult>()
            val observer = picker.feedback.mapNotNull { it?.result }.onEach(outcomes::add).launchIn(this)
            try {
                controller.connect()
                check(oldCheck.await(20, TimeUnit.SECONDS))
                picker.pick("Резерв") { controller.quickSelect(reserve.id, false) }
                picker.pick("Резерв") { error("duplicate command") }
                withTimeout(12_000) { while (controller.runningProfileId() != reserve.id) delay(15) }
                returnOld.countDown()
                check(withContext(Dispatchers.IO) { targetCheck.await(20, TimeUnit.SECONDS) })
                assertTrue(picker.feedback.value!!.pending)
                returnTarget.countDown()
                withTimeout(8_000) { picker.feedback.first { it?.result == QuickResult.Connected } }
                yield()
                assertEquals(listOf(QuickResult.Connected), outcomes)
                assertEquals(2, launches.get())
                assertEquals(reserve.id, controller.runningProfileId())
                assertEquals(QuickResult.Current, controller.quickSelect(reserve.id, false))
            } finally {
                returnOld.countDown()
                returnTarget.countDown()
                controller.disconnect()
                observer.cancel()
            }
        }
        Unit
    }

    @Test fun stopDuringPreparationAndRefusalFromSelectedProcessReachThePicker() = runBlocking {
        val dir = Files.createTempDirectory("lernet-quick-stop")
        val store = DesktopStore(dir)
        val saved = DesktopTransfer.merge(StoredState(), androidArchive())
        val main = saved.profiles.single()
        val target = main.copy(id = "reserve")
        val vpn = main.copy(id = "admin", modeOverride = "FULL_VPN")
        store.save(
            saved.copy(
                profiles = listOf(main, target, vpn), selectedProfileId = main.id, rules = emptyList(),
                mode = "PROXY", crashGuard = false
            )
        )
        val atPreparation = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val count = AtomicInteger()
        val starts = AtomicInteger()
        val process = WindowsBoxProcess(dir, { _, _ ->
            val n = starts.incrementAndGet()
            WindowsSimpleRestorationTest.FakeProcess().also { if (n == 3) it.exit() }
        }, { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0)
        DesktopController(store, process = process, coreExecutable = {
            if (count.incrementAndGet() == 2) {
                atPreparation.countDown()
                check(resume.await(15, TimeUnit.SECONDS))
            }
            it.resolve("controlled.exe")
        }, readDiagnostics = { CoreDiagnostics() }, measureTunnel = { _, _, _ -> TunnelHealthResult(latencyMs = 10) }).use { controller ->
            suspend fun launched() = withTimeout(8_000) {
                while (controller.runningProfileId() == null || controller.state.value.busy) delay(15)
            }
            try {
                controller.connect()
                launched()
                val elevation = WindowsElevation.overrideForTests
                try {
                    WindowsElevation.overrideForTests = false
                    val refused = controller.quickSelect(vpn.id, false) as QuickResult.Refused
                    assertTrue(refused.reason.contains("права администратора"))
                    assertEquals(main.id, controller.runningProfileId())
                    assertEquals(main.id, store.load().selectedProfileId)
                    assertEquals(1, count.get())
                } finally {
                    WindowsElevation.overrideForTests = elevation
                }
                val choice = async(Dispatchers.Default) { controller.quickSelect(target.id, false) }
                check(atPreparation.await(8, TimeUnit.SECONDS))
                controller.disconnect()
                assertEquals(QuickResult.Refused("Сеанс остановлен."), withTimeout(2_000) { choice.await() })
                assertTrue(controller.state.value.busy)
                assertEquals(VpnStatus.STOPPING, controller.state.value.vpnStatus(process.state.value))
                resume.countDown()
                withTimeout(8_000) { while (controller.state.value.busy) delay(15) }
                assertEquals(VpnStatus.OFF, controller.state.value.vpnStatus(process.state.value))
                assertEquals(1, starts.get())
                controller.connect()
                launched()
                val result = withTimeout(8_000) { controller.quickSelect(main.id, false) }
                assertTrue(result.toString(), (result as QuickResult.Refused).reason.contains("Ядро завершило работу"))
                assertEquals(3, starts.get())
            } finally {
                resume.countDown()
                controller.disconnect()
            }
        }
    }

    @Test fun copyingProfileNeverPromotesDisconnectedRulesToRoot() {
        val store = DesktopStore(Files.createTempDirectory("lernet-copy-orphans"))
        val imported = DesktopTransfer.merge(StoredState(), androidArchive())
        val profile = imported.profiles.single()
        val loose = imported.rules.single().copy(profileId = profile.id, parentId = "orphan")
        val child = loose.copy(id = "child", parentId = loose.id)
        store.save(imported.copy(rules = listOf(loose, child)))
        val controller = DesktopController(store)
        try {
            controller.duplicateProfile(profile.id)
            val saved = store.load()
            val copy = saved.profiles.single { it.id != profile.id }
            val copied = saved.rules.filter { it.profileId == copy.id }
            val parent = copied.single { it.parentId == "orphan" }
            assertEquals(parent.id, copied.single { it.id != parent.id }.parentId)
            assertEquals(profile.groupId, copy.groupId)
        } finally {
            controller.close()
        }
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
            store, coreExecutable = { error("Файл временно занят") },
            readDiagnostics = { CoreDiagnostics() }, physicalConnected = { true }, networkSignature = { "fixture" },
            measureTunnel = { _, _, _ -> error("no process") }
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
            store, process = process, readDiagnostics = { CoreDiagnostics() },
            coreExecutable = { it.resolve("controlled.exe") }, networkSignature = { "fixture" },
            physicalConnected = { true }, measureTunnel = { _, _, _ -> TunnelHealthResult(latencyMs = 15) }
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
            withTimeout(20_000) { while (controller.runningProfileId() == null) delay(25) }
            assertEquals(prior.id, controller.runningProfileId())
            assertEquals(1, starts.get())
            assertNull(controller.state.value.resumeWarning)
        }
        // Exiting immediately after the launch can precede the diagnostics poll.
        val next = DesktopSessionMarks(dir)
        assertFalse(next.previousSessionCrashed)
        assertTrue(next.matchesLaunch(store.load(), elevated = false))
    }

    private fun androidArchive(structured: Boolean = true): String = TransferCodec.encode(
        TransferBundle(
            scope = "group",
            groups = listOf(TransferGroup("g", "Imported folder", listOf("p"))),
            profiles = listOf(
                TransferProfile(
                    "p", "Imported profile", "test",
                    listOf(TransferOutbound("o", "proxy", "direct", """{"type":"direct","tag":"proxy"}""")), "o"
                )
            ),
            rules = listOf(
                TransferRule(
                    "app", "grp_g", sortIndex = 0, action = "proxy", title = "Telegram",
                    apps = listOf("org.example.messenger"),
                    blocksJson = if (structured) {
                        ConditionCodec.encode(
                            RuleConditions(
                                blocks = listOf(
                                    ConditionBlock(ConditionKind.APP, listOf("org.example.messenger"))
                                )
                            )
                        )
                    } else {
                        ""
                    }
                )
            ),
        )
    )

    @Test fun invalidActiveRuleShowsStartupErrorAndWritesJournal() {
        val directory = Files.createTempDirectory("lernet-import-connection")
        val store = DesktopStore(directory)
        // Validation stops the start before the core is installed or launched (a Windows exe cannot run here anyway).
        val imported = DesktopTransfer.merge(StoredState(), androidArchive())
        val saved = imported
            .copy(
                mode = "PROXY",
                rules = imported.rules.map { rule ->
                    rule.copy(
                        apps = emptyList(), domains = listOf("invalid domain"),
                        blocksJson = ConditionCodec.encode(
                            RuleConditions(
                                blocks = listOf(
                                    ConditionBlock(ConditionKind.DOMAIN, listOf("invalid domain"))
                                )
                            )
                        )
                    )
                }
            )
        store.save(saved)
        val controller = DesktopController(store)
        try {
            controller.connect()
            val deadline = System.nanoTime() + 5_000_000_000L
            while (controller.state.value.busy && System.nanoTime() < deadline) Thread.sleep(10)
            assertFalse(controller.state.value.busy)
            val failure = controller.state.value.connectionError
            assertNotNull(failure)
            assertTrue(failure!!.message, failure.message.contains("domain"))
            assertEquals("grp_${saved.groups.single().id}", failure.routeOwnerId)
            assertEquals(TunnelStatus.STOPPED, controller.tunnel.state.value.status)
            assertTrue(Files.readString(directory.resolve("session.log")).contains(failure.message))
            assertFalse(Files.exists(directory.resolve("active.json")))
            assertFalse(DesktopSessionMarks(directory).resumeWanted)
            assertFalse(DesktopSessionMarks(directory).previousSessionCrashed)
            assertEquals(saved.rules, store.load().rules)
            controller.duplicateProfile(saved.profiles.single().id)
            val backup = store.load().profiles.single { it.id != saved.profiles.single().id }
            val refused = runBlocking { controller.quickSelect(backup.id, false) }
            assertTrue(refused is QuickResult.Refused)
            assertEquals(backup.id, store.load().selectedProfileId)
            assertNull(controller.runningProfileId())
            assertFalse(Files.exists(directory.resolve("active.json")))
            assertFalse(DesktopSessionMarks(directory).resumeWanted)
            controller.dismissConnectionError()
            assertNull(controller.state.value.connectionError)
        } finally {
            controller.close()
        }
    }

    @Test fun legacyAppRuleIsInactiveAndCannotTurnIntoCatchAll() {
        val store = DesktopStore(Files.createTempDirectory("lernet-legacy-app-rule"))
        store.save(DesktopTransfer.merge(StoredState(), androidArchive(structured = false)))
        val controller = DesktopController(store)
        try {
            val preview = controller.preview()
            assertTrue(preview.isValid)
            assertFalse(preview.json.contains("clash_api"))
            assertFalse(preview.json.contains("external_controller"))
            assertFalse(preview.json.contains("org.example.messenger"))
            assertTrue(preview.notes.any { it.contains("неактивны") })
            assertEquals(1, DesktopRouteTree.platformInactiveIds(store.load().rules).size)
        } finally {
            controller.close()
        }
    }

    @Test fun importedAndroidBranchStaysPortableWithItsChildren() {
        val store = DesktopStore(Files.createTempDirectory("lernet-portable-app-rule"))
        val imported = DesktopTransfer.merge(StoredState(), androidArchive())
        val root = imported.rules.single()
        val child = root.copy(
            id = "child", parentId = root.id, title = "Child", apps = emptyList(),
            blocksJson = "", domains = listOf("example.com")
        )
        val saved = imported.copy(rules = imported.rules + child)
        store.save(saved)
        val controller = DesktopController(store)
        try {
            val preview = controller.preview()
            assertTrue(preview.isValid)
            assertFalse(preview.json.contains("example.com"))
            assertEquals(setOf(root.id, child.id), DesktopRouteTree.platformInactiveIds(saved.rules))
            val exported = TransferCodec.decode(DesktopTransfer.export(store.load(), saved.groups.single().id))
            assertTrue(exported.rules.all { it.enabled })
            assertEquals(root.blocksJson, exported.rules.first { it.id == root.id }.blocksJson)
            assertEquals(root.id, exported.rules.first { it.id == child.id }.parentId)
        } finally {
            controller.close()
        }
    }

    @Test fun disablingIncompatibleRuleAllowsPreviewWithoutDeletingImportedData() {
        val store = DesktopStore(Files.createTempDirectory("lernet-disabled-app-rule"))
        val saved = DesktopTransfer.merge(StoredState(), androidArchive())
        store.save(saved.copy(rules = saved.rules.map { it.copy(enabled = false) }))
        val controller = DesktopController(store)
        try {
            assertTrue(controller.preview().isValid)
            assertEquals(listOf("org.example.messenger"), store.load().rules.single().apps)
        } finally {
            controller.close()
        }
    }

    @Test fun emptyForeignConditionIsStillInactiveInsteadOfBecomingOtherwise() {
        val store = DesktopStore(Files.createTempDirectory("lernet-empty-foreign-condition"))
        val imported = DesktopTransfer.merge(StoredState(), androidArchive())
        val rule = imported.rules.single().copy(
            apps = emptyList(),
            blocksJson = ConditionCodec.encode(
                RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.APP)))
            )
        )
        store.save(imported.copy(rules = listOf(rule)))
        val controller = DesktopController(store)
        try {
            assertFalse(DesktopRouteTree.isElse(rule))
            assertEquals(setOf(rule.id), DesktopRouteTree.platformInactiveIds(listOf(rule)))
            val preview = controller.preview()
            assertTrue(preview.isValid)
            assertTrue(preview.notes.any { it.contains("неактивны") })
        } finally {
            controller.close()
        }
    }
}
