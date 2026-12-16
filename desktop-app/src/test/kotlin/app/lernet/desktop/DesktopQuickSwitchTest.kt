package app.lernet.desktop

import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.QuickSwitch
import app.lernet.engine.policy.VpnStatus
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopQuickSwitchTest : DesktopConnectionFixture() {
    @Test fun quickSelectionUsesThePersistedFolderPolicyAndRejectsRemovedSources() = runBlocking {
        val store = DesktopStore(Files.createTempDirectory("lernet-quick-sources"))
        val imported = DesktopTransfer.merge(StoredState(), androidArchive())
        val member = imported.profiles.single()
        val folder = imported.groups.single()
        store.save(imported.copy(selectedProfileId = member.id, selectedFolderId = null, mode = "PROXY"))
        DesktopController(store).use { controller ->
            assertEquals(QuickResult.Current, controller.choices.quickSelect(member.id, false))
            assertEquals(QuickResult.Selected, controller.choices.quickSelect(folder.id, true))
            assertEquals(folder.id, store.load().selectedFolderId)
            assertEquals(QuickResult.Current, controller.choices.quickSelect(folder.id, true))
            assertTrue(controller.choices.quickSelect("removed", false) is QuickResult.Refused)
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
                    if (checked.incrementAndGet() == 1) {
                        oldCheck.countDown()
                        check(returnOld.await(25, TimeUnit.SECONDS))
                        TunnelHealthResult(error = "obsolete route", routeConflict = true)
                    } else {
                        targetCheck.countDown()
                        check(returnTarget.await(25, TimeUnit.SECONDS))
                        TunnelHealthResult(latencyMs = 21)
                    }
                },
            ),
        ).use { controller ->
            val picker = QuickSwitch(this)
            val outcomes = mutableListOf<QuickResult>()
            val observer = picker.feedback.mapNotNull { it?.result }.onEach(outcomes::add).launchIn(this)
            try {
                controller.connect()
                check(oldCheck.await(20, TimeUnit.SECONDS))
                picker.pick("Резерв") { controller.choices.quickSelect(reserve.id, false) }
                picker.pick("Резерв") { error("duplicate command") }
                withTimeout(12_000) { while (controller.liveSession.runningProfileId() != reserve.id) delay(15) }
                returnOld.countDown()
                check(withContext(Dispatchers.IO) { targetCheck.await(20, TimeUnit.SECONDS) })
                assertTrue(picker.feedback.value!!.pending)
                returnTarget.countDown()
                withTimeout(8_000) { picker.feedback.first { it?.result == QuickResult.Connected } }
                yield()
                assertEquals(listOf(QuickResult.Connected), outcomes)
                assertEquals(2, launches.get())
                assertEquals(reserve.id, controller.liveSession.runningProfileId())
                assertEquals(QuickResult.Current, controller.choices.quickSelect(reserve.id, false))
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
        DesktopController(
            store,
            process = process,
            runtime = WindowsRuntime(
                readDiagnostics = { CoreDiagnostics() },
                coreExecutable = {
                    if (count.incrementAndGet() == 2) {
                        atPreparation.countDown()
                        check(resume.await(15, TimeUnit.SECONDS))
                    }
                    it.resolve("controlled.exe")
                },
            ),
            checks = WindowsLinkChecks(measureTunnel = { _, _, _ -> TunnelHealthResult(latencyMs = 10) }),
        ).use { controller ->
            suspend fun launched() = withTimeout(8_000) {
                while (controller.liveSession.runningProfileId() == null || controller.state.value.busy) delay(15)
            }
            try {
                controller.connect()
                launched()
                verifyDeniedElevation(controller, store, vpn, main, count)
                val choice = async(Dispatchers.Default) { controller.choices.quickSelect(target.id, false) }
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
                val result = withTimeout(8_000) { controller.choices.quickSelect(main.id, false) }
                assertTrue(result.toString(), (result as QuickResult.Refused).reason.contains("Ядро завершило работу"))
                assertEquals(3, starts.get())
            } finally {
                resume.countDown()
                controller.disconnect()
            }
        }
    }

    private suspend fun verifyDeniedElevation(
        controller: DesktopController,
        store: DesktopStore,
        vpn: StoredProfile,
        main: StoredProfile,
        count: AtomicInteger,
    ) {
        val elevation = WindowsElevation.overrideForTests
        try {
            WindowsElevation.overrideForTests = false
            val refused = controller.choices.quickSelect(vpn.id, false) as QuickResult.Refused
            assertTrue(refused.reason.contains("права администратора"))
            assertEquals(main.id, controller.liveSession.runningProfileId())
            assertEquals(main.id, store.load().selectedProfileId)
            assertEquals(1, count.get())
        } finally {
            WindowsElevation.overrideForTests = elevation
        }
    }
}
