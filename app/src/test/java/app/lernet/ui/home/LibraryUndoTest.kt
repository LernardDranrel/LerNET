package app.lernet.ui.home

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.repo.RouteOwners
import app.lernet.config.transfer.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class LibraryUndoTest {
    @Test fun undoRestoresInheritedRulesAndPreservesOtherFolderEdits() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        try {
            val repo = ConfigRepository(db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(), db.groupMemberDao(), database = db)
            fun profile(id: String) = TransferProfile(id, id, "JSON_PASTE", listOf(TransferOutbound("o$id", "proxy", "socks",
                """{"type":"socks","tag":"proxy","server":"example.invalid","server_port":1080}""")), "o$id")
            val folder = "work"
            val owner = RouteOwners.group(folder)
            repo.restoreTransferExact(TransferBundle(scope = "all", profiles = listOf("a", "b", "c", "extra").map(::profile),
                groups = listOf(TransferGroup(folder, "Работа", listOf("a", "b", "c"), true)),
                rules = listOf(TransferRule("office", owner, sortIndex = 0, action = "direct", domainSuffixes = listOf("office.example")))))
            val deletion = requireNotNull(repo.deleteForUndo("b"))
            assertNull(repo.getProfile("b"))
            repo.replaceAllMemberships(listOf(repo.groups.first().single().copy(profileIds = listOf("a", "c", "extra"))))
            repo.undoDelete(deletion)
            repo.undoDelete(deletion)
            assertEquals(listOf("a", "b", "c", "extra"), repo.groups.first().single().profileIds)
            assertEquals(owner, repo.routingOwnerForProfile("b").first)
            assertEquals(listOf("office"), repo.listRuleNodes(owner).map { it.id })
            assertEquals("ob", repo.getProfile("b")?.selectedOutboundId)
        } finally { db.close() }
    }
}
