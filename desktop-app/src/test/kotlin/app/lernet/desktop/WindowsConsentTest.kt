package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.transfer.TransferCodec
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.desktop.protection.SimpleGuardStatus
import app.lernet.desktop.protection.SimpleTunnelGuard
import app.lernet.desktop.protection.SimpleTunnelGuardTest
import app.lernet.engine.RunMode
import app.lernet.engine.policy.EdgeLink
import app.lernet.engine.policy.HandshakeBudget
import app.lernet.engine.policy.HandshakeKey
import app.lernet.engine.policy.PathReading
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.QuickSwitch
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnStatus
import app.lernet.review.recordFrame
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.UnavailableFallback
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.instrumentDesk
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only synthetic loopback configurations, a simulated process and an in-memory UAC result. */
@OptIn(ExperimentalComposeUiApi::class)
class WindowsConsentTest {
    private class Fixture(mixedFolder: Boolean = false) {
        val dir = Files.createTempDirectory("lernet-mode-confirm")
        val store = DesktopStore(dir)
        val launches = CopyOnWriteArrayList<WindowsSimpleRestorationTest.FakeProcess>()
        val readings = AtomicInteger()
        val manual = AtomicReference<(() -> TunnelHealthResult)?>(null)
        val network = AtomicReference("fixture")
        val budget = HandshakeBudget()
        val elapsedOffset = AtomicLong()
        fun elapsed() = System.nanoTime() / 1_000_000L + elapsedOffset.get()
        val policy = FolderConnection(boost = FolderBoost(enabled = true))
        private fun member(id: String, name: String, port: Int) = StoredProfile(
            id, name, "JSON_PASTE",
            listOf(
                StoredOutbound(
                    id, "proxy", "socks",
                    """{"type":"socks","tag":"proxy","server":"127.0.0.1","server_port":$port,"version":"5"}"""
                )
            ),
            id, groupId = "base"
        )
        init {
            val first = member("a", "Основной", 39011)
            val second = member("b", "Резерв", 39012)
            store.save(
                StoredState(
                    profiles = listOf(
                        if (mixedFolder) first.copy(modeOverride = "PROXY") else first, second,
                        StoredProfile("bad", "Пустая кассета", "JSON_PASTE", emptyList(), "")
                    ),
                    groups = listOf(StoredGroup("base", "База", connection = policy)),
                    mode = if (mixedFolder) "FULL_VPN" else "PROXY",
                    selectedProfileId = if (mixedFolder) "b" else "a", selectedFolderId = "base".takeIf { mixedFolder },
                    crashGuard = false
                )
            )
        }
        val sessions = CopyOnWriteArrayList<SimpleTunnelGuardTest.FakeSession>()
        val guardedAtLaunch = CopyOnWriteArrayList<Boolean>()
        val beforeRead = AtomicReference<(() -> Unit)?>(null)
        val guard = SimpleTunnelGuard(
            openSession = { SimpleTunnelGuardTest.FakeSession().also(sessions::add) },
            adapterLuid = { 37L }, dhcpServicePath = { null }, sleep = {}
        )
        val process = WindowsBoxProcess(dir, { _, _ ->
            guardedAtLaunch.add(guard.isEngaged())
            WindowsSimpleRestorationTest.FakeProcess().also(launches::add)
        }, { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0)
        val controller = DesktopController(
            store, process = process, simpleGuard = guard,
            readDiagnostics = {
                beforeRead.getAndSet(null)?.invoke()
                readings.incrementAndGet()
                CoreDiagnostics()
            },
            elapsedMs = ::elapsed, handshakeBudget = budget,
            coreExecutable = { it.resolve("controlled.exe") }, networkSignature = network::get,
            physicalConnected = { network.get().isNotEmpty() },
            measureTunnel = { _, _, _ -> manual.getAndSet(null)?.invoke() ?: TunnelHealthResult(latencyMs = 12) }
        )
        val saved get() = controller.state.value.saved
        val tunnel get() = controller.tunnel.state.value
        suspend fun ready(count: Int) = withTimeout(85_000) {
            while (controller.runningProfileId() == null ||
                controller.state.value.busy ||
                tunnel.status != TunnelStatus.RUNNING ||
                launches.size < count
            ) {
                delay(15)
            }
            assertEquals(count, launches.size)
        }
        fun choice(id: String, folder: Boolean = false) = requireNotNull(controller.selection(saved, id, folder, tunnel))
    }

    private fun useSession(elevated: Boolean = true, test: suspend Fixture.() -> Unit) = runBlocking {
        val previous = WindowsElevation.overrideForTests
        WindowsElevation.overrideForTests = elevated
        try {
            val f = Fixture()
            f.controller.use {
                it.connect()
                f.ready(1)
                f.test()
            }
        } finally {
            WindowsElevation.overrideForTests = previous
        }
    }

    @Test fun aVpnPowerCommandCannotStartAProxyWhenElevationWasDeclined() = runBlocking {
        val prior = WindowsElevation.overrideForTests
        WindowsElevation.overrideForTests = false
        try {
            val f = Fixture()
            f.controller.use { controller ->
                controller.switchMode(null, RunMode.FULL_VPN)
                assertEquals("FULL_VPN", f.saved.mode)
                controller.connect()
                withTimeout(12_000) { controller.state.first { !it.busy } }
                assertEquals(TunnelStatus.STOPPED, f.tunnel.status)
                assertEquals(0, f.launches.size)
                assertNull(controller.state.value.localProxy)
            }
        } finally {
            WindowsElevation.overrideForTests = prior
        }
    }

    @Test fun theTrayAndPowerButtonOfferRightsOrOneProxySessionWithoutChangingVpnPreferences() = runBlocking {
        val prior = WindowsElevation.overrideForTests
        WindowsElevation.overrideForTests = false
        try {
            val f = Fixture()
            f.controller.use { controller ->
                var elevations = 0
                controller.switchMode(null, RunMode.FULL_VPN)
                fun offer(): WindowsSelection {
                    controller.connect()
                    return checkNotNull(controller.startRequest.value)
                }
                val dialog: @Composable ColumnScope.() -> Unit = {
                    val pending by controller.startRequest.collectAsState()
                    pending?.let { WindowsStartReview(it, controller) { elevations++ } }
                }
                val view = scene(632, 740, dialog)
                try {
                    val declined = offer()
                    shot(view, "windows-proxy-choice-150")
                    press(view, "Отмена")
                    val requested = offer()
                    controller.confirmStart(declined)
                    assertSame(requested, controller.startRequest.value)
                    press(view, "Запросить права")
                    assertNull(controller.startRequest.value)
                    assertEquals(1, elevations)
                    assertFalse(controller.approveElevation(requested))
                    val changed = offer()
                    controller.select("b")
                    controller.confirmStart(changed)
                    assertNull(controller.startRequest.value)
                    assertEquals("b", f.saved.selectedProfileId)
                    assertTrue(f.launches.isEmpty())

                    val prompt = offer()
                    val short = scene(414, 368, dialog)
                    try {
                        shot(short, "windows-proxy-choice-short-150")
                        val key = tagged(short, "one_session_proxy")
                        assertTrue(key.boundsInWindow.height >= key.size.height - 1f)
                        assertTrue(key.boundsInWindow.bottom < 368f)
                    } finally {
                        short.close()
                    }
                    press(view, "Включить прокси")
                    controller.confirmStart(prompt)
                    f.ready(1)
                    assertNotNull(controller.state.value.localProxy)
                    assertEquals("b", controller.runningProfileId())
                    assertEquals(RunMode.PROXY, controller.runningMode())
                    assertEquals("FULL_VPN", f.store.load().mode)
                    assertEquals(1, elevations)
                } finally {
                    view.close()
                }
            }
            val markers = DesktopSessionMarks(f.dir)
            assertFalse(markers.resumeWanted)
            assertFalse(markers.expertResumeWanted)
            assertFalse(markers.previousSessionCrashed)
        } finally {
            WindowsElevation.overrideForTests = prior
        }
    }

    @Test fun aFolderPowerCommandMustExposeAProxyOverrideBeforeChangingTheMember() = runBlocking {
        val prior = WindowsElevation.overrideForTests
        WindowsElevation.overrideForTests = true
        try {
            val f = Fixture(mixedFolder = true)
            f.controller.use { controller ->
                val view = scene(587, 562) {
                    val pending by controller.startRequest.collectAsState()
                    pending?.let { WindowsStartReview(it, controller) { error("Unnecessary UAC") } }
                }
                try {
                    controller.connect()
                    val first = checkNotNull(controller.startRequest.value)
                    assertFalse(first.needsElevation)
                    assertEquals("a", first.profile.id)
                    assertEquals("b", f.saved.selectedProfileId)
                    assertTrue(f.launches.isEmpty())
                    shot(view, "windows-proxy-folder-150")
                    press(view, "Отмена")
                    assertEquals("b", f.store.load().selectedProfileId)
                    controller.connect()
                    controller.confirmStart(first)
                    assertTrue(f.launches.isEmpty())
                    press(view, "Включить прокси")
                    f.ready(1)
                    assertEquals(RunMode.PROXY, controller.runningMode())
                    assertEquals("a", controller.runningProfileId())
                    assertEquals("base", f.store.load().selectedFolderId)
                    controller.disconnect()
                } finally {
                    view.close()
                }
            }
        } finally {
            WindowsElevation.overrideForTests = prior
        }
    }

    @Test fun aQuickSourceCannotQuietlyTurnADeviceVpnIntoAnAppProxy() = runBlocking {
        val prior = WindowsElevation.overrideForTests
        WindowsElevation.overrideForTests = true
        try {
            val f = Fixture(mixedFolder = true)
            f.controller.use { controller ->
                controller.select("b")
                controller.connect()
                f.ready(1)
                val original = checkNotNull(f.process.captureRunningLaunch())
                assertEquals(RunMode.FULL_VPN, controller.runningMode())
                val result = withTimeout(25_000) { controller.quickSelect("a", false) }
                assertSame(original, f.process.captureRunningLaunch())
                assertEquals("b", f.store.load().selectedProfileId)
                assertEquals(1, f.launches.size)
                assertTrue(result is QuickResult.Refused)
                controller.disconnect()
            }
        } finally {
            WindowsElevation.overrideForTests = prior
        }
    }

    @Test fun quickPanelExplainsTheActualTrafficChangeAndRechecksTheSourceOnAccept() = runBlocking {
        val prior = WindowsElevation.overrideForTests
        WindowsElevation.overrideForTests = true
        try {
            val f = Fixture(mixedFolder = true)
            val picker = QuickSwitch(this)
            f.controller.use { controller ->
                controller.select("b")
                controller.connect()
                f.ready(1)
                val original = checkNotNull(f.process.captureRunningLaunch())
                val view = workspace(390, 530) {
                    val ui by controller.state.collectAsState()
                    DesktopQuickPanel(
                        ui, controller, "Подключено", false, EdgeLink.HEALTHY,
                        picker, {}, {}
                    )
                }
                try {
                    suspend fun choose() {
                        toggle(view, "quick_search_open")
                        toggle(view, "quick_profile_a")
                        withTimeout(12_000) { while (findTag(view, "quick_mode_change") == null) delay(25) }
                        assertTrue(picker.feedback.value?.pending == true)
                        assertSame(original, f.process.captureRunningLaunch())
                        assertEquals("b", f.store.load().selectedProfileId)
                    }
                    suspend fun result() = withTimeout(25_000) {
                        picker.feedback.mapNotNull { it?.result }.first()
                    }
                    choose()
                    shot(view, "windows-quick-proxy-150")
                    press(view, "Отмена")
                    assertEquals(QuickResult.Cancelled, result())
                    assertSame(original, f.process.captureRunningLaunch())
                    choose()
                    controller.switchMode(null, RunMode.PROXY)
                    press(view, "Включить прокси")
                    assertTrue(result() is QuickResult.Refused)
                    assertSame(original, f.process.captureRunningLaunch())
                    assertEquals(1, f.launches.size)
                    controller.switchMode(null, RunMode.FULL_VPN)
                    choose()
                    press(view, "Включить прокси")
                    assertEquals(QuickResult.Connected, result())
                    f.ready(2)
                    assertEquals(RunMode.PROXY, controller.runningMode())
                    assertEquals("a", f.store.load().selectedProfileId)
                } finally {
                    view.close()
                    controller.disconnect()
                }
            }
        } finally {
            WindowsElevation.overrideForTests = prior
        }
    }

    @Test fun liveReplyFromDeadProcessCannotBecomeTheReadingForItsReplacement() = useSession {
        val entered = CountDownLatch(1)
        val reply = CountDownLatch(1)
        manual.set {
            entered.countDown()
            check(reply.await(30, TimeUnit.SECONDS))
            TunnelHealthResult(latencyMs = 1486)
        }
        try {
            controller.probe(listOf("a"))
            assertTrue(entered.await(12, TimeUnit.SECONDS))
            val old = tunnel.attemptId
            launches.first().exit()
            withTimeout(12_000) { controller.state.first { it.recoveryPending } }
            elapsedOffset.addAndGet(60_001)
            ready(2)
            assertNotEquals(old, tunnel.attemptId)
        } finally {
            reply.countDown()
        }
        val row = withTimeout(5_000) { controller.state.first { it.probes["a"]?.checking != true } }.probes["a"]
        assertNull(row?.tunnelLatencyMs)
        assertFalse(row?.noResponse == true)
        assertNull(row?.budgetWaitMs)
    }

    @Test fun liveBudgetWaitEndsWhenTheTargetIsStopped() = useSession {
        val key = HandshakeKey("127.0.0.1", 39011, "127.0.0.1")
        repeat(2) { assertTrue(budget.tryTake(key, elapsed())) }
        controller.probe(listOf("a"))
        withTimeout(5_000) { controller.state.first { it.probes["a"]?.budgetWaitMs != null } }
        controller.disconnect()
        withTimeout(12_000) { process.state.first { it.status == TunnelStatus.STOPPED } }
        val state = withTimeout(4_000) { controller.state.first { it.probes["a"]?.checking != true } }
        assertNull(state.probes["a"]?.budgetWaitMs)
        assertNull(state.probes["a"]?.tunnelLatencyMs)
        assertFalse(state.probes["a"]?.noResponse == true)
    }

    @Test fun confirmationToStopAnEarlierLaunchCannotStopItsReplacementOnTheSameProfile() = useSession {
        val offered = tunnel.attemptId
        launches.first().exit()
        ready(2)
        val replacement = tunnel.attemptId
        assertNotEquals(offered, replacement)
        val running = requireNotNull(process.captureRunningLaunch())
        assertFalse(controller.disconnectIfCurrent(offered))
        assertSame(running, process.captureRunningLaunch())
        assertTrue(controller.disconnectIfCurrent(replacement))
        withTimeout(12_000) { process.state.first { it.status == TunnelStatus.STOPPED } }
        assertFalse(controller.disconnectIfCurrent(replacement))
    }

    @Test fun aCheckCanUseTheLastSlotBeforeTheScheduledRetryWakes() = useSession {
        val key = HandshakeKey("127.0.0.1", 39011, "127.0.0.1")
        launches.first().exit()
        val pending = withTimeout(12_000) { controller.state.first { it.recoveryPending } }
        assertEquals(1, budget.used(key, elapsed()))
        repeat(2) { assertTrue(budget.tryTake(key, elapsed())) }
        elapsedOffset.addAndGet(12_000)
        val deferred = withTimeout(12_000) {
            controller.state.first { it.recoveryPending && it.message != pending.message && !it.busy }
        }
        assertEquals(1, launches.size)
        assertFalse(deferred.waitingForNetwork)
        assertEquals(3, budget.used(key, elapsed()))
        elapsedOffset.addAndGet(60_000)
        ready(2)
        assertEquals(1, budget.used(key, elapsed()))
        assertEquals(RunMode.PROXY, controller.runningMode())
        assertFalse(controller.state.value.recoveryPending)
    }

    @Test fun queuedModeSurvivesAProcessFailureAndKeepsTheOriginalProxyCredentials() = useSession {
        val access = requireNotNull(controller.state.value.localProxy)
        val starting = process.captureRunningLaunch()
        controller.switchMode(null, RunMode.FULL_VPN)
        assertSame(starting, process.captureRunningLaunch())
        val stale = requireNotNull(controller.offerModeApply())
        launches.first().exit()
        ready(2)
        assertEquals(RunMode.PROXY, controller.runningMode())
        assertEquals(RunMode.FULL_VPN.name, store.load().mode)
        assertTrue(controller.state.value.localProxy == access)
        assertFalse(controller.applyMode(stale))
        assertTrue(controller.applyMode(checkNotNull(controller.offerModeApply())))
        ready(3)
        assertEquals(RunMode.FULL_VPN, controller.runningMode())
        assertNull(controller.state.value.localProxy)
        controller.switchMode(null, RunMode.PROXY)
        launches.last().exit()
        withTimeout(12_000) { controller.state.first { it.recoveryPending } }
        assertEquals(3, launches.size)
        elapsedOffset.addAndGet(60_001)
        ready(4)
        assertEquals(RunMode.FULL_VPN, controller.runningMode())
        assertNull(controller.state.value.localProxy)
        val proxy = checkNotNull(controller.offerModeApply())
        controller.disconnect()
        withTimeout(12_000) { process.state.first { it.status == TunnelStatus.STOPPED } }
        assertFalse(controller.applyMode(proxy))
        assertEquals(4, launches.size)
    }

    @Test fun restartIsBoundToTheProfileAndCannotStealAnotherSession() = useSession {
        val first = process.captureRunningLaunch()
        val stale = choice("base", folder = true)
        assertTrue(stale.restart)
        controller.rename("b", "Другой выход")
        assertFalse(controller.select(stale))
        assertSame(first, process.captureRunningLaunch())
        assertTrue(controller.select(choice("bad")))
        withTimeout(12_000) { controller.state.first { !it.changingConnection && "Проверьте конфиг" in it.message } }
        assertEquals("a", store.load().selectedProfileId)
        assertSame(first, process.captureRunningLaunch())
        controller.setMode(RunMode.FULL_VPN)
        assertTrue(controller.applyMode(checkNotNull(controller.offerModeApply())))
        ready(2)
        val entering = choice("base", folder = true)
        assertTrue(entering.restart)
        assertTrue(controller.select(entering))
        ready(3)
        assertEquals("a", controller.runningProfileId())
        assertEquals("base", store.load().selectedFolderId)
        assertNotNull(process.captureRunningLaunch())
        assertFalse(controller.select(entering))
        controller.setFolderConnection("base", false, policy.copy(boost = FolderBoost(enabled = false)))
        // The current launch has Boost selectors even when the saved toggle is now off.
        assertTrue(choice("a").restart)
        coroutineScope {
            val switching = async { controller.quickSelect("a", false) }
            withTimeout(15_000) { controller.pathReading.first { it is PathReading.Waiting } }
            assertTrue(switching.isActive)
            val interval = controller.pathReading.value as PathReading.Waiting
            assertTrue(interval.seconds in 1..60)
            elapsedOffset.addAndGet(60_001)
            assertEquals(QuickResult.Connected, withTimeout(16_000) { switching.await() })
        }
        ready(4)
        assertNull(store.load().selectedFolderId)
        val plain = choice("base", folder = true)
        assertFalse(plain.restart)
        assertTrue(controller.select(plain))
        assertEquals("base", store.load().selectedFolderId)
        assertEquals(4, launches.size)
    }

    @Test fun lateFolderCommandsCannotReplaceTheNextLaunchOrItsSavedPolicy() = useSession {
        assertTrue(controller.select(choice("base", folder = true)))
        ready(2)
        val prior = saved
        val old = tunnel
        controller.disconnect()
        withTimeout(12_000) { process.state.first { it.status == TunnelStatus.STOPPED } }
        controller.connect()
        ready(3)
        val launch = checkNotNull(process.captureRunningLaunch())
        val changed = policy.copy(boost = FolderBoost(enabled = false))
        assertFalse(controller.applyFolderConnection("base", false, changed, prior, old))
        assertSame(launch, process.captureRunningLaunch())
        assertEquals(policy, saved.groups.single().connection)
        val live = saved
        assertTrue(controller.setFolderConnection("base", true, changed, live))
        assertFalse(controller.setFolderConnection("base", false, policy, live))
        assertFalse(controller.applyFolderConnection("base", false, policy, live, tunnel))
        assertEquals(changed, store.load().groups.single().connection)
        assertEquals(3, launches.size)
        assertSame(launch, process.captureRunningLaunch())
    }

    @Test fun confirmedBoostApplyRestartsAProxyWithoutConfirmingAPendingVpnChange() = useSession {
        assertTrue(controller.select(choice("base", folder = true)))
        ready(2)
        assertEquals(RunMode.PROXY, controller.runningMode())
        val old = checkNotNull(process.captureRunningLaunch())
        assertTrue(old.config.contains("boost-"))
        val credentials = checkNotNull(controller.state.value.localProxy)
        val disabled = policy.copy(boost = FolderBoost(enabled = false))
        assertTrue(controller.applyFolderConnection("base", false, disabled))
        assertTrue("Boost was only saved", controller.state.value.changingConnection || launches.size >= 3)
        ready(3)
        val without = checkNotNull(process.captureRunningLaunch())
        assertFalse(without.config.contains("boost-"))
        val after = checkNotNull(controller.state.value.localProxy)
        assertTrue(
            "Boost must keep the active local proxy usable",
            credentials.username == after.username && credentials.password == after.password && credentials.port == after.port
        )
        assertEquals(RunMode.PROXY, controller.runningMode())
        controller.setMode(RunMode.FULL_VPN)
        assertTrue(controller.applyFolderConnection("base", false, policy))
        assertEquals(3, launches.size)
        assertSame(without, process.captureRunningLaunch())
        assertEquals(RunMode.PROXY, controller.runningMode())
        assertTrue(store.load().groups.single().connection.boost.enabled)
    }

    @Test fun liveRouteOwnerCannotDisappearThroughDragDeleteOrUndo() = useSession {
        val live = process.captureRunningLaunch()
        val original = store.load()
        assertFalse(controller.setGroup("a", null))
        assertEquals(original, store.load())
        controller.deleteGroup("base")
        assertEquals(original, store.load())
        assertNull(controller.libraryUndo.value)
        assertTrue(controller.moveProfile("a", 1))
        assertEquals(listOf("b", "a"), store.load().profiles.filter { it.groupId == "base" }.map { it.id })
        controller.undo(requireNotNull(controller.libraryUndo.value))
        // The first real write persists the legacy SYSTEM -> explicit DNS migration.
        assertEquals(original.withExplicitDns(), store.load())
        assertEquals(saved, store.load())
        assertSame(live, process.captureRunningLaunch())
        assertEquals(1, launches.size)
    }

    @Test fun pendingElevationAndCancellationDoNotStopOrDetachTheCurrentMonitor() = useSession(elevated = false) {
        val active = process.captureRunningLaunch()
        val access = requireNotNull(controller.state.value.localProxy)
        var requests = 0
        val scene = scene(520, 800) {
            val ui by controller.state.collectAsState()
            SettingsRunMode(ui.saved, controller, { requests++ }, ui.localProxy, locked = false)
        }
        try {
            draw(scene)
            press(scene, "Полный VPN")
            assertEquals("FULL_VPN", saved.mode)
            assertEquals(0, requests)
            shot(scene, "windows-mode-permission-150")
            press(scene, "Запросить права")
            shot(scene, "windows-mode-elevation-150")
            press(scene, "Отмена")
            assertEquals(0, requests)
            press(scene, "Запросить права")
            press(scene, "Запросить")
            assertEquals(1, requests)
            assertEquals("FULL_VPN", store.load().mode)
            assertSame(active, process.captureRunningLaunch())
            assertEquals(RunMode.PROXY, controller.runningMode())
            assertTrue(access == controller.state.value.localProxy)
            assertNull(controller.offerModeApply())
            val before = readings.get()
            withTimeout(10_000) { while (readings.get() <= before) delay(50) }
            press(scene, "Прокси")
            assertEquals("PROXY", store.load().mode)
            assertEquals(1, launches.size)
        } finally {
            scene.close()
        }
    }

    @Test fun anOldQuickRowCannotSwitchAfterTheCassetteHasChanged() = useSession {
        val origin = saved
        controller.rename("b", "Другой")
        val declined = controller.quickSelect("b", false, shown = origin)
        assertTrue(declined is QuickResult.Refused)
        assertEquals(1, launches.size)
        assertEquals("a", controller.runningProfileId())
    }

    @Test fun aBoostSaveAndSelectionReviewsTheNewPolicyAndRejectsTheOldRevision() = useSession {
        val old = saved
        val updated = policy.copy(boost = policy.boost.copy(preferSameCountry = false))
        val selected = mutableListOf<WindowsSelection>()
        val scene = scene(690, 790) {
            val ui by controller.state.collectAsState()
            val live by process.state.collectAsState()
            val picker = confirmedProfileSelection(ui.saved, live, controller) { selected += it }
            InstrumentAuxKey({ check(picker.chooseBoost("base", true, updated)) }) { Text("Сохранить и выбрать папку") }
        }
        try {
            press(scene, "Сохранить и выбрать папку")
            assertEquals(updated, saved.groups.single().connection)
            assertTrue(saved.groups.single().autoSwap)
            shot(scene, "windows-boost-review-change-150")
            press(scene, "Отмена")
            assertNull(saved.selectedFolderId)
            assertTrue(selected.isEmpty())
            assertEquals(1, launches.size)
            assertNull(controller.prepareBoostFolder(old, tunnel, "base", false, policy))
            assertEquals(updated, saved.groups.single().connection)
            press(scene, "Сохранить и выбрать папку")
            press(scene, "Сменить")
            val reviewed = selected.single()
            assertTrue(reviewed.restart)
            assertEquals(updated, reviewed.folder?.connection)
            assertTrue(controller.select(reviewed))
            ready(2)
            assertEquals("base", saved.selectedFolderId)
            assertEquals("a", controller.runningProfileId())
        } finally {
            scene.close()
        }
    }

    @Test fun changingTheSourceShowsBothCassettesAndRetiresTheOldAnswer() = useSession {
        val selected = mutableListOf<WindowsSelection>()
        val name = "Запасной маршрут для рабочих встреч на другом берегу"
        controller.rename("b", name)
        controller.switchMode(null, RunMode.FULL_VPN)
        for (scale in listOf(100, 125)) {
            val view = scene(702, 560, scale) {
                val ui by controller.state.collectAsState()
                val live by process.state.collectAsState()
                val activate = confirmedProfileSelection(ui.saved, live, controller) { selected += it }
                InstrumentAuxKey({ activate("b", false) }) { Text("Выбрать резерв") }
            }
            try {
                press(view, "Выбрать резерв")
                fun visible(tag: String) = tagged(view, tag).config[SemanticsProperties.Text].map { it.text }
                assertTrue(visible("source_before").containsAll(listOf("Прокси", "Основной")))
                assertTrue(visible("source_after").containsAll(listOf("VPN", name)))
                shot(view, "windows-source-cassettes-$scale")
                val old = buttonAction(view, "Сменить")
                controller.rename("b", "Обновлённый резерв")
                if (scale == 100) old()
                draw(view)
                assertTrue(selected.isEmpty())
                tagged(view, "source_change_expired")
                shot(view, "windows-source-expired-$scale")
                press(view, "Закрыть")
                press(view, "Выбрать резерв")
                old()
                assertTrue(selected.isEmpty())
                press(view, "Сменить")
                assertEquals("Обновлённый резерв", selected.single().profile.name)
                selected.clear()
                assertEquals("a", controller.runningProfileId())
                assertEquals(1, launches.size)
                controller.rename("b", name)
            } finally {
                view.close()
            }
        }
    }

    @Test fun modeAndSourceDialogsCarryTheApprovedMemberThroughRealDesktopButtons() = useSession {
        controller.switchMode(null, RunMode.FULL_VPN)
        val selected = mutableListOf<WindowsSelection>()
        val scene = scene(690, 790) {
            val ui by controller.state.collectAsState()
            val live by process.state.collectAsState()
            val activate = confirmedProfileSelection(ui.saved, live, controller) { selected += it }
            InstrumentAuxKey({ activate("base", true) }) { Text("Выбрать папку") }
            InstrumentAuxKey({ activate("b", false) }) { Text("Выбрать резерв") }
            val request = controller.offerModeApply()
            if (request != null) PendingModeChange(controller, request.source.mode, request)
        }
        try {
            shot(scene, "windows-mode-pending-150")
            press(scene, "Выбрать папку")
            shot(scene, "windows-boost-source-change-150")
            press(scene, "Отмена")
            assertTrue(selected.isEmpty())
            press(scene, "Выбрать резерв")
            press(scene, "Сменить")
            assertEquals("b", selected.single().profile.id)
            assertNull(selected.single().folder)
            press(scene, "Применить сейчас")
            shot(scene, "windows-mode-confirm-150")
            press(scene, "Отмена")
            assertEquals(RunMode.PROXY, controller.runningMode())
            press(scene, "Применить сейчас")
            press(scene, "Включить")
            ready(2)
            assertEquals(RunMode.FULL_VPN, controller.runningMode())
            assertFalse(controller.select(selected.single()))
            assertEquals("a", controller.runningProfileId())
        } finally {
            scene.close()
        }
    }

    @Test fun failedHandoverRearmsTheChosenGuardBeforeRestoringTheVpn() = useSession {
        assertTrue(controller.setCrashGuard(true))
        controller.setMode(RunMode.FULL_VPN)
        assertTrue(controller.applyMode(checkNotNull(controller.offerModeApply())))
        ready(2)
        withTimeout(12_000) { guard.status.first { it == SimpleGuardStatus.Active } }
        assertEquals(listOf(false, true), guardedAtLaunch.toList())
        val source = checkNotNull(controller.expertOrigin())
        controller.reserveExpertMode(source)
        assertTrue(sessions.single().closed)
        assertEquals(SimpleGuardStatus.Off, guard.status.value)
        controller.releaseExpertMode(restorePrevious = true)
        ready(3)
        assertEquals(listOf(false, true, true), guardedAtLaunch.toList())
        withTimeout(12_000) { guard.status.first { it == SimpleGuardStatus.Active } }
        assertEquals(2, sessions.size)
        assertEquals(setOf(37L), sessions.last().tunLuids())
        controller.disconnect()
        assertTrue(sessions.all { it.closed })
    }

    @Test fun failedHandoverRestoresTheSameProtectedProxyWithoutItsOldPositiveReading() = useSession {
        val live = withTimeout(15_000) { controller.state.first { it.reachability == TunnelReachability.VERIFIED } }
        val access = checkNotNull(live.localProxy)
        val arrived = CountDownLatch(1)
        val letReadFinish = CountDownLatch(1)
        beforeRead.set {
            arrived.countDown()
            check(letReadFinish.await(15, TimeUnit.SECONDS))
        }
        try {
            assertTrue(arrived.await(10, TimeUnit.SECONDS))
            controller.reserveExpertMode(checkNotNull(controller.expertOrigin()))
            assertNull(controller.state.value.localProxy)
            controller.releaseExpertMode(restorePrevious = true)
            ready(2)
            val ui = controller.state.value
            assertEquals(TunnelReachability.UNCHECKED, ui.reachability)
            assertEquals(VpnStatus.CHECKING, ui.vpnStatus(tunnel))
            assertNull(ui.tunnelLatencyMs)
            assertEquals(access, ui.localProxy)
            assertTrue(sessions.isEmpty())
            manual.set { TunnelHealthResult(latencyMs = 81) }
        } finally {
            letReadFinish.countDown()
        }
        withTimeout(15_000) { controller.state.first { it.tunnelLatencyMs == 81L } }
        assertEquals(TunnelReachability.VERIFIED, controller.state.value.reachability)
        assertEquals(access, controller.state.value.localProxy)
    }

    @Test fun delayedExpertStartCannotStopEvenTheSameVpnAfterAReconnect() = useSession {
        controller.state.value.saved.let { saved ->
            controller.delete(DesktopProfileRemoval(saved.profiles.single { it.id == "bad" }, saved))
        }
        controller.setMode(RunMode.FULL_VPN)
        assertTrue(controller.applyMode(checkNotNull(controller.offerModeApply())))
        ready(2)
        val state = ExpertUiState(NetworkPolicy())
        val gate = DesktopExpertStartGate(Mutex())
        fun request() = requireNotNull(
            WindowsExpertRequest.capture(
                controller.expertOrigin(saved, tunnel), gate.snapshot(), state
            )
        )
        val offer = request()
        val before = PolicyMigration.migrate(TransferCodec.decode(DesktopTransfer.export(saved)))
        assertEquals(before.legacy, TransferCodec.decode(DesktopTransfer.export(offer.source.saved)))
        assertEquals("a", offer.keepProfile)
        assertEquals("Основной", offer.profileName)
        assertNull(WindowsExpertRequest.capture(offer.source, gate.snapshot(), state.copy(templateChoices = emptyList())))
        assertFalse(request().consume(state.copy(draft = state.saved.copy(revision = 2)), controller.expertOrigin(), gate))
        assertFalse(request().consume(state.copy(selectedTemplateId = "new"), controller.expertOrigin(), gate))
        assertFalse(request().apply { cancel() }.consume(state, controller.expertOrigin(), gate))
        val decision = request()
        assertTrue(decision.consume(state, controller.expertOrigin(), gate))
        assertFalse(decision.consume(state, controller.expertOrigin(), gate))
        gate.requestStop()
        assertNull(gate.requestIfCurrent(decision.epoch))
        assertFalse(offer.consume(state, controller.expertOrigin(), gate))

        val stale = request()
        controller.rename("b", "Резерв два")
        assertNull(controller.expertOrigin(stale.source.saved, tunnel))
        assertFalse(stale.consume(state, controller.expertOrigin(), gate))
        assertTrue(runCatching { controller.reserveExpertMode(stale.source) }.isFailure)
        assertSame(offer.source.launched, process.captureRunningLaunch())
        val pending = request()
        assertTrue(pending.consume(state, controller.expertOrigin(), gate))
        val ticket = requireNotNull(gate.requestIfCurrent(pending.epoch))
        val admission = WindowsExpertAdmission(controller, pending.source) { gate.isCurrent(ticket) }
        assertTrue(admission.allowed())
        controller.disconnect()
        withTimeout(12_000) { process.state.first { it.status == TunnelStatus.STOPPED } }
        controller.connect()
        ready(3)
        val running = requireNotNull(process.captureRunningLaunch())
        assertFalse(admission.allowed())
        assertTrue(runCatching { admission.reserve() }.isFailure)
        assertSame(running, process.captureRunningLaunch())
        assertEquals("a", controller.runningProfileId())

        val current = request()
        val live = WindowsExpertAdmission(controller, current.source) { gate.isCurrent(ticket) }
        live.reserve()
        assertTrue(live.allowed())
        assertNull(controller.expertOrigin())
        assertNull(process.captureRunningLaunch())
        controller.releaseExpertMode(restorePrevious = true)
        ready(4)
        assertFalse(live.allowed())
        assertNotSame(running, process.captureRunningLaunch())
        assertEquals("a", controller.connectedVpnProfileId())
    }

    @Test fun expertPreflightShowsThePathBeingConfirmedAndSeparatesElevationFromHandover() = useSession {
        controller.setMode(RunMode.FULL_VPN)
        assertTrue(controller.applyMode(checkNotNull(controller.offerModeApply())))
        ready(2)
        val state = ExpertUiState(NetworkPolicy())
        val origin = requireNotNull(controller.expertOrigin(saved, tunnel))
        val request = requireNotNull(WindowsExpertRequest.capture(origin, 0, state))
        assertEquals("a", request.keepProfile)
        val alternative = state.saved.copy(
            device = state.saved.device.copy(
                defaultTarget = PolicyTarget.Folder("base", fallback = UnavailableFallback.DIRECT)
            )
        )
        val folder = requireNotNull(WindowsExpertRequest.capture(origin, 0, ExpertUiState(alternative)))
        assertNull(folder.keepProfile)
        assertTrue(folder.defaultPath().contains("База"))
        assertTrue(folder.defaultPath().contains("прямой доступ"))
        val results = mutableListOf<Boolean>()
        var cancelled = 0
        var reading by mutableStateOf<ExpertPreflightResult?>(null)
        var admin by mutableStateOf(true)
        var current by mutableStateOf(true)
        val scene = scene(660, 650) {
            WindowsExpertStartDialog(request, reading, admin, current, dismiss = { cancelled++ }) { results.add(it) }
        }
        try {
            shot(scene, "windows-expert-preflight-reading-150")
            assertNotNull(tagged(scene, "expert_start_go").config.getOrNull(SemanticsProperties.Disabled))
            reading = WindowsExpertPreflight.unavailable("Нет данных об адаптерах.")
            shot(scene, "windows-expert-preflight-vpn-150")
            press(scene, "Сохранить VPN и включить")
            toggle(scene, "expert_start_keep")
            shot(scene, "windows-expert-preflight-direct-150")
            press(scene, "Включить")
            admin = false
            reading = ExpertPreflightResult(1L, "", listOf("Ethernet • IPv4"), emptyList(), true)
            shot(scene, "windows-expert-preflight-uac-150")
            assertNull(findTag(scene, "expert_start_keep"))
            toggle(scene, "expert_start_details")
            shot(scene, "windows-expert-preflight-uac-details-150")
            press(scene, "Запросить права")
            assertEquals(listOf(true, false, false), results)
            current = false
            shot(scene, "windows-expert-preflight-stale-150")
            assertNotNull(tagged(scene, "expert_start_go").config.getOrNull(SemanticsProperties.Disabled))
            press(scene, "Закрыть")
            assertEquals(1, cancelled)
            assertSame(origin.launched, process.captureRunningLaunch())
        } finally {
            scene.close()
        }
    }

    private fun workspace(width: Int, height: Int, content: @Composable () -> Unit) =
        ImageComposeScene(width, height, Density(1f, 1.5f)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        Box(Modifier.fillMaxSize().instrumentDesk().padding(10.dp)) { content() }
                    }
                }
            }
        }

    @Test fun changingTheDefaultDoesNotRelabelOrRestartAProxyWhileUsingTheConsole() = useSession {
        val original = process.captureRunningLaunch()
        controller.switchMode(null, RunMode.FULL_VPN)
        val view = workspace(710, 900) {
            val ui by controller.state.collectAsState()
            val live by process.state.collectAsState()
            ProfileHome(
                ui.saved, live, ui.vpnStatus(live), ui.probes, ui.tunnelLatencyMs, TraceSnapshot(),
                controller, {}, ui.localProxy, ui.tried, CoreDiagnostics(), {}, reducedMotion = true,
                runningProfileId = controller.runningProfileId()
            )
        }
        try {
            fun labels(node: SemanticsNode): List<String> =
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.children.flatMap(::labels)
            assertTrue("Интернет через прокси" in labels(tagged(view, "home_link_card")))
            tagged(view, "home_mode_pending")
            toggle(view, "home_apply_mode")
            shot(view, "windows-home-mode-confirm")
            press(view, "Отмена")
            assertEquals(RunMode.PROXY, controller.runningMode())
            assertSame(original, process.captureRunningLaunch())
            assertEquals(1, launches.size)
        } finally {
            view.close()
        }
    }

    @Test fun aSavedRouteIsOfferedOnlyWhileTheOriginalConnectionCanActuallyRestart() = useSession {
        val original = process.captureRunningLaunch()
        val owner = "grp_base"
        val draft = controller.routeDraft(owner)
        val first = StoredRule(
            "block", owner, sortIndex = 0, title = "Тестовый домен",
            domains = listOf("private.example"), action = "BLOCK"
        )
        val rules = listOf(first, StoredRule("other", owner, sortIndex = 1))
        controller.keepRuleDraft(owner, draft.copy(rules = rules))
        val view = workspace(430, 788) {
            val ui by controller.state.collectAsState()
            DesktopRoutes(ui.saved, controller, owner)
        }
        try {
            toggle(view, "branch-workspace-menu")
            press(view, "Масштаб и положение")
            tagged(view, "pcb-locate")
            shot(view, "windows-routes-compact-tools")
            toggle(view, "branch-map-zoom-in")
            toggle(view, "routes_save")
            tagged(view, "routes_apply_now")
            assertEquals("Тестовый домен", store.load().rules.first { it.id == first.id }.title)
            assertFalse(controller.routeDraft(owner).dirty)
            shot(view, "windows-routes-live-offer")
            network.set("")
            elapsedOffset.addAndGet(4_000)
            withTimeout(12_000) { controller.state.first { it.waitingForNetwork } }
            assertNull(findTag(view, "routes_apply_now"))
            shot(view, "windows-routes-offline-saved")
            toggle(view, "routes_apply_close")
            assertSame(original, process.captureRunningLaunch())
            assertEquals(1, launches.size)
            assertEquals(rules.map { it.id }, store.load().rules.map { it.id })
        } finally {
            view.close()
        }
    }

    @Test fun onePressChecksExactlyTheFilteredShelfWithoutSelectingAResult() = useSession {
        val shelf = DesktopShelfView()
        val view = workspace(440, 766) {
            val ui by controller.state.collectAsState()
            ConfigList(
                ui.saved, tunnel, ui.probes, controller, compact = true, onImport = {},
                onGroupRoutes = {}, onExportGroup = {}, onSelect = { error("Unexpected selection") },
                shelfView = shelf
            ) {}
        }
        try {
            fun label() = tagged(view, "library_probe").config[SemanticsProperties.ContentDescription].single()
            assertEquals("Проверить все конфиги", label())
            shelf.search = "Пустая кассета"
            withTimeout(4_000) {
                while (tagged(view, "library_probe").config.contains(SemanticsProperties.Disabled)) delay(10)
            }
            assertEquals("Проверить найденные конфиги", label())
            shot(view, "windows-library-check-filtered")
            toggle(view, "library_probe")
            val result = withTimeout(5_000) {
                controller.state.first { it.probes["bad"]?.checking == false }
            }
            assertEquals(setOf("bad"), result.probes.keys)
            assertFalse(result.probes.getValue("bad").noResponse)
            assertEquals("a", controller.runningProfileId())
            assertEquals(1, launches.size)
            shelf.search = "полное несовпадение"
            assertTrue(tagged(view, "library_probe").config.contains(SemanticsProperties.Disabled))
        } finally {
            view.close()
        }
    }

    private fun findTag(scene: ImageComposeScene, tag: String): SemanticsNode? {
        fun find(node: SemanticsNode): SemanticsNode? {
            if (node.config.getOrNull(SemanticsProperties.TestTag) == tag) return node
            return node.children.firstNotNullOfOrNull(::find)
        }
        draw(scene)
        return scene.semanticsOwners.reversed().firstNotNullOfOrNull { find(it.rootSemanticsNode) }
    }

    private fun tagged(scene: ImageComposeScene, tag: String): SemanticsNode =
        checkNotNull(findTag(scene, tag)) { "Не найдено «$tag»" }

    private fun toggle(scene: ImageComposeScene, tag: String) {
        assertTrue(tagged(scene, tag).config[SemanticsActions.OnClick].action!!.invoke())
        draw(scene)
    }

    private fun scene(width: Int, height: Int, content: @Composable ColumnScope.() -> Unit) =
        scene(width, height, 150, content)

    private fun scene(width: Int, height: Int, scale: Int, content: @Composable ColumnScope.() -> Unit) =
        ImageComposeScene(width, height, Density(1f), content = {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                InstrumentAppearance(scale, true) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        Column(
                            Modifier.fillMaxSize().instrumentDesk().verticalScroll(rememberScrollState()).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp), content = content
                        )
                    }
                }
            }
        })

    private fun draw(scene: ImageComposeScene) = repeat(6) {
        Snapshot.sendApplyNotifications()
        scene.render().close()
    }

    private fun press(scene: ImageComposeScene, text: String) {
        buttonAction(scene, text)()
        draw(scene)
    }

    private fun buttonAction(scene: ImageComposeScene, text: String): () -> Boolean {
        fun find(node: SemanticsNode): SemanticsNode? {
            val values = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            if (text in values && node.config.getOrNull(SemanticsActions.OnClick) != null) return node
            return node.children.firstNotNullOfOrNull(::find)
        }
        draw(scene)
        val key = scene.semanticsOwners.reversed().firstNotNullOfOrNull { find(it.rootSemanticsNode) }
        return checkNotNull(key) { "Не найдено «$text»" }.config[SemanticsActions.OnClick].action!!
    }

    private fun shot(scene: ImageComposeScene, name: String) {
        draw(scene)
        scene.render().use { image ->
            val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
            File("build/expert-ui-review").apply { mkdirs() }.resolve("$name.png").writeBytes(bytes)
            recordFrame("$name.png", scene)
        }
    }
}
