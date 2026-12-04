package app.lernet.desktop

import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.config.transfer.TransferRule
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionCodec
import app.lernet.routing.ConditionKind
import app.lernet.routing.RuleConditions
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.QuickSwitch
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

/** These tests reject the config before launching any executable or touching the device network. */
class DesktopConnectionTest {
    @Test fun quickSelectionUsesThePersistedFolderPolicyAndRejectsRemovedSources() = kotlinx.coroutines.runBlocking {
        val store = DesktopStore(Files.createTempDirectory("lernet-quick-sources"))
        val imported = DesktopTransfer.merge(StoredState(), androidArchive())
        val member = imported.profiles.single()
        val folder = imported.groups.single()
        store.save(imported.copy(selectedProfileId = member.id, selectedFolderId = null, mode = "PROXY"))
        DesktopController(store).use { controller ->
            assertEquals(app.lernet.engine.policy.QuickResult.Current, controller.quickSelect(member.id, false))
            assertEquals(app.lernet.engine.policy.QuickResult.Selected, controller.quickSelect(folder.id, true))
            assertEquals(folder.id, store.load().selectedFolderId)
            assertEquals(app.lernet.engine.policy.QuickResult.Current, controller.quickSelect(folder.id, true))
            assertTrue(controller.quickSelect("removed", false) is app.lernet.engine.policy.QuickResult.Refused)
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
        store.save(state.copy(profiles = listOf(primary, reserve), rules = emptyList(),
            selectedProfileId = primary.id, mode = "PROXY", crashGuard = false))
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
        DesktopController(store, process = process, readDiagnostics = { CoreDiagnostics() },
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
            }).use { controller ->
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
                returnOld.countDown(); returnTarget.countDown()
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
        store.save(saved.copy(profiles = listOf(main, target, vpn), selectedProfileId = main.id, rules = emptyList(),
            mode = "PROXY", crashGuard = false))
        val atPreparation = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val count = AtomicInteger()
        val starts = AtomicInteger()
        val process = WindowsBoxProcess(dir, { _, _ ->
            val n = starts.incrementAndGet()
            WindowsSimpleRestorationTest.FakeProcess().also { if (n == 3) it.exit() }
        }, { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0)
        DesktopController(store, process = process, coreExecutable = {
            if (count.incrementAndGet() == 2) { atPreparation.countDown(); check(resume.await(15, TimeUnit.SECONDS)) }
            it.resolve("controlled.exe")
        }, readDiagnostics = { CoreDiagnostics() }, measureTunnel = { _, _, _ -> TunnelHealthResult(latencyMs = 10) }).use { controller ->
            suspend fun launched() = withTimeout(8_000) {
                while (controller.runningProfileId() == null || controller.state.value.busy) delay(15)
            }
            try {
                controller.connect(); launched()
                val elevation = WindowsElevation.overrideForTests
                try {
                    WindowsElevation.overrideForTests = false
                    val refused = controller.quickSelect(vpn.id, false) as QuickResult.Refused
                    assertTrue(refused.reason.contains("права администратора"))
                    assertEquals(main.id, controller.runningProfileId())
                    assertEquals(main.id, store.load().selectedProfileId)
                    assertEquals(1, count.get())
                } finally { WindowsElevation.overrideForTests = elevation }
                val choice = async(Dispatchers.Default) { controller.quickSelect(target.id, false) }
                check(atPreparation.await(8, TimeUnit.SECONDS))
                controller.disconnect()
                assertEquals(QuickResult.Refused("Сеанс остановлен."), withTimeout(2_000) { choice.await() })
                resume.countDown()
                withTimeout(8_000) { while (controller.state.value.busy) delay(15) }
                assertEquals(1, starts.get())
                controller.connect(); launched()
                val result = withTimeout(8_000) { controller.quickSelect(main.id, false) }
                assertTrue(result.toString(), (result as QuickResult.Refused).reason.contains("Ядро завершило работу"))
                assertEquals(3, starts.get())
            } finally { resume.countDown(); controller.disconnect() }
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

    private fun androidArchive(structured: Boolean = true): String = TransferCodec.encode(TransferBundle(
        scope = "group",
        groups = listOf(TransferGroup("g", "Imported folder", listOf("p"))),
        profiles = listOf(TransferProfile("p", "Imported profile", "test",
            listOf(TransferOutbound("o", "proxy", "direct", """{"type":"direct","tag":"proxy"}""")), "o")),
        rules = listOf(TransferRule("app", "grp_g", sortIndex = 0, action = "proxy", title = "Telegram",
            apps = listOf("org.example.messenger"),
            blocksJson = if (structured) ConditionCodec.encode(RuleConditions(blocks = listOf(
                ConditionBlock(ConditionKind.APP, listOf("org.example.messenger"))
            ))) else "")),
    ))

    @Test fun invalidActiveRuleShowsStartupErrorAndWritesJournal() {
        val directory = Files.createTempDirectory("lernet-import-connection")
        val store = DesktopStore(directory)
        // Validation stops the start before the core is installed or launched (a Windows exe cannot run here anyway).
        val imported = DesktopTransfer.merge(StoredState(), androidArchive())
        val saved = imported.copy(rules = imported.rules.map { rule -> rule.copy(apps = emptyList(), domains = listOf("invalid domain"),
            blocksJson = ConditionCodec.encode(RuleConditions(blocks = listOf(
                ConditionBlock(ConditionKind.DOMAIN, listOf("invalid domain"))
            )))) })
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
            assertEquals(saved.rules, store.load().rules)
            controller.duplicateProfile(saved.profiles.single().id)
            val backup = store.load().profiles.single { it.id != saved.profiles.single().id }
            val refused = kotlinx.coroutines.runBlocking { controller.quickSelect(backup.id, false) }
            assertTrue(refused is app.lernet.engine.policy.QuickResult.Refused)
            assertEquals(backup.id, store.load().selectedProfileId)
            assertNull(controller.runningProfileId())
            assertFalse(Files.exists(directory.resolve("active.json")))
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
        val child = root.copy(id = "child", parentId = root.id, title = "Child", apps = emptyList(),
            blocksJson = "", domains = listOf("example.com"))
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
        val rule = imported.rules.single().copy(apps = emptyList(), blocksJson = ConditionCodec.encode(
            RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.APP)))
        ))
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
