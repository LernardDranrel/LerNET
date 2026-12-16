package app.lernet.desktop

import app.lernet.engine.policy.HandshakeBudget
import app.lernet.engine.policy.HandshakeKey
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnStatus
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopReserveRevisionTest {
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
                store,
                process = process,
                runtime = WindowsRuntime(
                    coreApi = LocalCoreApi(local.address.port, "fixture"),
                    readDiagnostics = diagnostics::get,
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
                ),
                checks = WindowsLinkChecks(
                    measureTunnel = { _, _, _ ->
                        if (launch.get() == 1) TunnelHealthResult(error = "timeout") else TunnelHealthResult(latencyMs = 18)
                    },
                    networkSignature = signature::get,
                    physicalConnected = { true },
                    probeScheduleFactory = { TunnelProbeSchedule(firstMs = { 0L }, confirmMs = { 1_000L }) },
                    diagnosticCheck = { candidate, _ ->
                        check(candidate.id == "nl")
                        worker.set(Thread.currentThread())
                        proof.countDown()
                        check(changes.await(12, TimeUnit.SECONDS))
                        OutboundProbeResult(latencyMs = 32)
                    },
                    handshakeBudget = budget,
                    elapsedMs = ::elapsed,
                ),
            )
        }

        suspend fun checkSession() {
            configure()
            controller().use { owner ->
                try {
                    owner.connect()
                    assertTrue("No spare was checked", proof.await(24, TimeUnit.SECONDS))
                    val initial = owner.state.value.saved
                    if (scenario == ReserveCase.WITHDRAW) assertTrue(owner.library.setGroupSwap("base", false))
                    assertTrue(owner.library.setGroupSwap("base", true))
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
                assertTrue(owner.library.setGroupSwap("base", false))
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
                ReserveCase.CANCEL_WAIT -> assertTrue(owner.library.setGroupSwap("base", false))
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
            assertFalse(owner.choices.folderReadings().resting.contains("nl"))
            assertNull(owner.state.value.tried)
            val ui = owner.state.value
            assertNull(ui.reserveNotBeforeMs)
            when (scenario) {
                ReserveCase.WITHDRAW -> {
                    assertFalse(ui.probes.containsKey("nl"))
                    assertFalse(owner.choices.folderReadings().paths.containsKey("nl"))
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
            assertTrue(owner.choices.folderReadings().paths.containsKey("nl"))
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
            assertTrue(owner.library.rename("nl", "Изменено в библиотеке"))
            assertTrue(owner.library.renameGroup("base", "Новая папка"))
            owner.dismissReplacement(DesktopReplacement("nl", "de", "nl", "База"))
            assertTrue(owner.state.value.replacement === shown)
            assertEquals("nl", shown.toName)
            assertEquals("База", shown.groupName)
            owner.dismissReplacement(shown)
            assertNull(owner.state.value.replacement)
            assertEquals("nl", owner.liveSession.runningProfileId())
            assertEquals(TunnelStatus.RUNNING, owner.tunnel.state.value.status)
            assertEquals(2, launch.get())
        }

        fun close() {
            local.stop(0)
        }
    }
}
