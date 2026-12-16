package app.lernet.ui.config

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lernet.R
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.net.RemoteTextFetcher
import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.ConnectionController
import app.lernet.engine.UnavailableBoxEngine
import app.lernet.review.ProfileEditorFixture as Fixture
import app.lernet.review.recordFrame
import app.lernet.settings.SettingsStore
import app.lernet.subscription.SubscriptionAutoRefresh
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.nav.Dest
import app.lernet.ui.nav.SessionInspectorDrawer
import app.lernet.ui.nav.VpnSectionBar
import app.lernet.ui.nav.WorkspaceFrame
import app.lernet.ui.nav.WorkspaceToolbar
import app.lernet.ui.theme.LerNetTheme
import java.io.File
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.robolectric.Shadows
import org.robolectric.annotation.Config

abstract class ConfigEditorFixture {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    protected fun capture(name: String, dialog: Boolean = false) = ui.runOnIdle {
        val activity = ui.activity.window.decorView
        val view = if (dialog) {
            WindowInspector.getGlobalWindowViews().last {
                it !== activity && it.isShown && it.width > 0 && it.height > 0
            }
        } else {
            activity
        }
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(image))
            recordFrame(name, view)
            val folder = File("build/reports/ui/profile-editor").apply { mkdirs() }
            folder.resolve("$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            image.recycle()
        }
    }

    protected fun awaitState(ready: () -> Boolean) {
        ui.waitUntil(20_000) {
            // The editor debounces preview work on the Android main looper, separately from Compose frames.
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(160))
            ui.mainClock.advanceTimeBy(80)
            ready()
        }
        ui.waitForIdle()
    }

    protected inner class Library(
        subscription: Boolean?,
        scale: Int,
        workspace: Boolean = false,
        dns: String? = null,
        localJson: String? = null,
        original: TransferProfile? = null,
    ) : AutoCloseable {
        private val app = ApplicationProvider.getApplicationContext<Application>()
        private val db = Room.inMemoryDatabaseBuilder(app, LerNetDatabase::class.java).build()
        val repo = ConfigRepository(db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(), db.groupMemberDao(), database = db)
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val requests = AtomicInteger()
        private val id = original?.id ?: Fixture.id
        val vm: ConfigEditorViewModel
        var left = 0
        var openedCopy: String? = null

        init {
            val settings = SettingsStore(app)
            val subscriptions = SubscriptionAutoRefresh(
                ImportCoordinator { url, _ ->
                    require(url == Fixture.url)
                    requests.incrementAndGet()
                    RemoteTextFetcher.Result.Err("Нет ответа")
                },
                repo, settings, app.cacheDir.resolve("editor-multi.json")
            )
            installOriginal(original, subscription, localJson, dns)
            vm = ui.runOnIdle {
                ConfigEditorViewModel(
                    SavedStateHandle(mapOf("profileId" to id)), repo, settings,
                    ConnectionController(UnavailableBoxEngine(), scope), subscriptions
                )
            }
            ui.setContent {
                val current by vm.state.collectAsState()
                LerNetTheme {
                    if (original != null) {
                        ConfigEditorScreen(current, vm::onIntent, {}, {}, vm.events)
                    } else {
                        InstrumentAppearance(scale, true) {
                            val body = @Composable {
                                ConfigEditorScreen(
                                    current, vm::onIntent, { left++ }, { error("Unexpected navigation") }, vm.events,
                                    onOpenCopy = { openedCopy = it }
                                )
                            }
                            if (!workspace) {
                                body()
                            } else {
                                SessionInspectorDrawer("Проверка пути", emptyList(), {}) {
                                    WorkspaceFrame(true, true, header = {
                                        WorkspaceToolbar(false, {}, null, {}, {}, {})
                                    }, footer = { VpnSectionBar(Dest.Config, true) {} }) { body() }
                                }
                            }
                        }
                    }
                }
            }
            awaitState { !state().loading }
        }

        private fun installOriginal(original: TransferProfile?, subscription: Boolean?, localJson: String?, dns: String?) {
            if (original != null) {
                val bundle = TransferBundle(
                    scope = "all", groups = emptyList(),
                    profiles = listOf(original), rules = emptyList(), selectedProfileId = id,
                )
                runBlocking { repo.archives.restoreExact(bundle) }
            } else if (subscription != null && localJson != null) {
                val bundle = Fixture.library(subscription)
                val entry = bundle.profiles.single().copy(
                    outbounds = listOf(TransferOutbound("o1", "main", "hysteria2", localJson)), selectedOutboundId = "o1",
                )
                runBlocking { repo.archives.restoreExact(bundle.copy(profiles = listOf(entry))) }
            } else if (subscription != null && dns != null) {
                val bundle = Fixture.library(subscription)
                runBlocking {
                    repo.archives.restoreExact(
                        bundle.copy(
                            profiles = listOf(
                                bundle.profiles.single().copy(dnsJson = dns, dnsPolicy = "PROFILE")
                            )
                        )
                    )
                }
            } else if (subscription != null) {
                install(subscription)
            }
        }

        fun install(subscription: Boolean) = runBlocking { repo.archives.restoreExact(Fixture.library(subscription)) }
        fun read() = runBlocking { requireNotNull(repo.getProfile(id)) }
        fun all() = runBlocking { db.profileDao().listProfiles() }
        fun state() = vm.state.value
        fun next(tag: String) {
            ui.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()
            ui.waitForIdle()
        }
        fun tap(tag: String) {
            ui.onNodeWithTag(tag).assertIsDisplayed().performClick()
            ui.waitForIdle()
        }
        fun set(tag: String, value: String) {
            ui.onNodeWithTag(tag).performScrollTo().performTextReplacement(value)
            ui.waitForIdle()
        }
        fun back() {
            ui.onNodeWithContentDescription(ui.activity.getString(R.string.back)).performClick()
            ui.waitForIdle()
        }
        fun find(text: String) {
            ui.onNodeWithTag("profile_exit_search").performTextReplacement(text)
            ui.waitForIdle()
        }
        fun choose(number: Int, captureName: String? = null) {
            next("profile_exit_picker")
            find("node-$number.")
            val tag = "profile_exit_$number"
            awaitState { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
            ui.onAllNodesWithText("PRIVATE", substring = true).assertCountEquals(0)
            if (captureName != null) capture(captureName, true)
            tap(tag)
            awaitState { state().exits?.active?.number == number }
        }
        override fun close() {
            scope.cancel()
            db.close()
        }
    }
}
