package app.lernet.ui.config

import android.app.Application
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lernet.R
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.compile.ProfilePart
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.nav.Dest
import app.lernet.ui.nav.WorkspaceVisits
import app.lernet.ui.theme.LerNetTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w320dp-h700dp-mdpi")
class ConfigEditorFlowTest : ConfigEditorFixture() {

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

    @Test fun savingUsesThisDraftAndConflictsPreserveBothVersions() = Library(null, 100, original = original()).use { editor ->
        with(editor) {
            assertFalse(state().missing)
            assertNotNull(state().fullEngineJson.takeIf { it.isNotBlank() })
            assertTrue(runBlocking { repo.archives.exportBundle().rules.isEmpty() })
            validateServerAndChangeService()
            changeDnsAndSave()
            preserveBothVersionsOnConflict()
        }
    }

    private fun original(): TransferProfile {
        val raw = """{"type":"vless","tag":"vpn","server":"node.example","server_port":443,
            "uuid":"00000000-0000-4000-8000-000000000000","tls":{"enabled":true},
            "transport":{"type":"grpc","service_name":"old","idle_timeout":"4m"}}"""
        return TransferProfile(
            "work", "Работа", "JSON_PASTE", listOf(TransferOutbound("o", "vpn", "vless", raw)), "o",
            dnsJson = """{"servers":[{"type":"https","tag":"secure","server":"192.0.2.1",""" +
                """"tls":{"server_name":"resolver.example"}}],"final":"secure"}""",
            dnsPolicy = "PROFILE"
        )
    }

    private fun Library.validateServerAndChangeService() {
        next("profile_open_profile-edit")
        ui.onNodeWithTag("profile_path").assertDoesNotExist()
        ui.onNodeWithTag("profile_transport_mode").assertDoesNotExist()
        set("profile_sni", "https://bad.example/")
        tap("profile_save")
        awaitState { state().fieldError == ProfilePart.SNI && !state().previewPending }
        ui.onNodeWithTag("profile_save").assertTextContains(ui.activity.getString(R.string.cfg_check_field, ProfilePart.SNI.title))
        back()
        tap("profile_save")
        ui.onNodeWithTag("profile_sni").assertExists()
        assertTrue(state().fields.isEmpty())
        assertTrue(state().fullEngineJson.isEmpty())
        capture("invalid-tls-320")
        set("profile_sni", "node.example")
        set("profile_service", "NewService")
        back()
        next("profile_changes")
        next("profile_restore_SNI")
        assertEquals(setOf(ProfilePart.SERVICE), state().changes)
    }

    private fun Library.changeDnsAndSave() {
        set("profile_name", "Из редактора")
        next("profile_mode_FULL_VPN")
        next("profile_open_dns-editor")
        next("dns_secure_0")
        set("dns_path_0", "/custom-dns")
        capture("dns-https-320")
        back()
        next("profile_open_config-preview")
        awaitState { !state().previewPending }
        ui.onNodeWithTag("profile_full_json").assertDoesNotExist()
        next("profile_copy_json")
        ui.onNodeWithTag("profile_cancel_copy").performClick()
        ui.onNodeWithTag("profile_full_json").assertDoesNotExist()
        assertTrue("NewService" in state().fullEngineJson)
        tap("profile_save")
        awaitState { !state().dirty && !state().saving }
        val stored = read()
        assertEquals("Из редактора", stored.name)
        assertEquals("FULL_VPN", stored.modeOverride)
        assertTrue("NewService" in stored.selectedOutbound()!!.singBoxJson)
        assertFalse("\"path\"" in stored.selectedOutbound()!!.singBoxJson)
        assertTrue("/custom-dns" in stored.dnsJson.orEmpty())
        assertTrue(runBlocking { repo.archives.exportBundle().rules.isEmpty() })
    }

    private fun Library.preserveBothVersionsOnConflict() {
        back()
        set("profile_name", "Черновик")
        runBlocking { repo.cassettes.rename("work", "Из библиотеки") }
        tap("profile_save")
        awaitState { state().conflict != null && !state().saving }
        assertEquals(setOf(ProfilePart.NAME), state().conflict)
        ui.onNodeWithTag("profile_keep_draft").performClick()
        assertEquals("Из библиотеки", read().name)
        assertEquals("Черновик", state().profileName)
        tap("profile_save")
        awaitState { state().conflict != null && !state().saving }
        ui.onNodeWithTag("profile_reload").performClick()
        awaitState { state().profileName == "Из библиотеки" && !state().dirty }
        ui.onNodeWithTag("profile_save").assertDoesNotExist()
    }

    @Test fun aChangedRuleRefreshesThePreviewWithoutWritingTheDraft() = Library(false, 150).use {
        with(it) {
            val original = read()
            set("profile_name", "Из редактора")
            next("profile_open_config-preview")
            awaitState { !state().previewPending }
            val shown = state().fullEngineJson
            runBlocking {
                val current = requireNotNull(repo.routes.profileRoutes(original.id))
                val loaded = repo.routes.open(current.owner)
                repo.routes.save(loaded, current.effective.map { it.copy(action = "direct") }, "{}")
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
            assertEquals("direct", runBlocking { repo.routes.profileRoutes(original.id) }?.effective?.single()?.action)
        }
    }

    @Test fun anUpdatedSubscriptionPathOpensTheReviewedExitWithoutCopyingCredentials() = Library(true, 150).use {
        with(it) {
            val original = read()
            choose(2)
            awaitState { !state().previewPending }
            runBlocking {
                val current = requireNotNull(repo.routes.profileRoutes(original.id))
                val loaded = repo.routes.open(current.owner)
                repo.routes.save(loaded, current.effective.map { it.copy(action = "direct") }, "{}")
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
            runBlocking { repo.cassettes.rename(original.id, "Из библиотеки") }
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
            runBlocking { repo.cassettes.rename(id, "Дом") }
            tap("profile_save")
            awaitState { state().review != null && !state().busy }
            ui.onNodeWithTag("profile_merge").assertIsNotEnabled()
            val shown = requireNotNull(state().review)
            ui.runOnIdle { vm.onIntent(ConfigEditorIntent.Answer.Combine(shown, emptyMap())) }
            assertTrue(state().review === shown)
            next("profile_merge_NAME_DRAFT")
            capture("editor-merge-choice-150", true)
            runBlocking { repo.cassettes.rename(id, "Второе имя") }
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
