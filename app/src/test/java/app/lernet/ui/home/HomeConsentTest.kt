package app.lernet.ui.home

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.viewModelScope
import app.lernet.LerNetApp
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.FolderRemoval
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.BoxEngine
import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionState
import app.lernet.engine.EngineEvent
import app.lernet.engine.EngineSignal
import app.lernet.engine.FailoverSelection
import app.lernet.engine.RunMode
import app.lernet.engine.UnavailableBoxEngine
import app.lernet.engine.compile.LocalListeners
import app.lernet.engine.policy.QuickModeGate
import app.lernet.engine.policy.QuickResult
import app.lernet.log.rememberJournalExport
import app.lernet.review.recordFrame
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.nav.ObserveVpnPermission
import app.lernet.ui.nav.PendingCrashDialog
import app.lernet.ui.theme.LerNetTheme
import app.lernet.vpn.AlwaysOnOffer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowToast
import org.robolectric.shadows.ShadowVpnService

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = LerNetApp::class, qualifiers = "w320dp-h660dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeConsentTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private fun waitFor(condition: () -> Boolean) = ui.waitUntil(15_000) {
        shadowOf(Looper.getMainLooper()).idle()
        ui.mainClock.advanceTimeBy(80)
        condition()
    }

    private fun request(): Int {
        var pending: ShadowActivity.IntentForResult? = null
        waitFor {
            pending = shadowOf(ui.activity).nextStartedActivityForResult
            pending != null
        }
        assertEquals("review.ASK_VPN", pending!!.intent.action)
        return pending.requestCode
    }

    private fun reply(code: Int, granted: Boolean) = ui.runOnIdle {
        assertTrue(
            ui.activity.activityResultRegistry.dispatchResult(
                code,
                if (granted) Activity.RESULT_OK else Activity.RESULT_CANCELED, Intent()
            )
        )
    }

    private fun capture(name: String, dialog: Boolean = false) = ui.runOnIdle {
        val window = ui.activity.window.decorView
        val view = if (dialog) {
            WindowInspector.getGlobalWindowViews().last {
                it.isShown && it !== window && it.width > 0 && it.height > 0
            }
        } else {
            window
        }
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(image))
            recordFrame(name, view)
            File("build/reports/ui").apply { mkdirs() }.resolve("$name.png").outputStream().use {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            image.recycle()
        }
    }

    @Test
    @Config(qualifiers = "w568dp-h320dp-land-xhdpi")
    fun aCrashJournalCanBeRetriedAfterCancellationOrAFailedCloseAndIsAcknowledgedOnlyAfterWriting() {
        ui.mainClock.autoAdvance = false
        var offer by mutableStateOf(true)
        var closed = 0
        var saved = 0
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    val export = rememberJournalExport {
                        saved++
                        offer = false
                    }
                    PendingCrashDialog(
                        offer,
                        onSave = { export(true) }, onClose = {
                            closed++
                            offer = false
                        }, onDismissRequest = { offer = false }
                    )
                }
            }
        }
        fun settle() {
            ui.mainClock.advanceTimeBy(400)
            ui.waitForIdle()
        }
        val save = ui.onNodeWithText("Сохранить последний журнал")
        fun pick(): Int {
            save.assertIsDisplayed().performClick()
            save.performClick()
            var pending: ShadowActivity.IntentForResult? = null
            waitFor {
                pending = shadowOf(ui.activity).nextStartedActivityForResult
                pending != null
            }
            val request = requireNotNull(pending)
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.intent.action)
            assertEquals("text/plain", request.intent.type)
            assertEquals("LerNET-journal.txt", request.intent.getStringExtra(Intent.EXTRA_TITLE))
            assertNull(shadowOf(ui.activity).nextStartedActivityForResult)
            return request.requestCode
        }
        fun write(name: String, output: OutputStream) {
            val uri = Uri.parse("content://fixture/$name")
            shadowOf(ui.activity.contentResolver).registerOutputStream(uri, output)
            val code = pick()
            ui.runOnIdle {
                assertTrue(ui.activity.activityResultRegistry.dispatchResult(code, Activity.RESULT_OK, Intent().setData(uri)))
            }
        }
        settle()
        ui.onNodeWithText("Прошлый сеанс LerNET оборвался").assertIsDisplayed()
        ui.onNodeWithText("Закрыть").assertIsDisplayed()
        capture("android-journal-crash-wide", true)
        reply(pick(), false)
        settle()
        assertTrue(offer)
        assertEquals(0, saved)
        write(
            "rejected",
            object : ByteArrayOutputStream() {
                override fun close() {
                    super.close()
                    throw IOException("provider disconnected")
                }
            }
        )
        waitFor { ShadowToast.getTextOfLatestToast() == "Не удалось сохранить журнал" }
        assertTrue(offer)
        assertEquals(0, saved)

        val entered = CountDownLatch(1)
        val ready = CountDownLatch(1)
        val bytes = object : ByteArrayOutputStream() {
            override fun close() {
                super.close()
                entered.countDown()
                check(ready.await(20, TimeUnit.SECONDS))
            }
        }
        try {
            write("accepted", bytes)
            waitFor { entered.count == 0L }
            save.performClick()
            assertNull(shadowOf(ui.activity).nextStartedActivityForResult)
            assertEquals(0, saved)
            assertTrue(offer)
        } finally {
            ready.countDown()
        }
        waitFor { saved == 1 }
        settle()
        save.assertDoesNotExist()
        assertTrue(bytes.toString("UTF-8").contains("=== CRASH-LAST ==="))
        assertTrue(bytes.toString("UTF-8").contains("=== SESSION ==="))
        assertEquals(0, closed)
    }

    private class Controlled(val app: LerNetApp) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val starts = CopyOnWriteArrayList<RunMode>()
        val credentials = CopyOnWriteArrayList<String>()
        val messages = CopyOnWriteArrayList<String>()
        private val storage = HomeTestLibrary(app, scope)
        val repo = storage.repository
        val settings = storage.settings
        val engine = object : BoxEngine by UnavailableBoxEngine() {
            override val isNativeAvailable = true
            override val events = MutableSharedFlow<EngineSignal>(replay = 1)
            override suspend fun start(compiledJson: String, mode: RunMode, intent: Long) {
                if (mode == RunMode.PROXY) {
                    credentials.add(checkNotNull(LocalListeners.userProxy(compiledJson)).url())
                }
                starts.add(mode)
                events.emit(EngineSignal(intent, EngineEvent.Started))
            }
            override suspend fun stop() = Unit
        }
        val controller = ConnectionController(engine, scope)
        val home = storage.home(controller)
        val state get() = home.state.value
        fun seed(folder: Boolean, proxyFirst: Boolean = false) {
            fun profile(id: String, name: String, mode: String? = null): TransferProfile {
                val gateway = TransferOutbound("out-$id", "proxy", "socks", """{"type":"socks","server":"127.0.0.1","server_port":1080}""")
                return TransferProfile(id, name, "JSON_PASTE", listOf(gateway), gateway.id, modeOverride = mode)
            }
            runBlocking {
                repo.archives.restoreExact(
                    TransferBundle(
                        scope = "all", selectedProfileId = "a", rules = emptyList(),
                        profiles = listOf(profile("a", "Основной", "PROXY".takeIf { proxyFirst }), profile("b", "Резерв", "FULL_VPN")),
                        groups = listOf(TransferGroup("work", "База", if (folder) listOf("a", "b") else listOf("b"), false))
                    )
                )
                settings.setActiveProfile("a", "work".takeIf { folder })
                settings.setMode(RunMode.PROXY)
                settings.markNotificationsAsked()
                settings.dismissNotificationHint()
                settings.dismissLockdownHint()
            }
        }
        fun done() {
            ShadowVpnService.reset()
            runBlocking { controller.disconnect() }
            home.viewModelScope.cancel()
            scope.cancel()
            storage.close()
        }
    }

    @Test
    fun aDelayedAutomaticSwitchMustNotRewriteTheNewManualChoice() {
        val c = ui.runOnIdle { Controlled(ui.activity.application as LerNetApp) }
        try {
            runBlocking {
                val settings = c.settings
                settings.setActiveProfile("a", "work")
                settings.setMode(RunMode.FULL_VPN)
                var live = true
                val change = FailoverSelection("a", "b", "work", RunMode.FULL_VPN) { live }
                suspend fun finishSwitch() = settings.setResolvedProfile(change)
                suspend fun expect(profile: String, folder: String?) {
                    val saved = settings.settings.first()
                    assertEquals(profile, saved.activeProfileId)
                    assertEquals(folder, saved.selectedFolderId)
                }

                settings.setActiveProfile("manual")
                finishSwitch()
                expect("manual", null)
                settings.setActiveProfile("a")
                finishSwitch()
                expect("a", null)
                settings.setActiveProfile("a", "work")
                settings.setMode(RunMode.PROXY)
                finishSwitch()
                expect("a", "work")
                settings.setMode(RunMode.FULL_VPN)
                live = false
                finishSwitch()
                expect("a", "work")
                live = true
                finishSwitch()
                expect("b", "work")
                settings.setActiveProfile("a")
                settings.setResolvedProfile(FailoverSelection("a", "b", null, RunMode.FULL_VPN) { true })
                expect("b", null)
            }
        } finally {
            c.done()
        }
    }

    private fun checkSession(
        folder: Boolean = false,
        singleFromFolder: Boolean = false,
        scale: Int = 150,
        block: Controlled.() -> Unit,
    ) {
        val c = ui.runOnIdle { Controlled(ui.activity.application as LerNetApp) }
        try {
            ShadowVpnService.setPrepareResult(Intent("review.ASK_VPN"))
            c.seed(folder || singleFromFolder)
            if (singleFromFolder) runBlocking { c.settings.setActiveProfile("a") }
            ui.setContent {
                val state by c.home.state.collectAsState()
                ObserveVpnPermission(c.home)
                LaunchedEffect(c.home) { c.home.transferMessages.collect(c.messages::add) }
                LerNetTheme {
                    InstrumentAppearance(scale, true) {
                        HomeActivationDialogs(state, c.home::onIntent)
                        HomeScreen(
                            state,
                            c.home::onIntent,
                            HomeNavigation(
                                HomeLibraryNavigation({}),
                                onOpenSettings = {},
                                onOpenDiag = {},
                            ),
                            HomeReadings({}),
                        )
                    }
                }
            }
            waitFor { c.state.activeProfile?.id == "a" && c.state.settings.notificationsAsked }
            ui.runOnIdle {
                c.home.onVpnPermissionResult(true)
                c.home.onVpnPermissionResult(false)
                c.home.onNotificationPermissionResult(false)
            }
            assertTrue(c.starts.isEmpty())
            assertEquals(0L, c.controller.intentEpoch)
            ui.runOnIdle { c.home.onIntent(HomeIntent.ToggleConnect) }
            waitFor { c.state.snapshot.state == ConnectionState.CONNECTED }
            assertEquals(listOf(RunMode.PROXY), c.starts)
            c.block()
        } finally {
            c.done()
        }
    }

    @Test
    @Config(qualifiers = "w740dp-h560dp-land-xhdpi")
    fun aChangedLibraryRetiresBothCassettesBeforePermissionIsRequested() = checkSession(scale = 100) {
        val longName = "Запасной маршрут для рабочих встреч на другом берегу"
        runBlocking { repo.cassettes.rename("b", longName) }
        waitFor { state.profiles.any { it.name == longName } }
        fun choose(name: String) {
            ui.runOnIdle { home.onIntent(HomeIntent.SelectProfile("b")) }
            waitFor { state.nextSourceName == name }
            ui.onNodeWithTag("source_change_dialog").assertIsDisplayed()
        }
        choose(longName)
        ui.onNodeWithTag("source_before").assertTextContains("Прокси").assertTextContains("Основной")
        ui.onNodeWithTag("source_after").assertTextContains("VPN").assertTextContains(longName)
        capture("android-source-cassettes-100", dialog = true)
        val old = checkNotNull(state.review)
        runBlocking { repo.cassettes.rename("b", "Обновлённый резерв") }
        waitFor { state.profiles.any { it.name == "Обновлённый резерв" } }
        ui.onNodeWithTag("source_change_expired").assertIsDisplayed()
        ui.onNodeWithTag("source_change_dialog").assertDoesNotExist()
        capture("android-source-expired-100", dialog = true)
        ui.onNodeWithText("Закрыть").performClick()
        waitFor { state.review == null }
        choose("Обновлённый резерв")
        val fresh = state.review
        ui.runOnIdle { home.onIntent(HomeIntent.AnswerReview(old, true)) }
        ui.waitForIdle()
        assertSame(fresh, state.review)
        assertNull(shadowOf(ui.activity).nextStartedActivityForResult)
        ui.onNodeWithText("Отмена").performClick()
        waitFor { state.review == null }
        assertEquals("a", settingsId())
        assertEquals(listOf(RunMode.PROXY), starts)
    }

    @Test fun aFolderTakingAnotherMemberCannotStartAProxyInsteadOfTheDisplayedVpn() {
        val c = ui.runOnIdle { Controlled(ui.activity.application as LerNetApp) }
        try {
            c.seed(folder = true, proxyFirst = true)
            runBlocking {
                c.settings.setMode(RunMode.FULL_VPN)
                c.settings.setActiveProfile("b", "work")
            }
            ui.setContent {
                val state by c.home.state.collectAsState()
                ObserveVpnPermission(c.home)
                LerNetTheme {
                    InstrumentAppearance(150, true) {
                        HomeActivationDialogs(state, c.home::onIntent)
                        HomeScreen(
                            state,
                            c.home::onIntent,
                            HomeNavigation(
                                HomeLibraryNavigation({}),
                                onOpenSettings = {},
                                onOpenDiag = {},
                            ),
                            HomeReadings({}),
                        )
                    }
                }
            }
            waitFor { c.state.activeProfile?.id == "b" && c.state.effectiveMode == RunMode.FULL_VPN }
            fun connect() {
                ui.runOnIdle { c.home.onIntent(HomeIntent.ToggleConnect) }
                waitFor { c.starts.isNotEmpty() || ui.onAllNodesWithTag("folder_start_mode").fetchSemanticsNodes().isNotEmpty() }
                assertTrue(c.starts.isEmpty())
                assertEquals("b", c.settingsId())
                assertNull(shadowOf(ui.activity).nextStartedActivityForResult)
                ui.onNodeWithTag("folder_start_mode").assertIsDisplayed()
            }
            connect()
            capture("android-proxy-folder-150", dialog = true)
            ui.onNodeWithText("Отмена").performClick()
            ui.waitForIdle()
            assertTrue(c.starts.isEmpty())
            connect()
            ui.onNodeWithText("Включить прокси").performClick()
            waitFor { c.state.snapshot.state == ConnectionState.CONNECTED }
            assertEquals(listOf(RunMode.PROXY), c.starts)
            assertEquals("a", c.settingsId())
            assertEquals("work", c.state.settings.selectedFolderId)
            assertEquals(RunMode.FULL_VPN, c.state.settings.mode)
        } finally {
            c.done()
        }
    }

    @Test fun anAlwaysOnOfferCannotStartAProxyOrSilentlyPickAnotherCassette() {
        val c = ui.runOnIdle { Controlled(ui.activity.application as LerNetApp) }
        try {
            ShadowVpnService.setPrepareResult(Intent("review.ASK_VPN"))
            c.seed(false)
            ui.runOnIdle { AlwaysOnOffer.onTapped(c.app) }
            waitFor { !AlwaysOnOffer.connectRequested.value }
            ui.setContent {
                val state by c.home.state.collectAsState()
                ObserveVpnPermission(c.home)
                LaunchedEffect(c.home) { c.home.transferMessages.collect(c.messages::add) }
                LerNetTheme {
                    HomeScreen(
                        state,
                        c.home::onIntent,
                        HomeNavigation(HomeLibraryNavigation({}), onOpenSettings = {}, onOpenDiag = {}),
                        HomeReadings({}),
                    )
                }
            }
            waitFor { c.starts.isNotEmpty() || c.messages.any { it.contains("прокси") } }
            assertTrue(c.starts.isEmpty())
            assertEquals(0L, c.controller.intentEpoch)
            runBlocking {
                c.settings.setMode(RunMode.FULL_VPN)
                c.settings.setActiveProfile("gone", null)
            }
            ui.runOnIdle { AlwaysOnOffer.onTapped(c.app) }
            waitFor { c.messages.any { it.contains("Выберите") } }
            assertTrue(c.starts.isEmpty())
            assertNull(shadowOf(ui.activity).nextStartedActivityForResult)
            runBlocking { c.settings.setActiveProfile("b", null) }
            ui.runOnIdle { AlwaysOnOffer.onTapped(c.app) }
            val permission = request()
            reply(permission, true)
            waitFor { c.controller.snapshot.value.state == ConnectionState.CONNECTED }
            assertEquals(listOf(RunMode.FULL_VPN), c.starts)
            assertEquals("b", c.controller.snapshot.value.activeProfileId)
        } finally {
            AlwaysOnOffer.consume()
            c.done()
        }
    }

    @Test fun permissionForTheSameFolderCannotAuthorizeAChangedBypassRule() = checkSession {
        val approved = runBlocking {
            val current = requireNotNull(repo.routes.profileRoutes("b"))
            val empty = repo.routes.open(current.owner)
            repo.routes.save(empty, current.effective, "{}")
        }
        waitFor { state.groups.single().hasRoutes }
        ui.runOnIdle { home.onIntent(HomeIntent.SelectProfile("b")) }
        waitFor { state.nextSourceName == "Резерв" }
        ui.runOnIdle { home.onIntent(HomeIntent.AnswerReview(checkNotNull(state.review), true)) }
        val consent = request()
        runBlocking {
            repo.routes.save(approved, approved.nodes.map { it.copy(action = "direct") }, "{}")
        }
        reply(consent, true)
        waitFor { messages.any { "источник изменился" in it } }
        assertEquals("a", settingsId())
        assertEquals("a", state.snapshot.activeProfileId)
        assertEquals(listOf(RunMode.PROXY), starts)
    }

    @Test fun permissionForAnIndividualCassetteCannotFollowItIntoAnotherRuleTree() = checkSession {
        ui.runOnIdle { home.onIntent(HomeIntent.SelectProfile("b")) }
        waitFor { state.nextSourceName == "Резерв" }
        ui.runOnIdle { home.onIntent(HomeIntent.AnswerReview(checkNotNull(state.review), true)) }
        val consent = request()
        runBlocking { assertNotNull(repo.cassettes.move("b", null, 0)) }
        waitFor { state.groups.single().profileIds.isEmpty() }
        reply(consent, true)
        waitFor { messages.any { "источник изменился" in it } }
        assertEquals("a", settingsId())
        assertEquals("a", state.snapshot.activeProfileId)
        assertEquals(listOf(RunMode.PROXY), starts)
    }

    @Test fun anOldQuickRowCannotSwitchAfterTheCassetteHasChanged() = checkSession {
        val shown = state
        runBlocking { repo.cassettes.rename("b", "Другой") }
        waitFor { state.profiles.any { it.name == "Другой" } }
        val gate = QuickModeGate()
        try {
            ui.runOnIdle { home.quick.choose("b", false, "Резерв", gate, shown) }
            waitFor { home.quick.progress.feedback.value?.result is QuickResult.Refused || gate.pending.value != null }
            assertNull(gate.pending.value)
            assertEquals(listOf(RunMode.PROXY), starts)
            assertEquals("a", settingsId())
        } finally {
            gate.close()
        }
    }

    @Test fun savingBoostOnTheRunningMemberShowsTheFolderChangeAndRejectsAnOldDraft() =
        checkSession(singleFromFolder = true) {
            val boost = FolderConnection(boost = FolderBoost(enabled = true))
            val shown = state
            fun choose() = ui.runOnIdle { home.onIntent(HomeIntent.ChooseBoostFolder(state, "work", true, boost)) }
            choose()
            waitFor { state.nextSourceName == "База" && state.groups.single().connection == boost }
            assertTrue(state.groups.single().autoFailover)
            ui.onNodeWithTag("source_change_dialog").assertIsDisplayed()
            capture("android-boost-review-change-150", dialog = true)
            val after = ui.onNodeWithText("После смены · База").assertIsDisplayed().fetchSemanticsNode()
            assertTrue("The target is below the fold", after.boundsInRoot.height >= after.size.height - 1f)
            ui.onNodeWithTag("switch_impact").assertIsDisplayed()
            ui.onNodeWithText("Отмена").performClick()
            waitFor { state.review == null }
            assertNull(state.settings.selectedFolderId)
            assertEquals(listOf(RunMode.PROXY), starts)
            val stale = boost.copy(boost = boost.boost.copy(preferSameCountry = false))
            ui.runOnIdle { home.onIntent(HomeIntent.ChooseBoostFolder(shown, "work", false, stale)) }
            waitFor { messages.any { "источник изменился" in it } }
            assertNull(state.review)
            assertEquals(boost, runBlocking { repo.readLibrary().groups.single().connection })
            choose()
            waitFor { state.nextSourceName == "База" }
            ui.onNode(hasText("Сменить") and hasAnyAncestor(hasTestTag("source_change_dialog"))).performClick()
            waitFor { state.settings.selectedFolderId == "work" && state.snapshot.state == ConnectionState.CONNECTED && starts.size == 2 }
            assertEquals(listOf(RunMode.PROXY, RunMode.PROXY), starts)
            assertEquals("a", state.snapshot.activeProfileId)
            assertNull(shadowOf(ui.activity).nextStartedActivityForResult)
        }

    @Test fun savedFolderEditsCannotOverwriteANewerChoiceOrRestartADifferentAttempt() = checkSession(folder = true) {
        val shown = state
        val first = FolderConnection(boost = FolderBoost(enabled = true))
        val after = first.copy(boost = first.boost.copy(preferSameCountry = false))
        ui.runOnIdle { home.onIntent(HomeIntent.SetFolderConnection(shown, "work", false, first)) }
        waitFor { state.groups.single().connection == first }
        ui.runOnIdle { home.onIntent(HomeIntent.SetFolderConnection(shown, "work", true, after)) }
        waitFor { messages.any { "Папка изменилась" in it } }
        assertEquals(first, runBlocking { repo.readLibrary().groups.single().connection })
        val stale = state.copy(snapshot = state.snapshot.copy(counterGeneration = -1L))
        ui.runOnIdle { home.onIntent(HomeIntent.SetFolderConnection(stale, "work", true, after, reconnect = true)) }
        waitFor { messages.any { "источник изменился" in it } }
        assertEquals(first, runBlocking { repo.readLibrary().groups.single().connection })
        assertEquals(listOf(RunMode.PROXY), starts)
        assertEquals("a", settingsId())
    }

    @Test fun confirmedBoostApplyRestartsOnlyTheApprovedProxyAndLeavesAPendingVpnChoiceAlone() = checkSession(folder = true) {
        val updated = FolderConnection(boost = FolderBoost(enabled = true))
        ui.runOnIdle { home.onIntent(HomeIntent.SetFolderConnection(state, "work", false, updated, reconnect = true)) }
        waitFor { starts.size == 2 && state.snapshot.state == ConnectionState.CONNECTED || messages.isNotEmpty() }
        assertEquals(messages.joinToString(), listOf(RunMode.PROXY, RunMode.PROXY), starts)
        assertTrue("Boost must keep the active local proxy usable", credentials.size == 2 && credentials[0] == credentials[1])
        assertEquals("work", state.settings.selectedFolderId)
        assertEquals("a", state.snapshot.activeProfileId)
        assertNull(shadowOf(ui.activity).nextStartedActivityForResult)
        runBlocking { settings.setMode(RunMode.FULL_VPN) }
        waitFor { state.settings.mode == RunMode.FULL_VPN }
        ui.runOnIdle { home.onIntent(HomeIntent.SetFolderConnection(state, "work", false, FolderConnection(), reconnect = true)) }
        waitFor { messages.any { "режим" in it.lowercase() } }
        assertEquals(2, starts.size)
        assertEquals(RunMode.PROXY, state.snapshot.mode)
        assertNull(shadowOf(ui.activity).nextStartedActivityForResult)
    }

    @Test fun buttonsFromAnEarlierSwitchCannotLaunchOrDismissALaterQuestion() = checkSession {
        fun ask(): HomeReview {
            ui.runOnIdle { home.onIntent(HomeIntent.SelectProfile("b")) }
            waitFor { state.nextSourceName == "Резерв" }
            return checkNotNull(state.review)
        }
        val old = ask()
        ui.onNodeWithText("Отмена").performClick()
        waitFor { state.review == null }
        val current = ask()
        assertNotSame(old, current)
        ui.runOnIdle {
            home.onIntent(HomeIntent.AnswerReview(old, true))
            home.onIntent(HomeIntent.AnswerReview(old, false))
        }
        ui.waitForIdle()
        assertSame(current, state.review)
        assertNull(shadowOf(ui.activity).nextStartedActivityForResult)
        ui.onNodeWithText("Отмена").performClick()
        waitFor { state.review == null }
        assertEquals(listOf(RunMode.PROXY), starts)
        assertEquals("a", settingsId())
    }

    @Test fun changingFolderDoesNotReplaceTheRunningProxyOrSelectionUntilTheMatchingGrant() = checkSession {
        fun choose() {
            ui.runOnIdle { home.onIntent(HomeIntent.SelectFolder("work")) }
            waitFor { state.nextSourceName == "База" }
            ui.onNodeWithTag("source_change_dialog").assertIsDisplayed()
            ui.onNodeWithTag("switch_impact").assertTextContains("VPN", substring = true)
        }
        fun confirm() {
            val shown = checkNotNull(state.review)
            ui.onNode(hasText("Сменить") and hasAnyAncestor(hasTestTag("source_change_dialog"))).performClick()
            ui.runOnIdle { home.onIntent(HomeIntent.AnswerReview(shown, true)) }
        }
        choose()
        capture("android-source-change-150", dialog = true)
        ui.onNodeWithText("После смены · База").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Отмена").performClick()
        waitFor { state.review == null }
        assertNull(shadowOf(ui.activity).nextStartedActivityForResult)
        choose()
        confirm()
        val first = request()
        assertEquals("a", settingsId())
        assertNull(state.settings.selectedFolderId)
        reply(first, false)
        waitFor { messages.any { "не разрешил" in it } }
        assertEquals("a", settingsId())
        assertEquals("a", state.snapshot.activeProfileId)
        assertEquals(ConnectionState.CONNECTED, state.snapshot.state)
        assertEquals(RunMode.PROXY, state.snapshot.mode)
        assertEquals(1, starts.size)

        choose()
        confirm()
        val late = request()
        ui.runOnIdle { home.onIntent(HomeIntent.Disconnect) }
        waitFor { state.snapshot.state == ConnectionState.DISCONNECTED }
        reply(late, true)
        waitFor { messages.any { "источник изменился" in it } }
        assertEquals(1, starts.size)
        assertEquals("a", settingsId())
        ui.runOnIdle { home.onIntent(HomeIntent.ToggleConnect) }
        waitFor { state.snapshot.state == ConnectionState.CONNECTED }
        choose()
        confirm()
        val switched = request()
        assertEquals("a", settingsId())
        reply(switched, true)
        waitFor {
            state.snapshot.activeProfileId == "b" &&
                state.settings.selectedFolderId == "work" &&
                state.snapshot.state == ConnectionState.CONNECTED
        }
        assertEquals("b", settingsId())
        ui.runOnIdle {
            home.onVpnPermissionResult(false)
            home.onVpnPermissionResult(true)
        }
        assertEquals(listOf(RunMode.PROXY, RunMode.PROXY, RunMode.FULL_VPN), starts)
        assertEquals(ConnectionState.CONNECTED, controller.snapshot.value.state)
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.onNodeWithText("VPN продолжит", substring = true).assertIsDisplayed()
        capture("android-background-vpn-150", dialog = true)
        ui.onNodeWithText("Остаться").performClick()
        assertEquals(ConnectionState.CONNECTED, controller.snapshot.value.state)
    }

    @Test fun changingTheLiveRouteOwnerIsGuardedAndFolderUndoRestoresOnlyAnAutomaticSelection() = checkSession {
        fun send(intent: HomeIntent) = ui.runOnIdle { home.onIntent(intent) }
        send(HomeIntent.MoveProfile("a", "work", 0))
        waitFor { messages.any { "Папка задаёт" in it } }
        assertEquals(listOf("b"), state.groups.single().profileIds)
        assertEquals("a", settingsId())
        assertNull(home.edits.undoOffer.value)
        send(HomeIntent.Disconnect)
        waitFor { state.snapshot.state == ConnectionState.DISCONNECTED }
        send(HomeIntent.SelectFolder("work"))
        waitFor { state.settings.selectedFolderId == "work" && state.settings.activeProfileId == "b" }
        val folder = state.groups.single()
        val target = FolderRemoval(folder)
        send(HomeIntent.DeleteGroup(target))
        waitFor { state.groups.isEmpty() && state.settings.selectedFolderId == null && home.edits.undoOffer.value != null }
        assertEquals("b", settingsId())
        val first = requireNotNull(home.edits.undoOffer.value)
        ui.runOnIdle { home.edits.undo(first) }
        waitFor { state.groups.singleOrNull()?.id == "work" && state.settings.selectedFolderId == "work" }
        assertEquals("b", settingsId())
        send(HomeIntent.DeleteGroup(target))
        waitFor { state.groups.isEmpty() && state.settings.selectedFolderId == null && home.edits.undoOffer.value != null }
        val second = requireNotNull(home.edits.undoOffer.value)
        send(HomeIntent.SelectProfile("a"))
        waitFor { state.settings.activeProfileId == "a" }
        ui.runOnIdle {
            home.edits.undo(first)
            home.edits.undo(second)
        }
        waitFor { state.groups.singleOrNull()?.id == "work" && home.edits.undoOffer.value == null }
        assertEquals("a", settingsId())
        assertNull(state.settings.selectedFolderId)
        send(HomeIntent.MoveProfile("a", "work", 0))
        waitFor { state.groups.first().profileIds == listOf("a", "b") }
        send(HomeIntent.DeleteGroup(target))
        waitFor { messages.any { "Состав папки изменился" in it } }
        assertEquals(listOf("a", "b"), state.groups.single().profileIds)
        assertEquals(1, starts.size)
    }

    private fun Controlled.settingsId() = runBlocking { settings.settings.first().activeProfileId }

    @Test fun modeRemainsPendingUntilAppliedFromTheConsoleAndCannotReplaceANewerChoice() = checkSession {
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.onNodeWithText("Прокси продолжит", substring = true).assertIsDisplayed()
        capture("android-background-proxy-150", dialog = true)
        ui.onNodeWithText("Остаться").performClick()
        fun set(mode: RunMode) {
            runBlocking { settings.setMode(mode) }
            waitFor { state.effectiveMode == mode }
        }
        fun openApply() {
            val apply = ui.onNodeWithTag("home_apply_mode")
            apply.performScrollTo().assertIsDisplayed()
            capture("android-mode-pending-150")
            apply.performClick()
            ui.onNodeWithTag("mode_change_dialog").assertIsDisplayed()
        }
        set(RunMode.FULL_VPN)
        assertEquals(RunMode.PROXY, state.snapshot.mode)
        openApply()
        capture("android-mode-confirm-150", dialog = true)
        ui.onNodeWithText("Отмена").performClick()
        waitFor { state.review == null }
        openApply()
        ui.onNodeWithText("Включить").performClick()
        val stale = request()
        set(RunMode.PROXY)
        reply(stale, true)
        waitFor { messages.any { "источник изменился" in it } }
        assertEquals(listOf(RunMode.PROXY), starts)
        set(RunMode.FULL_VPN)
        openApply()
        ui.onNodeWithText("Включить").performClick()
        reply(request(), true)
        waitFor { state.snapshot.state == ConnectionState.CONNECTED && state.snapshot.mode == RunMode.FULL_VPN }
        set(RunMode.PROXY)
        ui.onNodeWithTag("home_apply_mode").performScrollTo().performClick()
        ui.onNodeWithTag("switch_impact")
            .assertTextContains("только приложения", substring = true)
            .assertTextContains("127.0.0.1:2080", substring = true)
            .assertTextContains("без VPN LerNET", substring = true)
        ui.onNodeWithText("Включить").performClick()
        waitFor { state.snapshot.state == ConnectionState.CONNECTED && state.snapshot.mode == RunMode.PROXY }
        assertNull(shadowOf(ui.activity).nextStartedActivityForResult)
        assertEquals(listOf(RunMode.PROXY, RunMode.FULL_VPN, RunMode.PROXY), starts)
        assertEquals("a", settingsId())
    }
}
