package app.lernet.desktop

import app.lernet.config.policy.PolicyMigration
import app.lernet.config.policy.PolicyWorkspaceCodec
import app.lernet.config.policy.StoredPolicyTemplate
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.config.transfer.RouteScheme
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.config.transfer.TransferRule
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.ui.controls.exchangeScheme
import app.lernet.ui.controls.schemeFileError
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.junit.Assert
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopTransferTest {
    private val group = StoredGroup("group", "Работа", autoSwap = true)
    private val profile = StoredProfile(
        "profile", "VPN", "VLESS",
        listOf(StoredOutbound("out", "proxy", "vless", "{\"type\":\"vless\"}")), "out", groupId = group.id
    )
    private val saved = StoredState(
        groups = listOf(group), profiles = listOf(profile), selectedProfileId = profile.id,
        rules = listOf(
            StoredRule("group-rule", "grp_group", sortIndex = 0, domains = listOf("work.example")),
            StoredRule("profile-rule", profile.id, sortIndex = 0, countries = listOf("ru")),
        ),
        rulePositions = mapOf("group-rule" to RulePosition(100f, 200f)),
    )

    private fun archiveFile(test: suspend (Path) -> Unit) = runBlocking {
        val dir = Files.createTempDirectory("lernet-selected-file-")
        val target = dir.resolve("existing.json")
        try {
            Files.writeString(target, "untouched")
            test(target)
            assertEquals(1L, Files.list(dir).use { it.count() })
        } finally {
            Files.deleteIfExists(target)
            Files.deleteIfExists(dir)
        }
        Unit
    }

    @Test fun fullLibraryArchiveRetainsIndependentExpertTemplatesDraftsAndFolderSelection() = archiveFile { file ->
        val link = "https://sub.example/private"
        val source = saved.copy(
            groups = listOf(group.copy(subscriptionUrl = link)),
            profiles = listOf(profile.copy(subscriptionUrl = link)), selectedFolderId = group.id, proxyPassword = "local-proxy-only"
        )
        val base = PolicyMigration.migrate(TransferCodec.decode(DesktopTransfer.export(source)))
        val extra = StoredPolicyTemplate("copy", "Дома", base.saved, base.saved.copy(revision = 42))
        val current = base.copy(otherTemplates = listOf(extra), draft = base.saved.copy(revision = 71))
        val ui = ExpertUiState(current.saved, current.draft, templateChoices = current.templateChoices)
        val offer = DesktopArchiveOffer(source, visible = ui) { current }
        assertEquals(2, offer.contents!!.templates)
        assertEquals(1, offer.contents.subscriptions)
        assertTrue(link !in offer.toString() && link !in offer.contents.toString())
        offer.write(file, ArchiveOptions(true, true)) { source }
        val raw = Files.readString(file)
        assertTrue("local-proxy-only" !in raw)
        assertEquals(current, PolicyWorkspaceCodec.decode(raw))
        val reviewed = DesktopTransfer.review(source, raw)
        assertTrue(reviewed.workspace)
        assertEquals(2, reviewed.templates)
        assertTrue(reviewed.hasFolderSelection)
        offer.write(file, ArchiveOptions(true, false)) { source }
        val detached = PolicyWorkspaceCodec.decode(Files.readString(file))
        assertEquals(current.otherTemplates, detached.otherTemplates)
        assertEquals(current.draft, detached.draft)
        assertEquals(null, detached.legacy.profiles.single().subscriptionUrl)
        assertEquals(null, detached.legacy.groups.single().subscriptionUrl)
        assertTrue(link !in Files.readString(file))
    }

    @Test fun outstandingExportCannotReplaceAFileAfterSecretOrInactiveTemplateChanges() = archiveFile { file ->
        val base = PolicyMigration.migrate(DesktopTransfer.bundle(saved))
        val extra = StoredPolicyTemplate("copy", "Дома", base.saved)
        val current = base.copy(otherTemplates = listOf(extra))
        val ui = ExpertUiState(current.saved, current.draft, templateChoices = current.templateChoices)
        val options = ArchiveOptions(true, true)
        val changed = saved.copy(
            profiles = listOf(
                profile.copy(
                    outbounds = listOf(
                        profile.outbounds.single().copy(singBoxJson = """{"password":"never-write"}""")
                    )
                )
            )
        )
        suspend fun reject(offer: DesktopArchiveOffer, state: () -> StoredState) {
            val failure = runCatching { offer.write(file, options, state) }.exceptionOrNull()
            assertEquals(ArchiveOptions.CHANGED, failure?.message)
            assertEquals("untouched", Files.readString(file))
        }
        reject(DesktopArchiveOffer(saved, visible = ui) { current }) { changed }
        reject(
            DesktopArchiveOffer(saved, visible = ui) {
                current.copy(otherTemplates = listOf(extra.copy(draft = extra.draft.copy(revision = 44))))
            }
        ) { saved }
        reject(DesktopArchiveOffer(saved, visible = ui) { current.copy(draft = current.draft.copy(revision = 7)) }) { saved }
        reject(DesktopArchiveOffer(saved, visible = ui) { current.copy(legacy = DesktopTransfer.bundle(changed)) }) { saved }
        reject(DesktopArchiveOffer(saved, "missing")) { saved }
        reject(DesktopArchiveOffer(saved)) { saved }
        var state = saved
        reject(
            DesktopArchiveOffer(saved, visible = ui) {
                state = changed
                current
            }
        ) { state }
    }

    @Test fun exportingOnlyOneFolderNeverRequestsTemplatesOrOtherFolders() = archiveFile { file ->
        val other = profile.copy(
            id = "other", name = "other-private", groupId = null, selectedOutboundId = "out-2",
            outbounds = listOf(profile.outbounds.single().copy(id = "out-2"))
        )
        val library = saved.copy(profiles = listOf(profile, other))
        val offer = DesktopArchiveOffer(library, group.id) { error("must not open workspace") }
        val contents = requireNotNull(offer.contents)
        assertEquals(1, contents.profiles)
        assertEquals(group.name, contents.folder)
        assertTrue(!contents.allows(ArchiveOptions(true, true)))
        assertTrue(runCatching { offer.write(file, ArchiveOptions(true, true)) { library } }.isFailure)
        assertEquals("untouched", Files.readString(file))
        offer.write(file, ArchiveOptions(false, false)) { library }
        val raw = Files.readString(file)
        assertTrue("other-private" !in raw)
        assertEquals(TransferCodec.decode(DesktopTransfer.export(library, group.id)), TransferCodec.decode(raw))
        DesktopArchiveOffer(library).write(file, ArchiveOptions(false, true)) { library }
        assertEquals(2, TransferCodec.decode(Files.readString(file)).profiles.size)
    }

    @Test fun repeatedArchiveNeverAbsorbsTheExistingLiveSubscription() {
        val link = "https://sub.example/private"
        val original = saved.copy(
            groups = listOf(group.copy(subscriptionUrl = link)),
            profiles = listOf(profile.copy(subscriptionUrl = link)), selectedFolderId = group.id
        )
        val raw = DesktopTransfer.export(original)
        val review = DesktopTransfer.review(saved, raw)
        assertEquals(1, review.matchingExits)
        assertEquals(1, review.availableSubscriptions)
        val result = DesktopTransfer.merge(original, review.accepted(true))
        assertEquals(2, result.groups.size)
        assertEquals(2, result.profiles.size)
        assertEquals(original.selectedFolderId, result.selectedFolderId)
        assertEquals(group.id, result.groups.single { it.subscriptionUrl == link }.id)
        assertEquals(profile.id, result.profiles.single { it.subscriptionUrl == link }.id)
        assertEquals(result.groups.last().id, result.profiles.last().groupId)
        assertEquals(saved.rules.size * 2, result.rules.size)
    }

    @Test fun anOrdinaryImportKeepsTheOriginalCassetteSlotsAndFolderPriority() {
        val alone = profile.copy(id = "alone", groupId = null, name = "Other")
        val second = profile.copy(id = "second", name = "Priority")
        val mixed = saved.copy(profiles = listOf(profile, alone, second))
        val exported = DesktopTransfer.bundle(mixed)
        // Android stores the order of the library and the priority within a folder separately.
        val incoming = exported.copy(groups = listOf(exported.groups.single().copy(profileIds = listOf("second", "profile"))))
        val restored = DesktopTransfer.merge(StoredState(), incoming)
        assertEquals(listOf("Priority", "Other", "VPN"), restored.profiles.map { it.name })
        assertEquals(restored.profiles.last().id, restored.selectedProfileId)
        assertEquals(3, restored.profiles.map { it.selectedOutboundId }.distinct().size)
        assertEquals(2, restored.rules.size)
        assertEquals(restored.profiles.last().id, restored.rules.single { it.countries.isNotEmpty() }.profileId)
    }

    @Test fun aFolderCopyCannotReorganizeUnrelatedOlderSubscriptions() {
        val old = profile.copy(groupId = null, subscriptionUrl = "https://old.example/feed")
        val base = saved.copy(groups = emptyList(), profiles = listOf(old), rules = emptyList(), rulePositions = emptyMap())
        val imported = DesktopTransfer.merge(base, DesktopTransfer.export(saved, group.id))
        assertEquals(listOf(old), imported.profiles.take(1))
        assertEquals(1, imported.groups.size)
        assertEquals(imported.groups.single().id, imported.profiles.last().groupId)
        assertEquals(base.selectedProfileId, imported.selectedProfileId)
    }

    @Test fun `folder export includes its settings and both routing trees`() {
        val bundle = TransferCodec.decode(DesktopTransfer.export(saved, group.id))
        assertEquals("group", bundle.scope)
        assertTrue(bundle.groups.single().autoSwap)
        assertEquals(setOf("grp_group", "profile"), bundle.rules.map { it.ownerId }.toSet())
        assertEquals(100f, bundle.rules.first { it.id == "group-rule" }.position!!.x)
    }

    @Test fun folderSourceIsRestoredWithNewMemberIdsAndNeverReplacesAnExistingSelection() {
        val archive = DesktopTransfer.export(saved.copy(selectedFolderId = group.id), group.id)
        val fresh = DesktopTransfer.merge(StoredState(), archive)
        assertEquals(fresh.groups.single().id, fresh.selectedFolderId)
        assertEquals(fresh.profiles.single().id, fresh.selectedProfileId)
        assertEquals(fresh.selectedFolderId, fresh.profiles.single().groupId)
        assertEquals(null, DesktopTransfer.merge(saved, archive).selectedFolderId)
    }

    @Test fun `import adds copies without replacing existing profiles or rules`() {
        val archive = DesktopTransfer.export(saved, group.id)
        assertTrue(TransferCodec.isTransfer(archive))
        assertTrue(!TransferCodec.isTransfer("""{"outbounds":[]}"""))
        val merged = DesktopTransfer.merge(saved, archive)
        assertEquals(2, merged.groups.size)
        assertEquals(2, merged.profiles.size)
        assertEquals(4, merged.rules.size)
        assertNotEquals(group.id, merged.groups.last().id)
        assertEquals(merged.groups.last().id, merged.profiles.last().groupId)
        assertTrue(merged.rules.any { it.profileId == "grp_${merged.groups.last().id}" })
        assertEquals(saved.selectedProfileId, merged.selectedProfileId)
    }

    @Test fun replacingASchemeFileValidatesBeforeTouchingTheDestination() {
        val dir = Files.createTempDirectory("lernet-scheme")
        val file = dir.resolve("keep.json")
        val original = RouteScheme.vpn(
            "Лаборатория",
            listOf(
                TransferRule("edge", "own", sortIndex = 0, action = "direct")
            ),
            emptyMap()
        )
        exchangeScheme(file, original)
        assertEquals(original, exchangeScheme(file, null))
        val bad = original.copy(layout = mapOf("rule:unknown" to PolicyCanvasPoint(0f, 0f)))
        Assert.assertThrows(IllegalArgumentException::class.java) {
            exchangeScheme(file, bad)
        }
        assertEquals(original.encode(), Files.readString(file))
        assertEquals(1L, Files.list(dir).use { it.count() })
        val replacement = original.copy(title = "Замена")
        exchangeScheme(file, replacement)
        assertEquals(replacement, exchangeScheme(file, null))
        val message = IOException("fake-private-path").schemeFileError(false)
        assertTrue("fake-private" !in message)
    }

    @Test fun androidPinsWinOverPixelsAndResetNeverRevivesThem() {
        val layout = """{"pin:rule:group-rule":{"x":42,"y":33},"pin:node-root":{"x":-3,"y":4},""" +
            """"axis":{"x":1,"y":0},"node-root":{"x":100,"y":300},""" +
            """"rule:group-rule":{"x":333,"y":999},"pipe:Сервис":{"x":22,"y":11}}"""
        val original = saved.copy(groups = listOf(group.copy(canvasLayout = layout)))
        val owner = "grp_group"
        val current = VpnRuleLayout.read(original, owner)
        assertEquals(42f, current.getValue("group-rule").x)
        assertEquals(-3f, current.getValue("root").x)
        val copy = DesktopTransfer.merge(StoredState(), DesktopTransfer.export(original))
        val id = copy.rules.single { it.profileId == "grp_" + copy.groups.single().id }.id
        assertEquals(42f, VpnRuleLayout.read(copy, "grp_" + copy.groups.single().id).getValue(id).x)
        assertEquals(42f, copy.rulePositions.getValue(id).x)
        val moved = VpnRuleLayout.write(original, owner, current.mapValues { (_, p) -> p.copy(x = p.x + 5) })
        assertEquals(47f, TransferCodec.pointInLayout(moved.groups.single().canvasLayout, "group-rule")!!.x)
        val reset = VpnRuleLayout.write(moved, owner, emptyMap())
        assertTrue(reset.groups.single().canvasLayout!!.contains("pipe:Сервис"))
        assertTrue(!reset.groups.single().canvasLayout!!.contains("pin:"))
        assertTrue(VpnRuleLayout.read(reset, owner).isEmpty())
    }

    @Test fun windowsDragRetainsItsVisibleOffsetAfterCloseCopyAndImportOnDifferentlySizedBoards() {
        val point = PolicyCanvasPoint.mounted(600f, 794f, 8f, -4f, swapped = true)
        val shifted = VpnRuleLayout.write(saved, "grp_group", mapOf("group-rule" to point))
        val archive = DesktopTransfer.export(shifted)
        val imported = DesktopTransfer.merge(StoredState(), archive)
        val owner = "grp_" + imported.groups.single().id
        val id = imported.rules.single { it.profileId == owner }.id
        val recovered = VpnRuleLayout.read(imported, owner).getValue(id)
        assertEquals(point, recovered)
        assertEquals(point.shift, imported.rulePositions.getValue(id).shift)
        val json = imported.groups.single().canvasLayout
        assertEquals(point, TransferCodec.pointInLayout(json, id)!!.point())
        assertEquals(point.shift, recovered.displacement(36f, 143f))
        assertEquals(point.shift, recovered.displacement(40f, 368f, swapped = true))
    }

    @Test fun automaticPixelLayoutNeverNailsTheWindowsBoardInPlace() {
        val auto = """{"axis":{"x":1,"y":0},"node-root":{"x":240,"y":120},"rule:group-rule":{"x":385,"y":964}}"""
        val source = saved.copy(groups = listOf(group.copy(canvasLayout = auto)), rulePositions = emptyMap())
        val current = VpnRuleLayout.read(source, "grp_group")
        assertTrue(current.isEmpty())
        val imported = DesktopTransfer.merge(StoredState(), DesktopTransfer.export(source))
        assertTrue(VpnRuleLayout.read(imported, "grp_" + imported.groups.single().id).isEmpty())
    }

    @Test fun `Android folder archive restores routes and canvas positions`() {
        val archive = TransferCodec.encode(
            TransferBundle(
                scope = "group",
                groups = listOf(
                    TransferGroup(
                        "g", "Семья", listOf("p"), true,
                        """{"rule:r":{"x":33,"y":44}}"""
                    )
                ),
                profiles = listOf(
                    TransferProfile(
                        "p", "VPN", "VLESS",
                        listOf(TransferOutbound("o", "proxy", "vless", "{\"type\":\"vless\"}")), "o"
                    )
                ),
                rules = listOf(TransferRule("r", "grp_g", sortIndex = 0, action = "direct", geoip = listOf("ru"))),
            )
        )
        val imported = DesktopTransfer.merge(StoredState(), archive)
        val rule = imported.rules.single()
        assertEquals("DIRECT", rule.action)
        assertEquals("grp_${imported.groups.single().id}", rule.profileId)
        assertEquals(RulePosition(33f, 44f), imported.rulePositions[rule.id])
        assertEquals(33f, TransferCodec.pointInLayout(imported.groups.single().canvasLayout, rule.id)!!.x)
    }

    @Test fun `disconnected branches stay disconnected after export and import`() {
        val loose = saved.rules.last().copy(parentId = "orphan")
        val child = loose.copy(id = "child", parentId = loose.id)
        val state = saved.copy(rules = saved.rules.take(1) + loose + child)
        val imported = DesktopTransfer.merge(StoredState(), DesktopTransfer.export(state))
        val rules = imported.rules.filter { it.profileId == imported.profiles.single().id }
        val parent = rules.single { it.parentId == "orphan" }
        assertEquals(parent.id, rules.single { it.id != parent.id }.parentId)
        val exported = TransferCodec.decode(DesktopTransfer.export(imported))
        assertEquals(1, exported.rules.count { it.parentId == "orphan" })
    }

    @Test fun `external profile ids starting with group prefix are still profiles`() {
        val standalone = profile.copy(id = "grp_standalone", groupId = null)
        val state = StoredState(
            profiles = listOf(standalone),
            rules = listOf(
                saved.rules.last().copy(profileId = standalone.id)
            )
        )
        val imported = DesktopTransfer.merge(StoredState(), DesktopTransfer.export(state))
        assertEquals(imported.profiles.single().id, imported.rules.single().profileId)
    }

    @Test fun `workspace transaction preserves already remapped identities and platform preferences`() {
        val preferences = saved.copy(tunMtu = 1400, healthUrl = "https://health.example/204")
        val bundle = TransferCodec.decode(DesktopTransfer.export(saved))
        val materialized = DesktopTransfer.materializeWorkspace(preferences, bundle)
        assertEquals(bundle.profiles.map { it.id }, materialized.profiles.map { it.id })
        assertEquals(bundle.groups.map { it.id }, materialized.groups.map { it.id })
        assertEquals(bundle.rules.map { it.id }, materialized.rules.map { it.id })
        assertEquals(bundle.profiles.single().selectedOutboundId, materialized.profiles.single().selectedOutboundId)
        assertEquals("grp_group", materialized.rules.first().profileId)
        assertEquals(group.id, materialized.profiles.single().groupId)
        assertEquals(preferences.tunMtu, materialized.tunMtu)
        assertEquals(preferences.healthUrl, materialized.healthUrl)
        assertEquals(saved.rulePositions, materialized.rulePositions)
    }

    @Test fun `invalid workspace references fail before materialization`() {
        val bundle = TransferCodec.decode(DesktopTransfer.export(saved))
        val malformed = bundle.copy(groups = bundle.groups.map { it.copy(profileIds = listOf("missing-profile")) })
        val failure = runCatching { DesktopTransfer.materializeWorkspace(saved, malformed) }
        assertTrue(failure.isFailure)
        assertEquals("profile", saved.profiles.single().id)
    }
}
