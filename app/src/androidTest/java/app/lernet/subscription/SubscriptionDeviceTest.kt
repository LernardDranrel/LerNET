package app.lernet.subscription

import android.os.Build
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import app.lernet.BuildConfig
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.FolderRemoval
import app.lernet.config.net.RemoteTextFetcher
import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.parse.ImportPlan
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.subscription.SubscriptionBook
import app.lernet.settings.SettingsStore
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** The JDK of the desktop and of Robolectric has APIs that the Android runtime may not expose. */
class SubscriptionDeviceTest {
    @Test fun scheduleSurvivesAColdReaderAndErasingTheSourceClearsItsLocalSecret(): Unit = runBlocking {
        assumeTrue(BuildConfig.APPLICATION_ID == "app.lernet.preview.studio")
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedTun") == "LerNetReview33")
        check(Build.HARDWARE in setOf("ranchu", "goldfish") && Build.SUPPORTED_ABIS.first() == "x86_64")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = Files.createTempDirectory(app.cacheDir.toPath(), "feed-").toFile()
        val file = File(directory, "subscriptions.json")
        val url = "https://feed.example.test/PRIVATE"
        val calls = AtomicInteger()
        val data = ImportCoordinator { address, _ ->
            check(address == url)
            val index = calls.incrementAndGet()
            RemoteTextFetcher.Result.Ok(
                "trojan://PRIVATE@127.0.0.1:310$index#Alpha",
                "text/plain", mapOf("profile-update-interval" to "6")
            )
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val db = Room.inMemoryDatabaseBuilder(app, LerNetDatabase::class.java).build()
        try {
            val writes = Mutex()
            val repo = ConfigRepository(
                db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(),
                db.groupMemberDao(), database = db
            )
            val settings = SettingsStore(
                PreferenceDataStoreFactory.create(scope = scope) {
                    File(directory, "source.preferences_pb")
                }
            )
            fun service() = SubscriptionAutoRefresh(data, repo, settings, file, writes)
            val first = service()
            val plan = first.download(requireNotNull(ImportPlan.review(url)))
            assertTrue(plan.inspection.remote && plan.ready != null)
            val installed = first.install(plan, DnsPolicy.TUNNEL)
            val id = installed.ids.single()
            assertTrue(repo.subscriptions.configs(url).single().outbounds.single().singBoxJson.contains("3101"))
            // Exercise the file access directly so a swallowed LinkageError cannot pass this test.
            first.schedule(url, 0)
            assertNull(installed.notice)
            val second = service()
            val initial = requireNotNull(second.entry(url))
            assertTrue(initial.manualOnly)
            assertEquals(6, initial.intervalHours)
            assertEquals(1, initial.history.single().added)
            assertFalse(initial.toString().contains("PRIVATE"))
            second.refreshDue()
            assertEquals(1, calls.get())
            assertTrue(second.refresh(url).contains("обновлена"))
            val updated = repo.subscriptions.configs(url).single()
            assertEquals(id, updated.id)
            assertTrue(updated.outbounds.single().singBoxJson.contains("3102"))
            val newReader = SubscriptionBook(file.toPath())
            assertTrue(newReader.entry(url)!!.manualOnly)
            assertEquals(1, newReader.entry(url)!!.history.first().changed)
            val group = repo.groups.first().single()
            settings.setActiveProfile(id, group.id)
            writes.withLock { assertTrue(second.removeLocked(FolderRemoval(group)).removed) }
            assertNull(settings.settings.first().selectedFolderId)
            assertNull(settings.settings.first().activeProfileId)
            assertTrue(repo.subscriptions.urls().isEmpty())
            assertNull(newReader.entry(url))
            assertFalse(file.readText().contains("PRIVATE"))
            assertTrue(directory.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
            assertEquals(2, calls.get())
        } finally {
            scope.coroutineContext[Job]?.cancelAndJoin()
            db.close()
            directory.listFiles().orEmpty().filter { it.isFile }.forEach { it.delete() }
            directory.delete()
        }
    }
}
