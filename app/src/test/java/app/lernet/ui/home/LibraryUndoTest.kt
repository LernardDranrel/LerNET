package app.lernet.ui.home

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.FolderRemoval
import app.lernet.config.parse.ImportPlan
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.repo.ProfileRemoval
import app.lernet.config.repo.RouteOwners
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.config.transfer.TransferRule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class LibraryUndoTest {
    @Test fun importsAndTheirDestinationsCommitTogetherIncludingWhenAnotherRowFails(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        try {
            val repo = ConfigRepository(
                db.profileDao(),
                db.outboundDao(),
                db.ruleNodeDao(),
                db.groupDao(),
                db.groupMemberDao(),
                database = db
            )
            val group = repo.upsertGroup("База")
            val local = requireNotNull(
                ImportPlan.review(
                    """{"type":"socks","tag":"Lab","server":"127.0.0.1","server_port":2033}"""
                )?.ready
            ).drafts.single()
            val source = "https://local.example/sub"
            val remote = local.copy(name = "Источник", subscriptionUrl = source)
            repo.importDrafts(listOf(remote), adoptUrl = source)
            val own = repo.groups.first().single { it.subscriptionUrl == source }
            val first = repo.importDrafts(listOf(local), destinationId = group).single()
            val more = repo.importDrafts(listOf(local.copy(name = "B"), local.copy(name = "C")), destinationId = group)
            suspend fun members() = repo.groups.first().single { it.id == group }.profileIds
            assertEquals(listOf(first) + more, members())
            assertEquals(RouteOwners.group(group), repo.routingOwnerForProfile(first).first)
            val original = repo.profiles.first()
            for ((target, input) in listOf(
                own.id to listOf(local), "gone" to listOf(local), group to listOf(remote),
                group to listOf(local, local.copy(selectedOutboundId = "missing")),
            )) {
                assertTrue(runCatching { repo.importDrafts(input, destinationId = target) }.isFailure)
                assertEquals(original, repo.profiles.first())
                assertEquals(listOf(first) + more, members())
                assertEquals(own, repo.groups.first().single { it.id == own.id })
            }
        } finally {
            db.close()
        }
    }

    @Test fun moveCopyDeleteAndUndoKeepTheLiveOrderLabelsAndRoutingOwner(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        try {
            val repo = ConfigRepository(
                db.profileDao(),
                db.outboundDao(),
                db.ruleNodeDao(),
                db.groupDao(),
                db.groupMemberDao(),
                database = db
            )
            fun profile(id: String) = TransferProfile(
                id, id, "JSON_PASTE",
                listOf(
                    TransferOutbound(
                        "o$id", "proxy", "socks",
                        """{"type":"socks","tag":"proxy","server":"example.invalid","server_port":1080}"""
                    )
                ),
                "o$id"
            )
            val labels = FolderConnection(countries = mapOf("b" to "NL"))
            repo.restoreTransferExact(
                TransferBundle(
                    scope = "all",
                    profiles = listOf("a", "b", "c", "extra", "one", "two").map(::profile),
                    groups = listOf(
                        TransferGroup("left", "Left", listOf("a", "b", "c"), true, connection = labels),
                        TransferGroup("right", "Right", listOf("extra"))
                    ),
                    rules = emptyList()
                )
            )
            suspend fun folder(id: String) = repo.groups.first().single { it.id == id }
            val many = (1..1200).map { "absent-$it" } + listOf("oa", "ob", "ob", "oc")
            val candidates = repo.candidateProfiles(many)
            assertEquals(setOf("oa", "ob", "oc"), candidates.keys)
            assertEquals("b", candidates["ob"]?.id)
            assertTrue(repo.listRuleNodes(RouteOwners.group("left")).isEmpty())
            assertNull(repo.failoverTarget("oextra"))
            assertFalse(requireNotNull(repo.routingOwnerForProfile("b").second).hasRoutes)
            val beforeProbe = repo.exportBundle()
            val (winner, rules) = requireNotNull(repo.failoverTarget("ob"))
            assertEquals("b", winner.id)
            val fallback = rules.single()
            assertTrue(fallback.enabled)
            assertNull(fallback.parentId)
            assertEquals("proxy", fallback.action)
            assertEquals(RouteOwners.group("left"), fallback.profileId)
            assertTrue(repo.listRuleNodes(fallback.profileId).isEmpty())
            assertEquals(beforeProbe, repo.exportBundle())
            assertFalse(requireNotNull(repo.routingOwnerForProfile("b").second).hasRoutes)
            val move = requireNotNull(repo.moveInLibrary("b", "right", 0))
            assertNull(repo.failoverTarget("ob"))
            assertEquals("NL", folder("right").connection.countries["b"])
            assertTrue(folder("left").connection.countries.isEmpty())
            assertEquals(RouteOwners.group("right"), repo.routingOwnerForProfile("b").first)
            repo.renameGroup("left", "renamed")
            repo.attachToFolder("left", listOf("one", "one", "missing", "extra", "b"))
            assertEquals(listOf("a", "c", "one"), folder("left").profileIds)
            assertNull(repo.moveInLibrary("b", "gone", 0))
            assertNotNull(repo.moveInLibrary("b", "left", -1, move))
            assertEquals("renamed", folder("left").name)
            assertEquals(listOf("a", "b", "c", "one"), folder("left").profileIds)
            assertEquals(listOf("extra"), folder("right").profileIds)
            assertTrue(folder("left").autoFailover)
            val copy = requireNotNull(repo.duplicateProfile("b"))
            assertEquals(listOf("a", "b", copy, "c", "one"), folder("left").profileIds)
            assertEquals("NL", folder("left").connection.countries[copy])
            assertNotEquals(repo.getProfile("b")?.selectedOutboundId, repo.getProfile(copy)?.selectedOutboundId)
            val deletion = requireNotNull(repo.deleteForUndo(copy))
            assertFalse(copy in folder("left").connection.countries)
            repo.moveInLibrary("two", "left", 0)
            assertTrue(repo.undoDelete(deletion))
            assertFalse(repo.undoDelete(deletion))
            assertEquals(listOf("two", "a", "b", copy, "c", "one"), folder("left").profileIds)
            assertEquals("NL", folder("left").connection.countries[copy])
            val detached = requireNotNull(repo.moveInLibrary("b", null, 0))
            repo.deleteGroup("left")
            assertNull(repo.moveInLibrary("b", "left", 0, detached))
            assertTrue(repo.groups.first().none { "b" in it.profileIds })
            assertEquals(7, repo.profiles.first().size)
        } finally {
            db.close()
        }
    }

    @Test fun aFolderRemovalChecksMembershipAndUndoPreservesRoutesAndCountryAndRejectsConflicts(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        try {
            val repo = ConfigRepository(
                db.profileDao(),
                db.outboundDao(),
                db.ruleNodeDao(),
                db.groupDao(),
                db.groupMemberDao(),
                database = db
            )
            fun profile(id: String) = TransferProfile(
                id, id, "JSON_PASTE",
                listOf(
                    TransferOutbound(
                        "o$id", "proxy", "socks",
                        """{"type":"socks","tag":"proxy","server":"127.0.0.1","server_port":1}"""
                    )
                ),
                "o$id"
            )
            val labels = FolderConnection(countries = mapOf("b" to "NL"))
            val owner = RouteOwners.group("work")
            repo.restoreTransferExact(
                TransferBundle(
                    scope = "all", profiles = listOf("a", "b", "c", "extra", "one", "two").map(::profile),
                    groups = listOf(
                        TransferGroup("first", "До", emptyList()),
                        TransferGroup("work", "Работа", listOf("c", "b", "a"), true, connection = labels),
                        TransferGroup("last", "После", listOf("extra"))
                    ),
                    rules = listOf(
                        TransferRule(
                            "office", owner, sortIndex = 0, action = "direct",
                            domainSuffixes = listOf("office.example")
                        )
                    )
                )
            )
            val detached = requireNotNull(repo.moveInLibrary("b", null, 0, beforeId = "two"))
            assertEquals(listOf("one", "b", "two"), repo.profiles.first().map { it.id }.filter { it in setOf("one", "b", "two") })
            assertNull(repo.moveInLibrary("c", null, 0, beforeId = "extra"))
            suspend fun work() = repo.groups.first().single { it.id == "work" }
            val stale = FolderRemoval(work())
            assertNotNull(repo.moveInLibrary("b", "work", 0, detached))
            assertNull(repo.removeFolder(stale))
            val original = work()
            val request = FolderRemoval(original)
            val removed = requireNotNull(repo.removeFolder(request))
            assertTrue(removed.canUndo)
            assertEquals("b", repo.routingOwnerForProfile("b").first)
            assertTrue(repo.listRuleNodes(owner).isEmpty())
            repo.renameGroup("last", "Как было")
            repo.renameProfile("a", "Новое имя")
            assertTrue(repo.restoreFolder(removed))
            assertFalse(repo.restoreFolder(removed))
            assertEquals(original, work())
            assertEquals(listOf("first", "work", "last"), repo.groups.first().map { it.id })
            assertEquals("Как было", repo.groups.first().last().name)
            assertEquals("Новое имя", repo.getProfile("a")?.name)
            assertEquals(owner, repo.routingOwnerForProfile("b").first)
            assertEquals(listOf("office"), repo.listRuleNodes(owner).map { it.id })
            val deleting = requireNotNull(repo.removeFolder(request))
            assertNotNull(repo.moveInLibrary("b", "last", 0))
            assertFalse(repo.restoreFolder(deleting))
            assertEquals("last", repo.routingOwnerForProfile("b").second?.id)
            assertTrue(repo.listRuleNodes(owner).isEmpty())
            assertTrue(repo.groups.first().none { it.id == "work" })
        } finally {
            db.close()
        }
    }

    @Test fun profileRemovalChecksTheReviewedRowFolderAndPrivateRulesInTheWriteTransaction() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        try {
            val repo = ConfigRepository(
                db.profileDao(),
                db.outboundDao(),
                db.ruleNodeDao(),
                db.groupDao(),
                db.groupMemberDao(),
                database = db
            )
            val item = TransferProfile(
                "p", "Кассета", "JSON_PASTE",
                listOf(
                    TransferOutbound(
                        "o", "proxy", "socks",
                        """{"type":"socks","tag":"proxy","server":"127.0.0.1","server_port":2033}"""
                    )
                ),
                "o"
            )
            val rule = TransferRule("home", "p", sortIndex = 0, action = "direct", domainSuffixes = listOf("private.example"))
            repo.restoreTransferExact(
                TransferBundle(
                    scope = "all", profiles = listOf(item),
                    groups = listOf(TransferGroup("left", "База", listOf("p"))), rules = listOf(rule)
                )
            )
            suspend fun target() = ProfileRemoval(
                requireNotNull(repo.getProfile("p")),
                repo.groups.first().firstOrNull { "p" in it.profileIds }?.id, repo.listRuleNodes("p")
            )
            val original = target()
            assertFalse(original.toString().contains("private.example"))
            assertNotNull(repo.moveInLibrary("p", null, 0))
            assertNull(repo.deleteForUndo("p", original))
            val moved = target()
            repo.renameProfile("p", "Новая")
            assertNull(repo.deleteForUndo("p", moved))
            val noRules = ProfileRemoval(requireNotNull(repo.getProfile("p")), null, emptyList())
            assertNull(repo.deleteForUndo("p", noRules))
            assertEquals("Новая", repo.getProfile("p")?.name)
            val reviewed = target()
            repo.renameGroup("left", "Другое имя")
            val deleted = requireNotNull(repo.deleteForUndo("p", reviewed))
            assertNull(repo.getProfile("p"))
            assertTrue(repo.undoDelete(deleted))
            assertEquals(listOf("home"), repo.listRuleNodes("p").map { it.id })
        } finally {
            db.close()
        }
    }

    @Test fun undoRestoresInheritedRulesAndPreservesOtherFolderEdits() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        try {
            val repo = ConfigRepository(
                db.profileDao(),
                db.outboundDao(),
                db.ruleNodeDao(),
                db.groupDao(),
                db.groupMemberDao(),
                database = db
            )
            fun profile(id: String) = TransferProfile(
                id, id, "JSON_PASTE",
                listOf(
                    TransferOutbound(
                        "o$id", "proxy", "socks",
                        """{"type":"socks","tag":"proxy","server":"example.invalid","server_port":1080}"""
                    )
                ),
                "o$id"
            )
            val folder = "work"
            val owner = RouteOwners.group(folder)
            repo.restoreTransferExact(
                TransferBundle(
                    scope = "all", profiles = listOf("a", "b", "c", "extra").map(::profile),
                    groups = listOf(TransferGroup(folder, "Работа", listOf("a", "b", "c"), true)),
                    rules = listOf(
                        TransferRule(
                            "office", owner, sortIndex = 0, action = "direct",
                            domainSuffixes = listOf("office.example")
                        )
                    )
                )
            )
            val deletion = requireNotNull(repo.deleteForUndo("b"))
            assertNull(repo.getProfile("b"))
            repo.replaceAllMemberships(listOf(repo.groups.first().single().copy(profileIds = listOf("a", "c", "extra"))))
            repo.undoDelete(deletion)
            repo.undoDelete(deletion)
            assertEquals(listOf("a", "b", "c", "extra"), repo.groups.first().single().profileIds)
            assertEquals(owner, repo.routingOwnerForProfile("b").first)
            assertEquals(listOf("office"), repo.listRuleNodes(owner).map { it.id })
            assertEquals("ob", repo.getProfile("b")?.selectedOutboundId)
        } finally {
            db.close()
        }
    }
}
