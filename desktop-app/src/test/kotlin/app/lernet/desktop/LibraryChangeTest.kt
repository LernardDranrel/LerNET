package app.lernet.desktop

import app.lernet.config.model.FolderConnection
import app.lernet.config.transfer.TransferCodec
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryChangeTest {
    private val feed = "https://sub.example/fixture"
    private fun profile(id: String, folder: String? = "left") = StoredProfile(
        id, id, "JSON_PASTE",
        listOf("one", "two").map { suffix ->
            StoredOutbound(
                id + suffix, suffix, "socks",
                """{"type":"socks","tag":"$suffix","server":"example.invalid","server_port":1080}"""
            )
        },
        id + "two", groupId = folder,
    )
    private val base = StoredState(
        profiles = listOf(
            profile("a"), profile("b"), profile("c"), profile("d", "right"),
            profile("sub", "remote").copy(subscriptionUrl = feed), profile("tray", null)
        ),
        groups = listOf(
            StoredGroup("left", "Left", true, connection = FolderConnection(countries = mapOf("b" to "NL"))),
            StoredGroup("right", "Right"), StoredGroup("remote", "Remote", subscriptionUrl = feed)
        ),
        selectedProfileId = "b", selectedFolderId = "left",
    )

    @Test fun aFullProbeOnlyMeasuresTheCassetteThatWasReviewed() = runBlocking {
        val dir = Files.createTempDirectory("lernet-probe-confirmation")
        val entered = CountDownLatch(1)
        val reply = CountDownLatch(1)
        val checks = AtomicInteger()
        try {
            val store = DesktopStore(dir)
            store.save(base.copy(mode = "PROXY"))
            DesktopController(
                store,
                checks = WindowsLinkChecks(
                    diagnosticCheck = { _, _ ->
                        checks.incrementAndGet()
                        entered.countDown()
                        check(reply.await(15, TimeUnit.SECONDS))
                        OutboundProbeResult(latencyMs = 42L)
                    },
                ),
            ).use { controller ->
                fun ask() = requireNotNull(
                    controller.choices.selection(
                        controller.state.value.saved, "b", false, controller.tunnel.state.value
                    )
                )
                val old = ask()
                assertTrue(controller.library.rename("b", "Изменение до запуска"))
                controller.probes.full(old)
                assertTrue(controller.state.value.probes.isEmpty())
                assertEquals(0, checks.get())
                val approved = ask()
                controller.probes.full(approved)
                assertTrue(entered.await(15, TimeUnit.SECONDS))
                controller.probes.full(approved)
                assertTrue(controller.library.rename("b", "Изменение во время проверки"))
                reply.countDown()
                val cancelled = withTimeout(15_000L) { controller.state.first { it.probes["b"]?.checking == false } }
                assertNull(cancelled.probes.getValue("b").tunnelLatencyMs)
                assertEquals(1, checks.get())
                controller.probes.full(ask())
                val completed = withTimeout(15_000L) { controller.state.first { it.probes["b"]?.diagnostic == true } }
                assertEquals(42L, completed.probes.getValue("b").tunnelLatencyMs)
                assertEquals(2, checks.get())
            }
        } finally {
            reply.countDown()
            dir.toFile().deleteRecursively()
        }
    }

    @Test fun deletingACassetteRetiresItsProbeEvenWhenUndoneInTheSameSession() {
        val dir = Files.createTempDirectory("lernet-probe-undo")
        try {
            val store = DesktopStore(dir)
            val snapshot = base.copy(
                profiles = base.profiles.map { item ->
                    item.copy(
                        outbounds = item.outbounds.map {
                            it.copy(type = "tuic", singBoxJson = """{"type":"tuic","server":"127.0.0.1","server_port":1}""")
                        }
                    )
                }
            )
            store.save(snapshot)
            DesktopController(store).use { controller ->
                val saved = controller.state.value.saved
                check(saved.profiles.none(EndpointProbe::isTcp))
                controller.probes.check(listOf("a", "c"))
                controller.library.delete(DesktopProfileRemoval(saved.profiles.single { it.id == "a" }, saved))
                assertEquals(setOf("c"), controller.state.value.probes.keys)
                controller.library.undo(requireNotNull(controller.library.undoOffer.value))
                assertTrue(controller.state.value.saved.profiles.any { it.id == "a" })
                assertEquals(setOf("c"), controller.state.value.probes.keys)
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test fun cassetteRemovalOnlyFollowsTheReviewedConfigurationAndPersonalRules() {
        val row = base.profiles.first { it.id == "b" }
        val rules = listOf(StoredRule("private", "b", sortIndex = 0, title = "Дом", domainSuffixes = listOf("home.invalid")))
        val state = base.copy(rules = rules)
        val offer = DesktopProfileRemoval(row, state)
        assertFalse(offer.toString().contains("home.invalid"))
        assertEquals(1, offer.ruleCount)
        assertFalse(offer.matches(base))
        assertFalse(offer.matches(state.copy(rules = rules.map { it.copy(action = "DIRECT") })))
        assertFalse(offer.matches(state.copy(profiles = state.profiles.map { if (it.id == "b") it.copy(groupId = null) else it })))
        assertTrue(offer.matches(state.copy(profiles = state.profiles.filterNot { it.id == "a" })))
    }

    @Test fun undoAfterAnotherEditOnlyRestoresTheCassetteThatWasMoved() {
        val store = DesktopStore(Files.createTempDirectory("lernet-library-order"))
        store.save(base)
        val controller = DesktopController(store)
        try {
            assertTrue(controller.library.dropProfile("b", "d", "right", false))
            assertEquals("a", store.load().selectedProfileId)
            val first = requireNotNull(controller.library.undoOffer.value)
            val moved = store.load()
            assertTrue(moved.groups.first().connection.countries.isEmpty())
            assertEquals("NL", moved.groups[1].connection.countries["b"])
            assertFalse(controller.library.setGroup("b", "remote"))
            assertFalse(controller.library.setGroup("sub", null))
            assertFalse(controller.library.dropProfile("b", "gone", "left", true))
            assertSame(first, controller.library.undoOffer.value)
            controller.library.renameGroup("right", "renamed")
            controller.library.undo(first)
            assertNull(controller.library.undoOffer.value)
            val restored = store.load()
            assertEquals("renamed", restored.groups[1].name)
            assertEquals("b", restored.selectedProfileId)
            assertEquals("NL", restored.groups.first().connection.countries["b"])
            assertEquals(base.profiles.map { it.id }, restored.profiles.map { it.id })
            controller.library.delete(DesktopProfileRemoval(restored.profiles.single { it.id == "b" }, restored))
            val deletion = requireNotNull(controller.library.undoOffer.value)
            controller.library.undo(first)
            controller.library.dismissUndo(first)
            assertSame(deletion, controller.library.undoOffer.value)
            assertFalse("b" in store.load().groups.first().connection.countries)
            controller.choices.select("c")
            controller.library.undo(deletion)
            assertEquals("c", store.load().selectedProfileId)
            assertEquals("NL", store.load().groups.first().connection.countries["b"])
            assertEquals(base.profiles.map { it.id }, store.load().profiles.map { it.id })
            controller.library.undo(deletion)
            assertEquals(base.profiles.size, store.load().profiles.size)
        } finally {
            controller.close()
        }
    }

    @Test fun clonedExitsStayUniqueInTheTransferBundleAndSubscriptionCopiesAreLocal() {
        val next = DesktopLibrary.duplicate(DesktopLibrary.duplicate(base, "b"), "sub")
        val duplicate = next.profiles[2]
        assertEquals("b (копия)", duplicate.name)
        assertEquals("two", duplicate.selectedOutbound?.tag)
        assertEquals("NL", next.groups.first().connection.countries[duplicate.id])
        assertEquals("sub (копия)", next.profiles.last().name)
        assertNull(next.profiles.last().groupId)
        assertNull(next.profiles.last().subscriptionUrl)
        val bundle = TransferCodec.decode(DesktopTransfer.export(next))
        val ids = bundle.profiles.flatMap { it.outbounds }.map { it.id }
        assertEquals(16, ids.distinct().size)
        val restored = DesktopTransfer.materializeWorkspace(StoredState(), bundle)
        assertEquals(next.profiles.map { it.id }, restored.profiles.map { it.id })
        assertEquals(duplicate.selectedOutboundId, restored.profiles[2].selectedOutboundId)
    }

    @Test fun disappearingFolderNeverReappearsOnUndoAndRuleCollisionsDoNotReplaceNewData() {
        val rule = StoredRule("r", "b", sortIndex = 0)
        val deletion = requireNotNull(DesktopLibrary.delete(base.copy(rules = listOf(rule)), "b"))
        val gone = deletion.saved.copy(groups = deletion.saved.groups.drop(1))
        val restored = requireNotNull(deletion.offer.restore(gone))
        assertNull(restored.profiles.first { it.id == "b" }.groupId)
        assertEquals(listOf(rule), restored.rules)
        assertNull(deletion.offer.restore(gone.copy(rules = listOf(rule.copy(profileId = "a")))))
        assertNull(deletion.offer.restore(restored))
        assertNull(DesktopLibrary.delete(base, "sub"))
    }

    @Test fun removingANamedFolderNeverRestoresOverNewOwnershipRoutesOrSelection() {
        val rule = StoredRule("r", "grp_left", sortIndex = 0, title = "Дом")
        val saved = base.copy(rules = listOf(rule), rulePositions = mapOf("r" to RulePosition(11f, 27f)))
        val request = DesktopLibrary.removal(saved, saved.groups.first())
        val deletion = requireNotNull(DesktopLibrary.removeFolder(saved, request))
        val next = deletion.saved
        assertTrue(next.rules.isEmpty())
        assertTrue(next.rulePositions.isEmpty())
        assertNull(next.selectedFolderId)
        assertEquals("b", next.selectedProfileId)
        assertTrue(next.profiles.take(3).all { it.groupId == null })
        assertNull(DesktopLibrary.removeFolder(saved.copy(profiles = saved.profiles.drop(1)), request))
        assertNull(DesktopLibrary.removeFolder(saved, DesktopLibrary.removal(saved, saved.groups.last())))
        assertEquals(saved, deletion.offer.restore(next))
        val updated = next.copy(
            profiles = next.profiles.map { if (it.id == "a") it.copy(name = "Отредактировано") else it },
            selectedProfileId = "d", selectedFolderId = "right"
        )
        val restored = requireNotNull(deletion.offer.restore(updated))
        assertEquals("Отредактировано", restored.profiles.first().name)
        assertEquals("d", restored.selectedProfileId)
        assertEquals("right", restored.selectedFolderId)
        assertEquals(saved.groups, restored.groups)
        assertEquals(saved.rules, restored.rules)
        assertEquals(saved.rulePositions, restored.rulePositions)
        assertNull(deletion.offer.restore(restored))
        assertNull(deletion.offer.restore(next.copy(rules = listOf(rule.copy(profileId = "d")))))
        assertNull(deletion.offer.restore(next.copy(rulePositions = mapOf("r" to RulePosition(0f, 0f)))))
        assertNull(deletion.offer.restore(next.copy(profiles = next.profiles.drop(1))))
        val moved = requireNotNull(DesktopLibrary.drop(next, "b", "d", "right", false))
        assertNull(deletion.offer.restore(moved.saved))
    }

    @Test fun explicitMembershipPriorityOutranksPhysicalRowOrder() {
        val raw = TransferCodec.decode(DesktopTransfer.export(base))
        val reversed = raw.copy(
            groups = raw.groups.map {
                if (it.id == "left") it.copy(profileIds = it.profileIds.reversed()) else it
            }
        )
        val next = DesktopTransfer.materializeWorkspace(StoredState(), reversed)
        assertEquals(listOf("c", "b", "a", "d", "sub", "tray"), next.profiles.map { it.id })
        assertEquals("b", next.selectedProfileId)
        assertEquals(reversed.groups, TransferCodec.decode(DesktopTransfer.export(next)).groups)
    }
}
