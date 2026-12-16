package app.lernet.ui.config

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lernet.R
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.model.ProfileExtensions
import app.lernet.config.model.ServerCertificate
import app.lernet.config.net.RemoteTextFetcher
import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.repo.EditorUpdate
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.ConnectionController
import app.lernet.engine.UnavailableBoxEngine
import app.lernet.engine.compile.DnsDraft
import app.lernet.engine.compile.ProfilePart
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
import app.lernet.ui.nav.WorkspaceVisits
import app.lernet.ui.theme.LerNetTheme
import java.io.File
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w320dp-h700dp-mdpi")
class ConfigEditorFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private fun mountWorkspace() {
        ui.setContent {
            val nav = rememberNavController()
            LerNetTheme {
                InstrumentAppearance(135, true) {
                    NavHost(nav, startDestination = Dest.Home.route) {
                        composable(Dest.Home.route) {}
                        composable(Dest.Settings.route) {}
                        composable(Dest.Config.route) {}
                        composable(Dest.Routes.route) {}
                        composable(Dest.Import.route) {}
                    }
                    val entry by nav.currentBackStackEntryFlow.collectAsState(initial = null)
                    val guard = remember(entry) { WorkspaceVisits(nav, entry) { protection } }
                    SideEffect {
                        host = nav
                        visits = guard
                    }
                    guard.Confirmation()
                }
            }
        }
        ui.waitForIdle()
    }

    private lateinit var visits: WorkspaceVisits
    private lateinit var host: NavHostController
    private var protection: WorkspaceVisits.Protection? = null

    @Test fun queuedDiscardStopsWhenSavingStartsAndNeverExecutesAfterClosingTheWaitMessage() {
        mountWorkspace()
        var arrived = 0
        ui.runOnIdle { visits.open(Dest.Config.of("cassette")) }
        ui.runOnIdle {
            protection = WorkspaceVisits.Protection.CONFIG
            visits.open(Dest.Settings.route) { arrived++ }
        }
        ui.onNodeWithTag("workspace_discard").assertIsDisplayed()
        ui.runOnIdle { protection = WorkspaceVisits.Protection.BUSY }
        ui.onNodeWithTag("workspace_discard").performClick()
        ui.onNodeWithTag("workspace_wait").assertIsDisplayed()
        capture("editor-wait-135", true)
        ui.runOnIdle { protection = null }
        ui.onNodeWithTag("workspace_wait").performClick()
        ui.runOnIdle {
            assertEquals(0, arrived)
            assertEquals(Dest.Config.route, host.currentDestination?.route)
            val old = visits
            visits.open(Dest.Settings.route) { arrived++ }
            old.open(Dest.Home.route, tab = true) { fail("A detached editor cannot navigate") }
            assertEquals(1, arrived)
            assertEquals(Dest.Settings.route, host.currentDestination?.route)
        }
    }

    @Test fun editorInstancesFollowTheirArgumentsEvenWhenTheDestinationTypeStaysTheSame() {
        mountWorkspace()
        for ((target, key) in listOf<Pair<(String) -> String, String>>(
            Dest.Config::of to "profileId", Dest.Routes::of to "profileId", Dest.Import::of to Dest.Import.FOLDER,
        )) {
            ui.runOnIdle { visits.open(target("one")) }
            val first = ui.runOnIdle { requireNotNull(host.currentBackStackEntry) }
            val store = ui.runOnIdle { first.viewModelStore }
            ui.runOnIdle {
                protection = WorkspaceVisits.Protection.CONFIG
                visits.open(target("one"))
            }
            ui.onNodeWithTag("workspace_discard").assertDoesNotExist()
            ui.runOnIdle {
                assertSame(first, host.currentBackStackEntry)
                protection = null
            }
            ui.runOnIdle { visits.open(target("two")) }
            ui.runOnIdle {
                val second = requireNotNull(host.currentBackStackEntry)
                assertEquals("two", second.arguments?.getString(key))
                assertNotSame("Draft for " + target("one") + " was reused for another owner", store, second.viewModelStore)
                assertEquals(Dest.Home.route, host.previousBackStackEntry?.destination?.route)
                visits.open(Dest.Home.route, tab = true)
            }
        }
    }

    private fun capture(name: String, dialog: Boolean = false) = ui.runOnIdle {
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

    private fun awaitState(ready: () -> Boolean) {
        ui.waitUntil(20_000) {
            // The editor debounces preview work on the Android main looper, separately from Compose frames.
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(160))
            ui.mainClock.advanceTimeBy(80)
            ready()
        }
        ui.waitForIdle()
    }

    @Test fun savingUsesThisDraftAndConflictsPreserveBothVersions() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, LerNetDatabase::class.java).build()
        val repo = ConfigRepository(db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(), db.groupMemberDao(), database = db)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = ConnectionController(UnavailableBoxEngine(), scope)
        val settings = SettingsStore(app)
        val subscriptions = SubscriptionAutoRefresh(
            ImportCoordinator { _, _ -> error("Unexpected request") }, repo, settings,
            app.cacheDir.resolve("editor-subscriptions.json")
        )
        val raw = """{"type":"vless","tag":"vpn","server":"node.example","server_port":443,
            "uuid":"00000000-0000-4000-8000-000000000000","tls":{"enabled":true},
            "transport":{"type":"grpc","service_name":"old","idle_timeout":"4m"}}"""
        val original = TransferProfile(
            "work", "Работа", "JSON_PASTE", listOf(TransferOutbound("o", "vpn", "vless", raw)), "o",
            dnsJson = """{"servers":[{"type":"https","tag":"secure","server":"192.0.2.1",""" +
                """"tls":{"server_name":"resolver.example"}}],"final":"secure"}""",
            dnsPolicy = "PROFILE"
        )
        try {
            runBlocking {
                repo.restoreTransferExact(
                    TransferBundle(
                        scope = "all", groups = emptyList(),
                        profiles = listOf(original), rules = emptyList(), selectedProfileId = "work"
                    )
                )
            }
            fun read() = runBlocking { repo.getProfile("work")!! }
            val vm = ui.runOnIdle {
                ConfigEditorViewModel(SavedStateHandle(mapOf("profileId" to "work")), repo, settings, controller, subscriptions)
            }
            fun state() = vm.state.value
            ui.setContent {
                val current by vm.state.collectAsState()
                LerNetTheme { ConfigEditorScreen(current, vm::onIntent, {}, {}, vm.events) }
            }
            fun click(tag: String) {
                ui.onNodeWithTag(tag).performScrollTo().performClick()
                ui.waitForIdle()
            }
            fun type(tag: String, text: String) {
                ui.onNodeWithTag(tag).performScrollTo().performTextReplacement(text)
                ui.waitForIdle()
            }
            fun back() {
                ui.onNodeWithContentDescription(ui.activity.getString(R.string.back)).performClick()
                ui.waitForIdle()
            }
            fun save() {
                ui.onNodeWithTag("profile_save").assertIsDisplayed().performClick()
            }
            awaitState { !state().loading }
            assertFalse(state().missing)
            assertNotNull(state().fullEngineJson.takeIf { it.isNotBlank() })
            assertTrue(runBlocking { repo.exportBundle().rules.isEmpty() })
            click("profile_open_profile-edit")
            ui.onNodeWithTag("profile_path").assertDoesNotExist()
            ui.onNodeWithTag("profile_transport_mode").assertDoesNotExist()
            type("profile_sni", "https://bad.example/")
            save()
            awaitState { state().fieldError == ProfilePart.SNI && !state().previewPending }
            ui.onNodeWithTag("profile_save").assertTextContains(ui.activity.getString(R.string.cfg_check_field, ProfilePart.SNI.title))
            back()
            save()
            ui.onNodeWithTag("profile_sni").assertExists()
            assertTrue(state().fields.isEmpty())
            assertTrue(state().fullEngineJson.isEmpty())
            capture("invalid-tls-320")
            type("profile_sni", "node.example")
            type("profile_service", "NewService")
            back()
            click("profile_changes")
            click("profile_restore_SNI")
            assertEquals(setOf(ProfilePart.SERVICE), state().changes)
            type("profile_name", "Из редактора")
            click("profile_mode_FULL_VPN")
            click("profile_open_dns-editor")
            click("dns_secure_0")
            type("dns_path_0", "/custom-dns")
            capture("dns-https-320")
            back()
            click("profile_open_config-preview")
            awaitState { !state().previewPending }
            ui.onNodeWithTag("profile_full_json").assertDoesNotExist()
            click("profile_copy_json")
            ui.onNodeWithTag("profile_cancel_copy").performClick()
            ui.onNodeWithTag("profile_full_json").assertDoesNotExist()
            assertTrue("NewService" in state().fullEngineJson)
            save()
            awaitState { !state().dirty && !state().saving }
            val stored = read()
            assertEquals("Из редактора", stored.name)
            assertEquals("FULL_VPN", stored.modeOverride)
            assertTrue("NewService" in stored.selectedOutbound()!!.singBoxJson)
            assertFalse("\"path\"" in stored.selectedOutbound()!!.singBoxJson)
            assertTrue("/custom-dns" in stored.dnsJson.orEmpty())
            assertTrue(runBlocking { repo.exportBundle().rules.isEmpty() })
            back()
            type("profile_name", "Черновик")
            runBlocking { repo.renameProfile("work", "Из библиотеки") }
            save()
            awaitState { state().conflict != null && !state().saving }
            assertEquals(setOf(ProfilePart.NAME), state().conflict)
            ui.onNodeWithTag("profile_keep_draft").performClick()
            assertEquals("Из библиотеки", read().name)
            assertEquals("Черновик", state().profileName)
            save()
            awaitState { state().conflict != null && !state().saving }
            ui.onNodeWithTag("profile_reload").performClick()
            awaitState { state().profileName == "Из библиотеки" && !state().dirty }
            ui.onNodeWithTag("profile_save").assertDoesNotExist()
        } finally {
            scope.cancel()
            db.close()
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h360dp-land-mdpi")
    fun aChangedCassetteLeavesRoomForTheEditorInLandscape() = Library(false, 150, workspace = true).use {
        with(it) {
            ui.onNodeWithTag("workspace_joined").assertIsDisplayed()
            ui.onNodeWithTag("workspace_library").assertIsDisplayed()
            ui.onNodeWithTag("workspace_footer").assertIsDisplayed()
            choose(120)
            awaitState { !state().previewPending }
            ui.onNodeWithTag("profile_save").assertIsDisplayed().assertIsEnabled()
            val viewport = ui.onNodeWithTag("profile_body").fetchSemanticsNode().boundsInWindow
            assertTrue("The form lost its viewport: $viewport", viewport.height >= 115)
            ui.onNodeWithTag("profile_exit_picker").assertIsDisplayed()
            capture("editor-changed-land-150")
            ui.onNodeWithTag("session_inspector").assertIsDisplayed().performClick()
            ui.waitForIdle()
            ui.onNodeWithTag("inspector_close").assertIsDisplayed()
            ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
            ui.waitForIdle()
            ui.onNodeWithTag("inspector_close").assertDoesNotExist()
            ui.onNodeWithTag("profile_discard").assertDoesNotExist()
            ui.onNodeWithTag("profile_save").assertIsDisplayed().assertIsEnabled()
            assertTrue(state().dirty)
            assertEquals(120, state().exits!!.active.number)
            next("profile_open_dns-editor")
            next("profile_dns_PROFILE")
            tap("profile_dns_confirm")
            next("dns_add_server")
            set("host_address", "second.example")
            next("dns_add_group")
            capture("editor-group-land-150", true)
            tap("dns_group_cancel")
            tap("profile_save")
            awaitState { !state().dirty && !state().saving }
            assertEquals("o120", read().selectedOutboundId)
            assertEquals(2, DnsDraft.read(read().dnsJson).size)
        }
    }

    private inner class Library(
        subscription: Boolean?,
        scale: Int,
        workspace: Boolean = false,
        dns: String? = null,
        localJson: String? = null,
    ) : AutoCloseable {
        private val app = ApplicationProvider.getApplicationContext<Application>()
        private val db = Room.inMemoryDatabaseBuilder(app, LerNetDatabase::class.java).build()
        val repo = ConfigRepository(db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(), db.groupMemberDao(), database = db)
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val requests = AtomicInteger()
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
            if (subscription != null && localJson != null) {
                val bundle = Fixture.library(subscription)
                val entry = bundle.profiles.single().copy(
                    outbounds = listOf(TransferOutbound("o1", "main", "hysteria2", localJson)), selectedOutboundId = "o1",
                )
                runBlocking { repo.restoreTransferExact(bundle.copy(profiles = listOf(entry))) }
            } else if (subscription != null && dns != null) {
                val bundle = Fixture.library(subscription)
                runBlocking {
                    repo.restoreTransferExact(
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
            vm = ui.runOnIdle {
                ConfigEditorViewModel(
                    SavedStateHandle(mapOf("profileId" to Fixture.id)), repo, settings,
                    ConnectionController(UnavailableBoxEngine(), scope), subscriptions
                )
            }
            ui.setContent {
                val current by vm.state.collectAsState()
                LerNetTheme {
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
            awaitState { !state().loading }
        }

        fun install(subscription: Boolean) = runBlocking { repo.restoreTransferExact(Fixture.library(subscription)) }
        fun read() = runBlocking { requireNotNull(repo.getProfile(Fixture.id)) }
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

    @Test fun aChangedRuleRefreshesThePreviewWithoutWritingTheDraft() = Library(false, 150).use {
        with(it) {
            val original = read()
            set("profile_name", "Из редактора")
            next("profile_open_config-preview")
            awaitState { !state().previewPending }
            val shown = state().fullEngineJson
            runBlocking {
                val current = requireNotNull(repo.profileRoutes(original.id))
                val loaded = repo.openEditedRoutes(current.owner)
                repo.saveEditedRoutes(loaded, current.effective.map { it.copy(action = "direct") }, "{}")
            }
            tap("profile_save")
            awaitState { state().pathReview != null && !state().busy }
            val review = requireNotNull(state().pathReview)
            assertEquals(listOf("Правила маршрутов"), review.reasons)
            assertEquals(original.name, read().name)
            assertEquals("Из редактора", state().profileName)
            assertTrue(state().dirty)
            assertTrue(state().fullEngineJson.isNotBlank() && state().fullEngineJson != shown)
            ui.onNodeWithTag("profile_delta_OTHERWISE").assertIsDisplayed().assertTextContains("Через выход → Напрямую")
            capture("editor-path-review-150", true)
            ui.runOnIdle { vm.onIntent(ConfigEditorIntent.Save) }
            assertFalse(state().saving)
            tap("profile_inspect_path")
            next("profile_copy_json")
            tap("profile_cancel_copy")
            tap("profile_save")
            awaitState { !state().dirty && !state().busy }
            assertEquals("Из редактора", read().name)
            assertEquals("direct", runBlocking { repo.profileRoutes(original.id) }?.effective?.single()?.action)
        }
    }

    @Test fun anUpdatedSubscriptionPathOpensTheReviewedExitWithoutCopyingCredentials() = Library(true, 150).use {
        with(it) {
            val original = read()
            choose(2)
            awaitState { !state().previewPending }
            runBlocking {
                val current = requireNotNull(repo.profileRoutes(original.id))
                val loaded = repo.openEditedRoutes(current.owner)
                repo.saveEditedRoutes(loaded, current.effective.map { it.copy(action = "direct") }, "{}")
            }
            tap("profile_save")
            awaitState { state().pathReview != null && !state().busy }
            tap("profile_inspect_path")
            ui.onNodeWithTag("profile_subscription_preview").assertIsDisplayed().assertTextContains("Подписка · выход №2")
            ui.onNodeWithTag("profile_copy_json").assertDoesNotExist()
            ui.onNodeWithTag("cfg-subscription-copy").assertDoesNotExist()
            ui.onAllNodesWithText("PRIVATE", substring = true).assertCountEquals(0)
            ui.onNodeWithTag("effective_OTHERWISE").assertIsDisplayed()
            capture("editor-path-provider-150")
            next("effective_OTHERWISE")
            ui.onNodeWithText("Так пойдёт трафик", substring = true).assertExists()
            next("effective_OTHERWISE")
            ui.onNodeWithTag("effective_FINGERPRINT").performScrollTo().assertIsDisplayed()
            capture("editor-path-provider-server-150")
            assertEquals(original.selectedOutboundId, read().selectedOutboundId)
            back()
            ui.onNodeWithTag("cfg-subscription-copy").assertIsNotEnabled()
            tap("profile_save")
            awaitState { !state().dirty && !state().busy }
            assertEquals("o2", read().selectedOutboundId)
            assertEquals(original.outbounds, read().outbounds)
            assertEquals(0, requests.get())
        }
    }

    @Test fun anOutsideRenameAndMyExitEditsCanBeReviewedTogetherBeforeSaving() = Library(false, 150).use {
        with(it) {
            val original = read()
            next("profile_open_profile-edit")
            set("profile_service", "Primary")
            choose(2)
            set("profile_path", "/backup")
            back()
            runBlocking { repo.renameProfile(original.id, "Из библиотеки") }
            tap("profile_save")
            awaitState { !state().busy && state().review != null }
            val earlier = requireNotNull(state().review)
            capture("editor-merge-150", true)
            tap("profile_keep_draft")
            tap("profile_save")
            awaitState { !state().busy && state().review != null }
            ui.runOnIdle { vm.onIntent(ConfigEditorIntent.Answer.Reload(earlier)) }
            tap("profile_merge")
            awaitState { !state().previewPending && state().review == null }
            assertEquals("Из библиотеки", state().profileName)
            assertFalse(ProfilePart.NAME in state().changes)
            assertEquals(original.outbounds, read().outbounds)
            assertEquals("o1", read().selectedOutboundId)
            assertEquals("o2", state().exits!!.source.outboundId)
            assertTrue("/backup" in state().fullEngineJson)
            assertEquals(setOf(ProfilePart.SERVICE), state().exits!!.edits.single().parts)
            tap("profile_save")
            awaitState { !state().busy && !state().dirty }
            val saved = read()
            assertEquals("Из библиотеки", saved.name)
            assertEquals("o2", saved.selectedOutboundId)
            assertTrue("Primary" in saved.outbounds.first().singBoxJson)
            assertTrue("/backup" in saved.selectedOutbound()!!.singBoxJson)
        }
    }

    @Test fun takingOneNameDoesNotAuthorizeWritingOverAThirdName() = Library(false, 150).use {
        with(it) {
            val id = read().id
            set("profile_name", "Из редактора")
            next("profile_mode_FULL_VPN")
            runBlocking { repo.renameProfile(id, "Дом") }
            tap("profile_save")
            awaitState { state().review != null && !state().busy }
            ui.onNodeWithTag("profile_merge").assertIsNotEnabled()
            val shown = requireNotNull(state().review)
            ui.runOnIdle { vm.onIntent(ConfigEditorIntent.Answer.Combine(shown, emptyMap())) }
            assertTrue(state().review === shown)
            next("profile_merge_NAME_DRAFT")
            capture("editor-merge-choice-150", true)
            runBlocking { repo.renameProfile(id, "Второе имя") }
            tap("profile_merge")
            awaitState { state().review == null && !state().previewPending }
            assertEquals("Из редактора", state().profileName)
            assertEquals("Второе имя", read().name)
            tap("profile_save")
            awaitState { state().review != null && !state().busy }
            ui.onNodeWithTag("profile_merge").assertIsNotEnabled()
            next("profile_merge_NAME_LIBRARY")
            tap("profile_merge")
            awaitState { state().review == null && !state().previewPending }
            assertEquals(setOf(ProfilePart.RUN_MODE), state().changes)
            assertEquals("Второе имя", state().profileName)
            tap("profile_save")
            awaitState { !state().dirty && !state().busy }
            assertEquals("FULL_VPN", read().modeOverride)
            assertEquals("Второе имя", read().name)
        }
    }

    @Test fun aLegacyInsecureServerAcceptsAPastedCertificateWithUndoAndAnHonestPreview() {
        val raw = """{"type":"hysteria2","tag":"main","server":"one.example","server_port":443,
            "password":"PRIVATE","tls":{"enabled":true,"insecure":true}}"""
        Library(false, 150, localJson = raw).use {
            with(it) {
                next("profile_open_profile-edit")
                ui.onNodeWithTag("profile_certificate_status").assertTextContains("отключена", substring = true)
                next("profile_enable_trust")
                awaitState { !state().previewPending && state().dirty }
                assertFalse("insecure" in state().fullEngineJson)
                back()
                next("profile_changes")
                next("profile_restore_CERTIFICATE")
                awaitState { !state().dirty }
                next("profile_open_profile-edit")
                next("profile_set_pin")
                set("profile_pin_digest", "A8:09")
                ui.onNodeWithTag("profile_apply_pin").assertIsNotEnabled()
                capture("editor-pin-incomplete-150", true)
                val hash = "a809".repeat(16)
                set("profile_pin_digest", hash.uppercase().chunked(2).joinToString(":"))
                next("profile_pin_chain")
                capture("editor-pin-150", true)
                tap("profile_apply_pin")
                awaitState { !state().previewPending && hash in state().fullEngineJson }
                assertFalse("insecure" in state().fullEngineJson)
                assertEquals(raw, read().outbounds.single().singBoxJson)
                ui.onNodeWithTag("profile_certificate_status").assertTextContains("только отпечаток", substring = true)
                tap("profile_save")
                awaitState { !state().dirty && !state().saving }
                val saved = read().outbounds.single().singBoxJson
                assertTrue(hash in saved && "PRIVATE" in saved)
                assertEquals(ServerCertificate.Check.PIN_ONLY, ServerCertificate.read(saved)?.check)
            }
        }
    }

    @Test fun providerPinIsInspectableWithoutAWritePathOrARequest() {
        val hash = "a809".repeat(16)
        val raw = """{"type":"hysteria2","tag":"main","server":"one.example","server_port":443,
            "password":"PRIVATE","tls":{"enabled":true},"lernet_certificate":{"sha256":"$hash","pin_only":false}}"""
        Library(true, 125, localJson = raw).use {
            with(it) {
                ui.onNodeWithTag("profile_set_pin").assertDoesNotExist()
                ui.onNodeWithTag("profile_read_pin").assertDoesNotExist()
                next("profile_view_pin")
                ui.onNodeWithTag("profile_read_pin").performScrollTo().assertTextContains(
                    List(4) { "A809A809 A809A809" }.joinToString("\n"),
                )
                capture("editor-provider-pin-125")
                next("profile_view_pin")
                ui.onNodeWithTag("profile_read_pin").assertDoesNotExist()
                assertEquals(raw, read().outbounds.single().singBoxJson)
                assertEquals(0, requests.get())
                assertFalse(state().dirty)
            }
        }
    }

    @Test fun independentlyEditedExitsStayInPlaceUntilAnExplicitSave() = Library(false, 150).use {
        with(it) {
            assertFalse(state().missing)
            next("profile_exit_picker")
            find("not-in-catalogue")
            awaitState { ui.onAllNodesWithText("Совпадений нет").fetchSemanticsNodes().isNotEmpty() }
            capture("editor-filter-empty-150", true)
            tap("profile_exit_close")
            assertFalse(state().dirty)
            next("profile_open_profile-edit")
            next("host_dial")
            tap("host_dial_cancel")
            assertEquals("node-1.example", state().server)
            set("profile_service", "Primary")
            set("profile_sni", "invalid:/")
            choose(2, "editor-filter-150")
            ui.onNodeWithTag("profile_service").assertDoesNotExist()
            assertEquals("/private", state().path)
            set("profile_path", "/backup")
            tap("profile_save")
            awaitState { state().inactiveIssue?.part == ProfilePart.SNI }
            capture("editor-check-inactive-150", true)
            tap("profile_inactive_cancel")
            assertEquals(2, state().exits!!.active.number)
            assertEquals("o1", read().selectedOutboundId)
            tap("profile_save")
            awaitState { state().inactiveIssue != null }
            next("profile_inactive_undo")
            awaitState { state().inactiveIssue == null && !state().previewPending }
            assertEquals(2, state().exits!!.active.number)
            assertTrue(state().fullEngineJson.contains("node-2.example"))
            assertFalse(state().fullEngineJson.contains("node-1.example"))
            assertEquals(setOf(ProfilePart.SERVICE), state().exits!!.edits.single().parts)
            back()
            next("profile_changes")
            next("profile_other_exits")
            capture("editor-other-exits-150", true)
            tap("profile_other_close")
            next("profile_open_dns-editor")
            next("profile_dns_PROFILE")
            tap("profile_dns_cancel")
            assertEquals("TUNNEL", state().dnsPolicy.name)
            next("profile_dns_PROFILE")
            tap("profile_dns_confirm")
            next("dns_inherit_0")
            next("dns_secure_0")
            set("dns_tls_name_0", "new.example")
            set("dns_path_0", "/custom-dns")
            back()
            back()
            capture("editor-discard-150", true)
            tap("profile_stay")
            assertEquals(0, left)
            tap("profile_save")
            awaitState { !state().dirty && !state().saving }
            val saved = read()
            assertEquals("o2", saved.selectedOutboundId)
            assertEquals(Fixture.rows.map { it.id }, saved.outbounds.map { it.id })
            assertTrue("Primary" in saved.outbounds.first().singBoxJson)
            assertTrue("/backup" in saved.outbounds[1].singBoxJson)
            assertEquals(Fixture.rows.last().singBoxJson, saved.outbounds.last().singBoxJson)
            val dns = saved.dnsJson.orEmpty()
            assertTrue("/custom-dns" in dns && "new.example" in dns && "PRIVATE" in dns && "9443" !in dns)
            choose(120)
            tap("profile_save")
            awaitState { !state().dirty && !state().saving }
            assertEquals("o120", read().selectedOutboundId)
            choose(1)
            assertEquals("Primary", state().path)
            back()
            tap("profile_discard")
            assertEquals(1, left)
            assertEquals("o120", read().selectedOutboundId)
        }
    }

    @Test fun providerRowsRemainReadOnlyWhileTheLocalExitCanChange() = Library(true, 125).use {
        with(it) {
            assertEquals(Fixture.url, state().subscriptionUrl)
            val original = read()
            ui.onNodeWithTag("profile_open_profile-edit").assertDoesNotExist()
            choose(120)
            capture("editor-provider-pending-125")
            ui.onNodeWithTag("cfg-subscription-copy").assertIsNotEnabled()
            ui.onNodeWithTag("cfg-subscription-refresh").assertIsNotEnabled()
            ui.runOnIdle {
                vm.onIntent(ConfigEditorIntent.Server("wrong.example"))
                vm.onIntent(ConfigEditorIntent.RefreshSubscription)
                vm.onIntent(ConfigEditorIntent.CopySubscription)
            }
            assertEquals(0, requests.get())
            assertEquals(1, all().size)
            assertEquals("node-120.example", state().server)
            awaitState { !state().previewPending }
            tap("profile_save")
            awaitState { !state().dirty && !state().saving }
            val selected = read()
            assertEquals(original.outbounds, selected.outbounds)
            assertEquals("o120", selected.selectedOutboundId)
            next("cfg-subscription-copy")
            awaitState { !state().subscriptionBusy }
            val copy = all().single { it.id != original.id }.let { runBlocking { requireNotNull(repo.getProfile(it.id)) } }
            assertNull(copy.subscriptionUrl)
            assertEquals(selected.selectedOutbound()!!.singBoxJson, copy.selectedOutbound()!!.singBoxJson)
            awaitState { ui.onAllNodesWithTag("message_action").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithTag("cfg-subscription-copy").assertIsNotEnabled()
            capture("editor-copy-ready-125")
            assertNull(openedCopy)
            tap("message_action")
            ui.onNodeWithTag("cfg-subscription-copy").assertIsEnabled()
            assertEquals(copy.id, openedCopy)
            assertEquals(0, left)
            runBlocking {
                val before = requireNotNull(repo.profileRoutes(selected.id))
                assertEquals(selected, before.profile)
                repo.saveEditor(before, EditorUpdate.Subscription("o1"))
            }
            next("cfg-subscription-copy")
            awaitState { !state().subscriptionBusy && state().conflict != null }
            assertEquals(2, all().size)
            tap("profile_reload")
            awaitState { state().exits?.active?.number == 1 }
            next("cfg-subscription-refresh")
            awaitState { !state().subscriptionBusy && requests.get() == 1 }
            assertNotNull(state().subscriptionNote)
            assertEquals("o1", read().selectedOutboundId)
        }
    }

    @Test fun leavingProfileDnsRequiresAChoiceBeforeDroppingServerEdits() = Library(false, 150).use {
        with(it) {
            val original = read().dnsJson
            next("profile_open_dns-editor")
            next("profile_dns_PROFILE")
            tap("profile_dns_confirm")
            next("dns_add_server")
            set("host_address", "second.example")
            next("profile_dns_TUNNEL")
            capture("editor-confirm-policy-150", true)
            tap("profile_dns_stay")
            assertEquals("PROFILE", state().dnsPolicy.name)
            assertEquals("second.example", state().dnsServers.last().server)
            next("profile_dns_UNDERLAY")
            tap("profile_dns_revert")
            assertEquals("UNDERLAY", state().dnsPolicy.name)
            assertEquals(1, state().dnsServers.size)
            assertEquals("TUNNEL", read().dnsPolicy.name)
            tap("profile_save")
            awaitState { !state().dirty && !state().saving }
            assertEquals("UNDERLAY", read().dnsPolicy.name)
            assertEquals(original, read().dnsJson)
        }
    }

    @Test fun everyBrokenDnsReferenceCanBeReviewedBeforeRepairAndCancellationPreservesTheGroup() {
        val raw = Fixture.damagedDnsGroup.replace("\"obsolete\"", "\"old1\",\"old2\",\"old3\",\"old4\",\"old5\"")
        Library(false, 125, dns = raw).use {
            with(it) {
                next("profile_open_dns-editor")
                next("dns_edit_group_1")
                val list = ui.onNodeWithTag("dns_group_body")
                list.performScrollToIndex(2)
                val problems = ui.onNodeWithTag("dns_group_problems")
                problems.assertTextContains("Показать все ошибки · 5").performClick()
                list.performScrollToIndex(4)
                ui.onNodeWithText("old5 · Нет такого сервера").assertIsDisplayed()
                capture("editor-group-five-errors-125", true)
                ui.onNodeWithTag("dns_group_apply").assertIsNotEnabled()
                problems.assertTextContains("Свернуть").performClick()
                list.performScrollToIndex(2)
                ui.onNodeWithText("old5 · Нет такого сервера").assertDoesNotExist()
                next("dns_group_repair")
                ui.onNodeWithTag("dns_group_apply").assertIsEnabled()
                tap("dns_group_cancel")
                assertFalse(state().dirty)
                assertEquals(raw, read().dnsJson)
            }
        }
    }

    @Test fun brokenGroupRequiresReviewAndOpeningCustomDurationsDoesNotWriteDefaults() =
        Library(false, 125, dns = Fixture.damagedDnsGroup).use {
            with(it) {
                fun reveal(index: Int) {
                    ui.onNodeWithTag("dns_group_body").performScrollToIndex(index)
                    ui.waitForIdle()
                }
                next("profile_open_dns-editor")
                next("dns_edit_group_1")
                ui.onNodeWithTag("dns_group_apply").assertIsNotEnabled()
                reveal(1)
                ui.onNodeWithText("obsolete · Нет такого сервера").assertIsDisplayed()
                capture("editor-group-repair-125", true)
                tap("dns_group_repair")
                ui.onNodeWithTag("dns_group_apply").assertIsEnabled()
                reveal(6)
                tap("dns_group_times")
                reveal(7)
                tap("dns_group_errors_edit")
                ui.onNodeWithContentDescription("После ошибки").assertTextContains("65").performTextReplacement("35")
                reveal(7)
                tap("dns_group_errors_reset")
                tap("dns_group_errors_edit")
                ui.onNodeWithContentDescription("После ошибки").assertTextContains("65")
                reveal(8)
                tap("dns_group_wins_edit")
                ui.onNodeWithText("Пока поле пустое, останется 750ms").assertIsDisplayed()
                ui.onNodeWithTag("dns_group_wins_reset").assertIsDisplayed()
                capture("editor-group-precise-125", true)
                tap("dns_group_wins_default")
                tap("dns_group_wins_reset")
                tap("dns_group_wins_edit")
                tap("dns_group_apply")
                assertEquals(Fixture.damagedDnsGroup, read().dnsJson)
                assertEquals(listOf("secure"), state().dnsServers.last().group!!.members)
                tap("profile_save")
                awaitState { !state().dirty && !state().saving }
                val stored = read().dnsJson!!
                val group = DnsDraft.read(stored).last().group!!
                assertEquals(listOf("secure"), group.members)
                assertEquals("1m5s", group.errorTtl)
                assertEquals("750ms", group.winTtl)
                assertTrue(stored.contains("extra"))
            }
        }

    @Test fun groupedDnsKeepsSelectionPrivateUntilDraftAndSave() = Library(false, 150).use {
        with(it) {
            fun reveal(index: Int) {
                ui.onNodeWithTag("dns_group_body").performScrollToIndex(index)
                ui.waitForIdle()
            }
            fun seconds(label: String, raw: String) {
                ui.onNodeWithContentDescription(label).assertIsDisplayed().performTextReplacement(raw)
                ui.waitForIdle()
            }
            next("profile_open_dns-editor")
            next("profile_dns_PROFILE")
            tap("profile_dns_confirm")
            next("dns_add_server")
            set("host_address", "second.example")
            next("dns_add_group")
            ui.onNodeWithTag("dns_group_apply").assertIsNotEnabled()
            reveal(3)
            tap("dns_member_0")
            tap("dns_group_cancel")
            assertEquals(2, state().dnsServers.size)
            next("dns_add_group")
            ui.onNodeWithTag("dns_group_apply").assertIsNotEnabled()
            tap("dns_group_mode")
            tap("dns_group_mode_option_1")
            capture("editor-group-150", true)
            reveal(1)
            tap("dns_group_primary")
            reveal(3)
            tap("dns_member_0")
            reveal(4)
            tap("dns_member_-1")
            capture("editor-group-members-150", true)
            reveal(5)
            tap("dns_group_times")
            reveal(6)
            seconds("После ошибки", "0")
            ui.onNodeWithTag("dns_group_apply").assertIsNotEnabled()
            capture("editor-group-error-150", true)
            seconds("После ошибки", "42")
            reveal(7)
            seconds("После быстрого ответа", "60")
            tap("dns_group_apply")
            assertEquals("group-1", state().dnsServers.single { it.primary }.tag)
            assertFalse(read().dnsJson!!.contains("group-1"))
            next("dns_catalogue")
            tap("dns_pick_0")
            ui.onNodeWithTag("dns_remove_0").assertDoesNotExist()
            awaitState { "group-1" in state().fullEngineJson && "fastest" in state().fullEngineJson }
            tap("profile_save")
            awaitState { !state().dirty && !state().saving }
            val stored = read()
            val rows = DnsDraft.read(stored.dnsJson)
            val group = rows.single { it.primary }.group!!
            assertEquals("fastest", group.mode)
            assertEquals("42s", group.errorTtl)
            assertEquals("60s", group.winTtl)
            assertEquals(listOf("secure", "dns-1"), group.members)
            assertEquals(2, rows.count { it.referenced })
            assertTrue(stored.dnsJson!!.contains("PRIVATE"))
        }
    }

    @Test fun severalResolversHaveIndependentFieldsAndNamedPriority() = Library(false, 125).use {
        with(it) {
            next("profile_open_dns-editor")
            next("profile_dns_PROFILE")
            tap("profile_dns_confirm")
            next("dns_add_server")
            set("host_address", "second.example")
            next("dns_type_-1")
            next("dns_type_-1_https")
            next("dns_secure_-1")
            set("dns_tls_name_-1", "dns.example")
            set("dns_path_-1", "/second")
            next("dns_primary_-1")
            assertEquals("dns-1", state().dnsServers.single { it.primary }.tag)
            next("dns_add_server")
            next("dns_catalogue")
            capture("editor-dns-list-125", true)
            tap("dns_pick_0")
            next("dns_invalid_first")
            next("dns_remove_-2")
            tap("dns_remove_cancel")
            assertEquals(3, state().dnsServers.size)
            next("dns_remove_-2")
            tap("dns_remove_confirm")
            next("dns_remove_-1")
            capture("editor-dns-remove-125", true)
            tap("dns_remove_cancel")
            assertEquals(2, state().dnsServers.size)
            assertEquals("9443", state().dnsServers.first().port)
            tap("profile_save")
            awaitState { !state().dirty && !state().saving }
            val stored = read()
            val rows = DnsDraft.read(stored.dnsJson)
            assertEquals("dns-1", DnsDraft.primary(rows)!!.tag)
            assertEquals(listOf("192.0.2.1", "second.example"), rows.map { it.server })
            assertEquals("/second", rows.last().path)
            assertEquals("dns.example", rows.last().tlsName)
            assertEquals("9443", rows.first().port)
            assertTrue(stored.dnsJson.orEmpty().contains("PRIVATE"))
        }
    }

    @Test fun ordinaryTlsCanKeepTheCertificateAndOmitTheBrowserFingerprintThroughSave() = Library(false, 125).use {
        with(it) {
            next("profile_open_profile-edit")
            next("profile_fingerprint")
            next("profile_fingerprint_native")
            awaitState { !state().previewPending && state().dirty }
            ui.onNodeWithTag("profile_fingerprint").assertTextContains("Без uTLS")
            ui.onNodeWithTag("profile_utls_status").performScrollTo().assertIsDisplayed()
            capture("editor-native-tls-125")
            fun assertOrdinaryTls(raw: String) {
                val root = Json.parseToJsonElement(raw).jsonObject
                val outbound = root["outbounds"]?.jsonArray?.first()?.jsonObject ?: root
                val tls = outbound.getValue("tls").jsonObject
                assertEquals(JsonPrimitive(true), tls["enabled"])
                assertEquals(JsonPrimitive(false), tls.getValue("utls").jsonObject["enabled"])
                assertNull(tls["insecure"])
            }
            assertOrdinaryTls(state().fullEngineJson)
            back()
            next("profile_changes")
            next("profile_restore_FINGERPRINT")
            awaitState { !state().dirty }
            assertFalse(state().utlsDisabled)
            next("profile_open_profile-edit")
            next("profile_fingerprint")
            next("profile_fingerprint_native")
            awaitState { !state().previewPending && state().dirty }
            tap("profile_save")
            awaitState { !state().dirty && !state().saving }
            assertTrue(state().utlsDisabled)
            assertOrdinaryTls(read().selectedOutbound()!!.singBoxJson)
            assertOrdinaryTls(state().fullEngineJson)
        }
    }

    @Test fun typedPropertiesAndFingerprintSaveTheirTypesWithoutLeakingIntoTheEngine() = Library(false, 150).use {
        with(it) {
            next("profile_open_profile-edit")
            next("profile_fingerprint")
            next("profile_fingerprint_option_2")
            assertEquals("chrome", state().fingerprint)
            back()
            next("profile_open_extensions")
            next("extension_note")
            set("extension_value", "На выходные")
            tap("extension_apply")
            next("extension_add")
            set("extension_name", "ready")
            next("extension_FLAG")
            next("extension_flag_true")
            capture("editor-flag-150", true)
            tap("extension_apply")
            next("extension_add")
            set("extension_name", "weight")
            next("extension_NUMBER")
            set("extension_value", "2,5")
            ui.onNodeWithTag("extension_apply").assertIsNotEnabled()
            set("extension_value", "-2.5")
            tap("extension_apply")
            next("extension_add")
            set("extension_name", "extra")
            next("extension_STRUCTURE")
            set("extension_value", "unquoted")
            ui.onNodeWithTag("extension_apply").assertIsNotEnabled()
            set("extension_value", """{"color":"blue"}""")
            tap("extension_apply")
            next("extension_row_0")
            next("extension_remove")
            tap("extension_remove_cancel")
            tap("extension_cancel")
            tap("profile_save")
            awaitState { !state().dirty && !state().saving }
            val saved = read()
            val fields = ProfileExtensions.parse(requireNotNull(saved.extensionsJson))
            assertEquals("true", fields["ready"].toString())
            assertEquals("-2.5", fields["weight"].toString())
            assertEquals("""{"color":"blue"}""", fields["extra"].toString())
            assertEquals(4, fields.size)
            assertTrue(saved.selectedOutbound()!!.singBoxJson.contains("chrome"))
            assertFalse(state().fullEngineJson.contains("На выходные") || state().fullEngineJson.contains("blue"))
        }
    }

    @Test fun missingProfileCanReappearOnRetry() = Library(null, 150).use {
        with(it) {
            ui.onNodeWithTag("profile_missing").assertIsDisplayed()
            capture("editor-missing-150")
            install(false)
            next("profile_retry")
            awaitState { !state().loading && !state().missing }
            capture("editor-found-150")
            ui.onNodeWithTag("profile_exit_picker").assertIsDisplayed()
            Unit
        }
    }
}
