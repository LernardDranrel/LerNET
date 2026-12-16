package app.lernet.desktop

import app.lernet.config.transfer.TransferCodec
import app.lernet.engine.policy.QuickResult
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionCodec
import app.lernet.routing.ConditionKind
import app.lernet.routing.RuleConditions
import java.nio.file.Files
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopPortableRulesTest : DesktopConnectionFixture() {
    @Test fun copyingProfileNeverPromotesDisconnectedRulesToRoot() {
        val store = DesktopStore(Files.createTempDirectory("lernet-copy-orphans"))
        val imported = DesktopTransfer.merge(StoredState(), androidArchive())
        val profile = imported.profiles.single()
        val loose = imported.rules.single().copy(profileId = profile.id, parentId = "orphan")
        val child = loose.copy(id = "child", parentId = loose.id)
        store.save(imported.copy(rules = listOf(loose, child)))
        val controller = DesktopController(store)
        try {
            controller.library.duplicateProfile(profile.id)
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
            controller.library.duplicateProfile(saved.profiles.single().id)
            val backup = store.load().profiles.single { it.id != saved.profiles.single().id }
            val refused = runBlocking { controller.choices.quickSelect(backup.id, false) }
            assertTrue(refused is QuickResult.Refused)
            assertEquals(backup.id, store.load().selectedProfileId)
            assertNull(controller.liveSession.runningProfileId())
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
            val preview = controller.assembly.preview()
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
            val preview = controller.assembly.preview()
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
            assertTrue(controller.assembly.preview().isValid)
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
            val preview = controller.assembly.preview()
            assertTrue(preview.isValid)
            assertTrue(preview.notes.any { it.contains("неактивны") })
        } finally {
            controller.close()
        }
    }
}
