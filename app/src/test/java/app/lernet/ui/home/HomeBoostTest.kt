package app.lernet.ui.home

import android.app.Application
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.provider.Settings
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.Group
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.repo.RouteOwners
import app.lernet.engine.ConnectionCause
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.FailoverBanner
import app.lernet.engine.RunMode
import app.lernet.engine.boost.BoostAccess
import app.lernet.engine.boost.BoostAutoPlan
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostOmissions
import app.lernet.engine.boost.BoostOutcome
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.boost.BoostProbe
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.BoostServiceRoute
import app.lernet.engine.boost.BoostTraffic
import app.lernet.engine.boost.BoostTrafficWindow
import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.live.LiveReplyWindow
import app.lernet.engine.policy.LinkCheck
import app.lernet.engine.policy.PathReading
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.text.HomeWords
import app.lernet.engine.text.TrafficUnits
import app.lernet.review.recordFrame
import app.lernet.review.savedCandidate
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.ConnectionNetworkInventory
import app.lernet.ui.controls.AppearanceControls
import app.lernet.ui.controls.InspectorReading
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.LocalConnectionNetworkInventory
import app.lernet.ui.motion.rememberSystemMotionReduced
import app.lernet.ui.nav.SessionInspectorDrawer
import app.lernet.ui.theme.LerNetTheme
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h720dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeBoostTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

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

    private fun database(): HomeUiState {
        val members = listOf("de" to "Германия", "nl" to "Нидерланды").map { (id, name) ->
            val outbound = NormalizedOutbound(
                id, "proxy", "vless",
                """{"type":"vless","tag":"proxy","server":"$id.example","server_port":443,"uuid":"00000000-0000-4000-8000-000000000000"}""",
            )
            Profile(id, name, 0, 0, ProfileSource.VLESS, id, listOf(outbound), null, null)
        }
        val folder = Group(
            "base", "База", members.map { it.id }, autoFailover = true,
            connection = FolderConnection(boost = FolderBoost(enabled = true))
        )
        val home = HomeUiState(
            profiles = members, groups = listOf(folder),
            activeProfile = members.first(), engineAvailable = true, loading = false
        )
        return home.copy(settings = home.settings.copy(selectedFolderId = folder.id))
    }

    @Test fun linkCardUsesTheProxyAndOnlyFreshMeasurementsAtLargeScale() {
        val base = database()
        val session = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED, activeProfileId = "nl", mode = RunMode.PROXY,
            serverTcpMs = 37L, tunnelLatencyMs = 19L, reachability = TunnelReachability.VERIFIED,
            uplinkBps = 2_048, downlinkBps = 3_072, uplinkTotal = 23_101_117, downlinkTotal = 1_512_012_345,
            counterGeneration = 3L,
        )
        var now = 100_000L
        val samples = SessionTrail { now }
        samples.record(session.vpnStatus, "nl", 3, session.uplinkTotal - 2_048L, session.downlinkTotal - 3_072L)
        now += 1_000L
        samples.record(session.vpnStatus, "nl", 3, session.uplinkTotal, session.downlinkTotal)
        var state by mutableStateOf(base.copy(snapshot = session))
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    HomeScreen(state, {}, {}, {}, {}, {}, onOpenConfig = {}, sessionTrail = samples)
                }
            }
        }
        ui.onNodeWithText("Интернет через прокси").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("отвечает · 37 мс").assertExists()
        ui.onNodeWithText("↑ 2 КБ/с ↓ 3 КБ/с").performScrollTo().assertIsDisplayed()
        ui.onNodeWithTag("home_link_check_full").assertDoesNotExist()
        ui.onNodeWithText("Проверить выход").assertExists()
        val units = TrafficUnits
        val totals = HomeWords.pair(units.bytes(session.uplinkTotal), units.bytes(session.downlinkTotal))
        ui.onNodeWithText(totals).performScrollTo().assertIsDisplayed()
        capture("android-home-link-proxy-narrow")
        now += 6_001L
        ui.mainClock.advanceTimeBy(6_050)
        ui.onNodeWithText("Нет свежего замера").assertExists()
        ui.onNodeWithText("Б/с", substring = true).assertDoesNotExist()
        ui.runOnIdle {
            state = state.copy(snapshot = session.copy(waitingForNetwork = true))
            samples.record(state.snapshot.vpnStatus, "nl")
        }
        ui.onNodeWithText("Б/с", substring = true).assertDoesNotExist()
        ui.onNodeWithText("отвечает · 37 мс").assertDoesNotExist()
        ui.onNodeWithTag("home_link_check").assertDoesNotExist()
        ui.onNodeWithText("Сейчас работает прокси", substring = true).assertDoesNotExist()
        ui.onNodeWithText(HomeWords.WAIT_NETWORK_HINT).performScrollTo().assertIsDisplayed()
        capture("android-home-link-waiting")
    }

    @Test fun proxyAccessFollowsOnlyTheActualConnectedListenerAndCopiesPrivately() {
        val proxy = RunMode.PROXY
        val listener = LocalProxyAccess(2080, "test", "synthetic-password")
        val session = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED, activeProfileId = "de", mode = proxy,
        )
        val base = database()
        var state by mutableStateOf(base.copy(settings = base.settings.copy(mode = proxy), snapshot = session, proxyAccess = listener))
        ui.setContent { LerNetTheme { InstrumentAppearance(125, true) { HomeScreen(state, {}, {}, {}, {}, {}, onOpenConfig = {}) } } }
        val open = ui.onNodeWithTag("home_proxy_access")
        open.performScrollTo().assertIsDisplayed()
        capture("android-home-proxy-entry")
        open.performClick()
        ui.onNodeWithText(listener.password, substring = true).assertDoesNotExist()
        ui.onNodeWithTag("proxy_copy_password").performScrollTo().assertIsDisplayed().performClick()
        ui.runOnIdle {
            val clip = requireNotNull(ui.activity.getSystemService(ClipboardManager::class.java).primaryClip)
            check(clip.getItemAt(0).text.toString() == listener.password)
            check(clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true)
        }
        ui.onNodeWithText(listener.password, substring = true).assertDoesNotExist()
        ui.onNodeWithTag("proxy_reveal").performScrollTo().performClick()
        ui.onNodeWithText(listener.password, substring = true).assertIsDisplayed()
        ui.runOnIdle { state = state.copy(proxyAccess = LocalProxyAccess(2080, "test", "replacement")) }
        ui.onNodeWithTag("proxy_reveal").assertDoesNotExist()
        ui.onNodeWithText(listener.password, substring = true).assertDoesNotExist()
        open.performScrollTo().performClick()
        ui.onNodeWithText("replacement", substring = true).assertDoesNotExist()
        capture("android-home-proxy-access", true)
        ui.runOnIdle { state = state.copy(snapshot = ConnectionSnapshot.idle()) }
        open.assertDoesNotExist()
        ui.onNodeWithTag("proxy_copy_password").assertDoesNotExist()
    }

    @Test fun failedRemovalIsVisibleEvenWithBoostOffAndALateConfirmationCannotRestartAnything() {
        val dispatcher = StandardTestDispatcher()
        val runtime = BoostRuntime(
            CoroutineScope(dispatcher), now = { dispatcher.scheduler.currentTime + 1_000 },
            dispatcher = dispatcher
        )
        val intents = mutableListOf<HomeIntent>()
        val base = database()
        val group = base.groups.single()
        val disabled = group.copy(connection = group.connection.copy(boost = FolderBoost(enabled = false)))
        val state = base.copy(
            groups = listOf(disabled),
            snapshot = ConnectionSnapshot.idle().copy(
                state = ConnectionState.CONNECTED, activeProfileId = "de", reachability = TunnelReachability.VERIFIED
            )
        )
        var allowed = true
        var reset = false
        val route = BoostServiceRoute(BoostService("watch", "Видео", listOf("video.test"), "https://video.test/"), "sel")
        val plan = BoostPlan(
            "base", listOf(route),
            state.profiles.map {
                savedCandidate(it.id, requireNotNull(it.selectedOutbound()))
            },
            "block", true
        )
        runtime.attach(
            "test", plan,
            BoostAccess(
                { true }, { allowed }, { BoostNetwork.identify("fixture", "Мобильная сеть") },
                probe = { exit, _ -> if (exit.profileId == "de") BoostProbe(BoostOutcome.TIMEOUT) else BoostProbe.reply(22) },
                select = { _, tag -> tag == "nl" || reset }
            )
        )
        try {
            dispatcher.scheduler.advanceTimeBy(16_000)
            assertEquals("nl", runtime.activity.value.services["watch"]?.profileId)
            allowed = false
            dispatcher.scheduler.advanceTimeBy(2_000)
            ui.setContent {
                LerNetTheme {
                    InstrumentAppearance(125, true) {
                        HomeScreen(state, { intents += it }, {}, {}, {}, {}, onOpenConfig = {}, boostRuntime = runtime)
                    }
                }
            }
            val key = ui.onNodeWithTag("home_boost")
            key.assertTextEquals("Boost · сбой сброса").performScrollTo().performClick()
            ui.onNodeWithTag("folder-boost-toggle").assertIsOff()
            ui.onNodeWithText("Не удалось снять прежнее правило").assertIsDisplayed()
            val apply = ui.onNodeWithTag("boost-reconnect").performScrollTo().assertIsEnabled()
            capture("android-boost-removal-unconfirmed", dialog = true)
            apply.performClick()
            val confirm = ui.onNodeWithTag("boost-reconnect-confirm").assertIsEnabled()
            reset = true
            dispatcher.scheduler.advanceTimeBy(2_000)
            confirm.assertIsNotEnabled()
            ui.onNodeWithText("Сеанс уже изменился", substring = true).assertExists()
            ui.onNodeWithText("Назад").performClick()
            ui.onNodeWithTag("boost-reconnect").assertDoesNotExist()
            ui.onNodeWithText("Назад").performClick()
            key.assertTextEquals("Boost · выкл.")
            assertTrue(intents.isEmpty())
        } finally {
            runtime.detach()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun deferredCrashReportRemainsAvailableEvenIfTheLibraryIsEmpty() {
        val sent = mutableListOf<HomeIntent>()
        val state = HomeUiState(loading = false, offerLastLogs = true)
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    HomeScreen(state, { sent += it }, {}, {}, {}, {})
                }
            }
        }
        ui.onNodeWithTag("home_crash_save").performScrollTo().assertIsDisplayed()
        capture("android-journal-deferred-before-import")
        ui.onNodeWithTag("home_crash_dismiss").performScrollTo().assertIsDisplayed().performTouchInput { click(center) }
        ui.runOnIdle { assertEquals(listOf(HomeIntent.DismissLastLogs), sent) }
        ui.onNodeWithTag("first_review").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aPreviousCrashOfferCanBeDeclinedWithLargeLetters() {
        val model = database().copy(offerLastLogs = true)
        val sent = mutableListOf<HomeIntent>()
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    HomeScreen(model, { sent += it }, {}, {}, {}, {}, onOpenConfig = {})
                }
            }
        }
        ui.onNodeWithText("Сохранить последний журнал").performScrollTo().assertIsDisplayed()
        capture("android-home-last-log-short")
        ui.onNodeWithText("Закрыть").performScrollTo().assertIsDisplayed().performTouchInput { click(center) }
        ui.runOnIdle { assertEquals(listOf(HomeIntent.DismissLastLogs), sent) }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aFullProbeNeedsFreshConsentAfterAnInterveningSession() {
        val sent = mutableListOf<HomeIntent>()
        val idle = database()
        var state by mutableStateOf(idle)
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    HomeScreen(state, { sent += it }, {}, {}, {}, {}, onOpenConfig = {})
                }
            }
        }
        fun open() = ui.onNodeWithTag("home_link_check_full").performScrollTo().assertIsDisplayed()
            .performTouchInput { click(center) }
        val confirm = ui.onNodeWithText(LinkCheck.FULL_CONFIRM_TITLE)
        open()
        confirm.assertExists()
        ui.onNode(hasText("Германия") and hasAnyAncestor(isDialog())).assertExists()
        capture("android-full-probe-consent-150", dialog = true)
        ui.runOnIdle {
            state = idle.copy(
                snapshot = ConnectionSnapshot.idle().copy(
                    state = ConnectionState.CONNECTED, activeProfileId = "de",
                )
            )
        }
        confirm.assertDoesNotExist()
        ui.runOnIdle { state = idle }
        confirm.assertDoesNotExist()
        open()
        ui.onNodeWithText(ui.activity.getString(R.string.cancel)).assertIsDisplayed().performTouchInput { click(center) }
        confirm.assertDoesNotExist()
        ui.runOnIdle { assertTrue(sent.none { it is HomeIntent.ProbeProfileFull }) }
        open()
        ui.onNodeWithText(LinkCheck.FULL_CONFIRM).assertIsDisplayed().performTouchInput { click(center) }
        ui.runOnIdle {
            val request = sent.filterIsInstance<HomeIntent.ProbeProfileFull>().single()
            val profile = requireNotNull(idle.activeProfile)
            assertEquals("de", request.profile.id)
            assertTrue(request.current(idle.intentEpoch, idle.snapshot, profile, idle.settings))
            assertFalse(request.current(idle.intentEpoch + 1L, idle.snapshot, profile, idle.settings))
            assertFalse(request.current(idle.intentEpoch, idle.snapshot.copy(networkGeneration = 3), profile, idle.settings))
            assertFalse(request.current(idle.intentEpoch, idle.snapshot, profile.copy(selectedOutboundId = "new"), idle.settings))
            assertFalse(request.current(idle.intentEpoch, idle.snapshot, profile, idle.settings.copy(healthUrl = "https://new.test/")))
            assertTrue(profile.sameProbeTarget(profile.copy(name = "Новое название")))
            assertFalse(profile.sameProbeTarget(profile.copy(selectedOutboundId = "other")))
            assertFalse(profile.sameProbeTarget(null))
        }
    }

    @Test fun restartingBoostRequiresConsentForTheCurrentLaunchAndIgnoresTrafficTicks() {
        val session = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED, activeProfileId = "de", counterGeneration = 9L,
            reachability = TunnelReachability.VERIFIED, activeOutboundId = "out",
        )
        var state by mutableStateOf(database().copy(snapshot = session, intentEpoch = 5))
        val sent = mutableListOf<HomeIntent>()
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    HomeScreen(state, { sent += it }, {}, {}, {}, {}, onOpenConfig = {})
                }
            }
        }
        ui.onNodeWithTag("home_boost").performScrollTo().performClick()
        ui.onNodeWithTag("boost-reconnect").performScrollTo().performClick()
        val approve = ui.onNodeWithTag("boost-reconnect-confirm")
        approve.assertIsEnabled()
        ui.runOnIdle { state = state.copy(snapshot = session.copy(tunnelLatencyMs = 57, downlinkTotal = 100L)) }
        approve.assertIsEnabled()
        ui.runOnIdle { state = state.copy(snapshot = session.copy(counterGeneration = 10L)) }
        approve.assertIsNotEnabled()
        capture("android-boost-restart-expired", true)
        val layouts = mutableListOf<TextLayoutResult>()
        ui.onNodeWithText("Переподключить", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(1, layouts.single().lineCount)
        ui.onNodeWithText("Назад").performClick()
        ui.onNodeWithTag("folder-boost-statistics").performScrollTo().performClick()
        ui.onNodeWithTag("boost-reconnect").performScrollTo().performClick()
        approve.assertIsEnabled()
        ui.runOnIdle { state = state.copy(intentEpoch = 7) }
        approve.assertIsNotEnabled()
        ui.onNodeWithText("Назад").performClick()
        ui.onNodeWithText("Статистика Boost").assertIsDisplayed()
        assertTrue(sent.isEmpty())
        ui.onNodeWithTag("boost-reconnect").performScrollTo().performClick()
        approve.assertIsEnabled().performClick()
        assertTrue((sent.single() as HomeIntent.SetFolderConnection).reconnect)
    }

    @Test fun stoppingNeedsFreshConsentEvenWhenTheSameCassetteImmediatelyReconnects() {
        val session = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED, activeProfileId = "de",
            reachability = TunnelReachability.VERIFIED, activeOutboundId = "out"
        )
        var state by mutableStateOf(database().copy(snapshot = session, intentEpoch = 5))
        val sent = mutableListOf<HomeIntent>()
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(130, true) {
                    HomeScreen(state, { sent += it }, {}, {}, {}, {}, onOpenConfig = {})
                }
            }
        }
        val power = ui.onNodeWithContentDescription(ui.activity.getString(R.string.disconnect))
        power.performScrollTo().performClick()
        ui.onNodeWithText("Остановить VPN?").assertIsDisplayed()
        ui.runOnIdle { state = state.copy(snapshot = session.copy(tunnelLatencyMs = 57)) }
        ui.onNodeWithText("Остановить VPN?").assertIsDisplayed()
        ui.runOnIdle { state = state.copy(intentEpoch = 7) }
        ui.onNodeWithText("Остановить VPN?").assertDoesNotExist()
        ui.runOnIdle {
            assertTrue(sent.isEmpty())
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        }
        power.performClick()
        capture("android-home-stop-current", true)
        ui.onNodeWithText("Остановить").performTouchInput { click(center) }
        ui.runOnIdle {
            val stop = sent.single() as HomeIntent.StopSession
            assertEquals(7L, stop.origin.epoch)
            assertEquals("out", stop.origin.outboundId)
        }
    }

    @Test fun theConsoleShowsADeferredCheckOnlyUntilTheNetworkOrResultChanges() {
        val session = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED, activeProfileId = "de",
            reachability = TunnelReachability.UNCHECKED
        )
        var state by mutableStateOf(database().copy(snapshot = session))
        var reading by mutableStateOf<PathReading?>(PathReading.Waiting(49))
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(125, true) {
                    HomeScreen(state, {}, {}, {}, {}, {}, onOpenConfig = {}, pathReading = reading)
                }
            }
        }
        val timer = ui.onNodeWithText("Проверим через 49 с")
        timer.assertIsDisplayed()
        ui.onNodeWithTag("home_state").assertTextEquals("Ждём проверки")
        capture("android-home-path-deferred")
        ui.runOnIdle { state = state.copy(snapshot = session.copy(reachability = TunnelReachability.RETRYING)) }
        timer.assertIsDisplayed()
        ui.onNodeWithTag("home_state").assertTextEquals("Пока нет ответа")
        ui.runOnIdle { state = state.copy(snapshot = session.copy(waitingForNetwork = true)) }
        timer.assertDoesNotExist()
        ui.onNodeWithTag("home_state").assertTextEquals("Ждём сеть")
        ui.runOnIdle { state = state.copy(snapshot = session.copy(reachability = TunnelReachability.VERIFIED)) }
        timer.assertDoesNotExist()
        ui.onNodeWithTag("home_state").assertTextEquals("Подключено")
        ui.runOnIdle {
            reading = PathReading.Checking
            state = state.copy(snapshot = session)
        }
        ui.onNodeWithTag("home_state").assertTextEquals("Проверяем соединение…")
        timer.assertDoesNotExist()
    }

    @Test fun confirmedPartialSilenceIsExplainedUntilTheLinkDisappears() {
        val session = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED, activeProfileId = "de",
            reachability = TunnelReachability.VERIFIED, channel = ChannelHealth.PIPE_SILENT,
            pipeSilentCount = 1, pipeTunnelCount = 3
        )
        var state by mutableStateOf(database().copy(snapshot = session))
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(115, true) {
                    HomeScreen(state, {}, {}, {}, {}, {}, onOpenConfig = {})
                }
            }
        }
        val warning = ui.onNodeWithText("Без ответа · 1 из 3")
        warning.assertIsDisplayed()
        ui.onNodeWithTag("home_delayed").assertIsDisplayed()
        ui.onNodeWithTag("home_state", useUnmergedTree = true).assertTextEquals("Подключено")
        capture("android-home-partial-silence")
        ui.onNodeWithText("Туннель не отвечает").assertDoesNotExist()
        ui.onNodeWithTag("home_wait_open").performScrollTo().assertIsDisplayed()
        ui.runOnIdle { state = state.copy(snapshot = session.copy(waitingForNetwork = true)) }
        warning.assertDoesNotExist()
    }

    @Test fun theConsoleNeverCallsAVerifiedTunnelBrokenAfterOneDirectDial() {
        val snapshot = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED, activeProfileId = "de",
            reachability = TunnelReachability.VERIFIED, channel = ChannelHealth.HOP_DOWN
        )
        val model = database().copy(snapshot = snapshot)
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(100, true) {
                    HomeScreen(model, {}, {}, {}, {}, {}, onOpenConfig = {})
                }
            }
        }
        capture("android-home-tunnel-valid")
        ui.onNodeWithText("Сервер не отвечает").assertDoesNotExist()
        ui.onNodeWithText("Сервер отвечает, но часть запросов через VPN не завершилась").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aSlowStreamIsExplainedWithoutTurningTheWholeConnectionRed() {
        val session = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED, activeProfileId = "de",
            reachability = TunnelReachability.VERIFIED, channel = ChannelHealth.TUNNEL_DEAD,
            pipeSilentCount = 2, pipeTunnelCount = 2,
            liveReplies = LiveReplyWindow(2, 2, 0)
        )
        var state by mutableStateOf(database().copy(snapshot = session))
        var clicks = 0
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    HomeScreen(state, {}, {}, {}, { clicks++ }, {}, onOpenConfig = {})
                }
            }
        }
        ui.onNodeWithTag("home_wait_open").assertDoesNotExist()
        ui.onNodeWithText("Туннель не отвечает").assertDoesNotExist()
        ui.runOnIdle { state = state.copy(snapshot = session.copy(liveReplies = LiveReplyWindow(2, 2, 1))) }
        ui.onNodeWithText("Ждут ответа · 1 из 2").assertIsDisplayed()
        capture("android-home-delayed-console")
        ui.onNodeWithText("Ждут ответа не меньше 8 с", substring = true).performScrollTo().assertIsDisplayed()
        val open = ui.onNodeWithTag("home_wait_open").performScrollTo().assertIsDisplayed()
        capture("android-home-delayed-action")
        open.performTouchInput { click(center) }
        ui.runOnIdle {
            assertEquals(1, clicks)
            state = state.copy(snapshot = session.copy(waitingForNetwork = true))
        }
        ui.onNodeWithTag("home_wait_open").assertDoesNotExist()
        ui.onNodeWithText("Ждут ответа · 1 из 2").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun verifiedTrafficAndTheNextSavedSelectionHaveIndependentIndicators() {
        val banner = FailoverBanner("Германия", "Нидерланды", "База", selectionWriteFailed = true)
        val connected = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED, activeProfileId = "nl", banner = banner,
            reachability = TunnelReachability.VERIFIED,
        )
        val db = database()
        var state by mutableStateOf(db.copy(activeProfile = db.profiles.last(), snapshot = connected))
        val sent = mutableListOf<HomeIntent>()
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    HomeScreen(state, { sent += it }, {}, {}, {}, {}, onOpenConfig = {})
                }
            }
        }
        ui.onNodeWithText("Работает резерв").assertIsDisplayed()
        ui.onNodeWithTag("home_reserve").assertIsDisplayed()
        ui.runOnIdle { state = state.copy(snapshot = connected.copy(liveReplies = LiveReplyWindow(2, 2, 1))) }
        ui.onNodeWithText("Работает резерв").assertDoesNotExist()
        ui.onNodeWithText("Ждут ответа · 1 из 2").assertIsDisplayed()
        ui.onNodeWithTag("home_reserve").assertDoesNotExist()
        ui.onNodeWithTag("home_delayed").performTouchInput { click(center) }
        ui.onNodeWithTag("home_wait_open").assertIsDisplayed()
        ui.runOnIdle { state = state.copy(snapshot = connected) }
        ui.onNodeWithText("Резерв отвечает").performScrollTo().assertIsDisplayed()
        ui.onNodeWithTag("home_backup_write_failed").performScrollTo().assertIsDisplayed()
        capture("android-home-failover-write-failed")
        ui.onNodeWithTag("home_failover_dismiss").performScrollTo().assertIsDisplayed().performTouchInput { click(center) }
        ui.waitForIdle()
        assertSame(banner, (sent.single() as HomeIntent.DismissBanner).banner)
        ui.runOnIdle { state = state.copy(snapshot = connected.copy(banner = null)) }
        ui.onNodeWithText("Работает резерв").assertDoesNotExist()
        ui.onNodeWithTag("home_reserve").assertDoesNotExist()
        ui.onNodeWithTag("home_failover").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun failoverAndBothSystemHintsHaveIndependentTouchableActionsAfterExpanding() {
        val banner = FailoverBanner("Германия", "Нидерланды", "База")
        val starting = ConnectionSnapshot.idle().copy(state = ConnectionState.CONNECTED, activeProfileId = "nl", banner = banner)
        val db = database()
        var state by mutableStateOf(
            db.copy(
                activeProfile = db.profiles.last(), snapshot = starting,
                showLockdownHint = true, showNotificationHint = true
            )
        )
        val sent = mutableListOf<HomeIntent>()
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    HomeScreen(state, { sent += it }, {}, {}, {}, {}, onOpenConfig = {})
                }
            }
        }
        fun tap(tag: String) {
            ui.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performTouchInput { click(center) }
            ui.waitForIdle()
        }
        ui.onNodeWithText("Резерв отвечает").assertDoesNotExist()
        ui.onNodeWithText("Работает резерв").assertDoesNotExist()
        ui.onNodeWithText("Смена конфига").performScrollTo().assertIsDisplayed()
        ui.runOnIdle { state = state.copy(snapshot = starting.copy(reachability = TunnelReachability.VERIFIED)) }
        ui.onNodeWithText("Резерв отвечает").performScrollTo().assertIsDisplayed()
        ui.onNodeWithTag("home_attention_more").performScrollTo()
        capture("android-home-failover-confirmed")
        tap("home_attention_more")
        tap("home_lockdown_settings")
        val host = Shadows.shadowOf(ui.activity)
        assertEquals(Settings.ACTION_VPN_SETTINGS, host.nextStartedActivity.action)
        ui.onNodeWithTag("home_lockdown_dismiss").performScrollTo()
        capture("android-home-lockdown-actions")
        tap("home_lockdown_dismiss")
        tap("home_notifications_settings")
        val notifications = host.nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, notifications.action)
        assertEquals(ui.activity.packageName, notifications.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        ui.onNodeWithTag("home_notifications_dismiss").performScrollTo()
        capture("android-home-notification-actions")
        tap("home_notifications_dismiss")
        tap("home_failover_dismiss")
        assertEquals(listOf(HomeIntent.DismissLockdownHint, HomeIntent.DismissNotificationHint, HomeIntent.DismissBanner(banner)), sent)
        assertSame(banner, (sent.last() as HomeIntent.DismissBanner).banner)
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun newFailureClosesThePreviousDetailsAndOffersCleanRecoveryActions() {
        val first = ConnectionSnapshot.idle().copy(
            state = ConnectionState.FAILED, activeProfileId = "de",
            cause = ConnectionCause.DialFailure("reset at example.test:443\nAuthorization: Bearer private-token")
        )
        var state by mutableStateOf(database().copy(snapshot = first))
        var opened = 0
        val sent = mutableListOf<HomeIntent>()
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    HomeScreen(state, { sent += it }, { opened++ }, {}, {}, {}, onOpenConfig = {})
                }
            }
        }
        ui.onNodeWithTag("home_failed_details").performScrollTo().performClick()
        ui.onNodeWithText("reset at example.test:443", substring = true).performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("private-token", substring = true).assertDoesNotExist()
        ui.onNodeWithTag("home_failed_copy").performScrollTo().performClick()
        val clipboard = ui.activity.getSystemService(ClipboardManager::class.java)
        val copied = clipboard.primaryClip!!.getItemAt(0).text.toString()
        assertTrue(copied.contains("reset at example.test:443"))
        assertFalse(copied.contains("private-token"))
        capture("android-home-failure-details")
        ui.runOnIdle { state = state.copy(snapshot = first.copy(cause = ConnectionCause.TlsFailure("other detail"))) }
        ui.onNodeWithText("other detail").assertDoesNotExist()
        ui.onNodeWithTag("home_failed_copy").assertDoesNotExist()
        ui.onNodeWithTag("home_failed_retry").performScrollTo().performTouchInput { click(center) }
        ui.onNodeWithTag("home_failed_library").performScrollTo().performTouchInput { click(center) }
        ui.waitForIdle()
        assertEquals(1, opened)
        assertEquals(listOf(HomeIntent.ToggleConnect), sent)
        capture("android-home-failure-next")
    }

    @Test fun oneTouchDistinguishesArmedMissingObservingAndStoppedWithoutSendingAnyTraffic() {
        val dispatcher = StandardTestDispatcher()
        val runtime = BoostRuntime(CoroutineScope(dispatcher), now = { 10_000 }, dispatcher = dispatcher)
        val intents = mutableListOf<HomeIntent>()
        var state by mutableStateOf(database())
        var scale by mutableStateOf(100)
        val connected = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED,
            activeProfileId = "de", serverTcpMs = 46, reachability = TunnelReachability.VERIFIED
        )
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(scale, true) {
                    HomeScreen(state, { intents += it }, {}, {}, {}, {}, onOpenConfig = {}, boostRuntime = runtime)
                }
            }
        }
        val key = ui.onNodeWithTag("home_boost")
        key.assertTextEquals("Boost · при старте").assertIsDisplayed().performTouchInput { click(center) }
        ui.onNodeWithText("Нет подключения").assertIsDisplayed()
        ui.onNodeWithText("Папка · База").assertIsDisplayed()
        ui.onNodeWithText("Проверок пока нет").performScrollTo().assertIsDisplayed()
        ui.onNodeWithTag("boost-traffic").assertDoesNotExist()
        ui.onNodeWithTag("boost_report_settings").performClick()
        ui.onNodeWithTag("folder-boost-toggle").assertIsOn()
        ui.onNodeWithText("Назад").performClick()
        ui.runOnIdle { state = state.copy(snapshot = connected) }
        key.assertTextEquals("Boost · не запущен").performTouchInput { click(center) }
        ui.onNodeWithText("В этом сеансе Boost не запущен").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Назад").performClick()
        val plan = BoostPlan(
            "base", emptyList(),
            state.profiles.map {
                savedCandidate(it.id, requireNotNull(it.selectedOutbound()))
            },
            "block", true, BoostAutoPlan("proxy", emptyList())
        )
        val window = BoostTrafficWindow()
        runtime.attach(
            "test", plan,
            BoostAccess(
                { true }, { true }, { BoostNetwork.identify("fixture", "Мобильная сеть") },
                probe = { _, _ -> error("Unsolicited probe") }, select = { _, _ -> error("Unsolicited switch") },
                traffic = { window.sample(10_000) }
            )
        )
        try {
            fun tick() {
                dispatcher.scheduler.advanceTimeBy(1_000)
                dispatcher.scheduler.runCurrent()
            }
            dispatcher.scheduler.runCurrent()
            key.assertTextEquals("Boost · ждём данные")
            val excluded = BoostOmissions(10_000)
            for (port in listOf(443, 8443)) {
                BoostTraffic.userHttps(
                    "outside-$port", "private.example", port, "udp", "tun-in", "proxy",
                    10_000, null, 24, 72, excluded
                )
            }
            window.update(emptyList(), 10_000, reset = true, excluded = excluded)
            tick()
            key.assertTextEquals("Boost · наблюдаем").performClick()
            ui.onNodeWithText("Есть UDP на порту 443", substring = true).performScrollTo().assertIsDisplayed()
            val details = ui.onNodeWithTag("boost_coverage_details")
            details.performScrollTo().performClick()
            ui.onNodeWithText("Есть соединения на других портах", substring = true).performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("private.example", substring = true).assertDoesNotExist()
            capture("android-home-boost-coverage", dialog = true)
            details.performScrollTo().performClick()
            ui.onNodeWithText("Есть соединения на других портах", substring = true).assertDoesNotExist()
            ui.onNodeWithText("Закрыть").performClick()
            window.beginSession()
            val replies = List(120) { BoostTraffic("id-$it", "video.example", "proxy", 10_000, null, 24, 72) }
            window.update(replies, 10_000, reset = true)
            tick()
            key.assertTextEquals("Boost · 120/120")
            capture("android-home-boost-observing")
            key.performTouchInput { click(center) }
            ui.onNodeWithText("Статистика Boost").assertIsDisplayed()
            ui.onNodeWithText("С ответом · 120   Без ответа · 0").assertIsDisplayed()
            ui.onNodeWithText("video.example").assertDoesNotExist()
            ui.onNodeWithText("Папка · База").assertIsDisplayed()
            ui.onNodeWithText("Обычные ответы видны на графике.", substring = true).assertExists()
            capture("android-home-boost-report", dialog = true)
            val paused = connected.copy(
                channel = ChannelHealth.PIPE_SILENT,
                pipeSilentCount = 2, pipeTunnelCount = 2,
                liveReplies = LiveReplyWindow(2, 2, 2)
            )
            ui.runOnIdle { state = state.copy(snapshot = paused) }
            ui.onNodeWithTag("home_wait_open").assertExists()
            ui.onNodeWithText("С ответом · 120   Без ответа · 0").assertIsDisplayed()
            // Changing the active connection or the geometry of the key cannot close an open report.
            ui.runOnIdle {
                scale = 150
                state = state.copy(snapshot = connected.copy(activeProfileId = "nl"))
            }
            ui.onNodeWithText("С ответом · 120   Без ответа · 0").assertIsDisplayed()
            capture("android-home-boost-resized", dialog = true)
            ui.runOnIdle {
                scale = 100
                state = state.copy(snapshot = connected)
            }
            window.interrupt()
            tick()
            ui.onNodeWithText("Восстанавливаем наблюдение").assertIsDisplayed()
            ui.onNodeWithText("До перерыва · с ответом 120 из 120").assertIsDisplayed()
            capture("android-home-boost-interrupted", dialog = true)
            ui.onNodeWithText("Закрыть").performClick()
            key.assertTextEquals("Boost · нет данных").performClick()
            window.update(replies, 10_000, reset = true)
            tick()
            ui.onNodeWithText("С ответом · 120   Без ответа · 0").assertIsDisplayed()
            ui.onNodeWithText("В наблюдении был перерыв", substring = true).assertIsDisplayed()
            ui.onNodeWithTag("boost_report_settings").performClick()
            ui.onNodeWithTag("folder-boost-toggle").assertIsOn()
            ui.onNodeWithText("Назад").performClick()
            // The late snapshot is still present in the runtime after the stop.
            ui.runOnIdle { state = state.copy(snapshot = ConnectionSnapshot.idle()) }
            key.assertTextEquals("Boost · при старте").performClick()
            ui.onNodeWithText("Нет подключения").assertIsDisplayed()
            ui.onNodeWithText("С ответом · 120 Без ответа · 0").assertDoesNotExist()
            ui.onNodeWithTag("boost-traffic").performScrollTo().performClick()
            ui.onNodeWithText("С ответом · 120").assertIsDisplayed()
            ui.onNodeWithTag("boost_volume_back").performClick()
            ui.onNodeWithText("Закрыть").performClick()
            ui.runOnIdle { state = state.copy(settings = state.settings.copy(selectedFolderId = null)) }
            key.assertDoesNotExist()
            ui.runOnIdle { assertTrue(intents.isEmpty()) }
        } finally {
            runtime.detach()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aShortPhoneWithLargeLettersCanReachAndCancelSetup() {
        val model = database()
        val sent = mutableListOf<HomeIntent>()
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    HomeScreen(model, { sent += it }, {}, {}, {}, {}, onOpenConfig = {})
                }
            }
        }
        val key = ui.onNodeWithTag("home_boost").performScrollTo().assertIsDisplayed()
        capture("android-home-boost-short")
        key.performTouchInput { click(center) }
        ui.onNodeWithTag("folder-boost-statistics").performScrollTo().assertIsDisplayed()
        capture("android-home-boost-setup-short", dialog = true)
        ui.onNodeWithText("Назад").performClick()
        ui.onNodeWithTag("home_profile_change").performScrollTo().assertIsDisplayed()
        assertTrue(sent.isEmpty())
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aProfileShowsTheActualOwnerAndTheNetworkMediumWithoutPublishingTheSsid() {
        val db = database()
        var state by mutableStateOf(db.copy(settings = db.settings.copy(selectedFolderId = null)))
        var scale by mutableStateOf(150)
        val inventory = ConnectionNetworkInventory(
            current = ConnectionNetworkFacts("wifi", ssid = "do-not-show")
        )
        val calls = mutableListOf<String>()
        ui.setContent {
            LerNetTheme {
                CompositionLocalProvider(LocalConnectionNetworkInventory provides inventory) {
                    InstrumentAppearance(scale, true) {
                        HomeScreen(
                            state, {}, {}, {}, {}, {}, onOpenRoutes = { calls += it }, onOpenNetwork = { calls += "network" },
                            onOpenConfig = { calls += it }
                        )
                    }
                }
            }
        }
        val rules = ui.onNodeWithTag("home_source_rules")
        rules.performScrollTo().assertTextContains("База").assertIsDisplayed()
        ui.onNodeWithTag("home_source_network").assertTextContains("Wi-Fi")
        ui.onNodeWithText("do-not-show", substring = true, useUnmergedTree = true).assertDoesNotExist()
        ui.onNodeWithTag("connection_path_strip", true).performScrollTo()
        capture("android-home-path-large")
        rules.performTouchInput { click(center) }
        assertEquals(listOf(RouteOwners.group("base")), calls)
        ui.runOnIdle { state = db }
        val details = ui.onNodeWithTag("home_profile_details", true)
        details.performScrollTo().performTouchInput { click(center) }
        ui.onNodeWithTag("cassette_edit_target").assertTextContains("Германия", substring = true)
        capture("android-home-folder-target", dialog = true)
        ui.runOnIdle { scale = 100 }
        ui.onNodeWithTag("cassette_edit_target").assertTextContains("Германия", substring = true)
        ui.runOnIdle { scale = 150 }
        ui.onNodeWithTag("cassette_edit_target").assertTextContains("Германия", substring = true)
        ui.runOnIdle { state = db.copy(activeProfile = db.profiles.last()) }
        ui.onNodeWithTag("cassette_inspection").assertDoesNotExist()
        details.performTouchInput { click(center) }
        ui.onNodeWithTag("cassette_edit_target").assertTextContains("Нидерланды", substring = true)
        ui.onNodeWithText("Редактор конфига").performScrollTo().performClick()
        assertEquals("nl", calls.last())
    }

    @Test
    @Config(qualifiers = "w568dp-h320dp-land-mdpi")
    fun aSidePullBeginsInsideTheBackInsetWithoutStealingTapsOrScrolling() {
        var taps = 0
        var opened = ""
        val position = ScrollState(0)
        val rows = (1..9).map { InspectorReading("Этап $it", "Доступен") }
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    SessionInspectorDrawer(
                        "Проверка пути", rows, { opened = "report" },
                        onJournal = { opened = "journal" }, onTrace = { opened = "trace" }
                    ) {
                        Box(Modifier.fillMaxSize().verticalScroll(position)) {
                            Box(Modifier.fillMaxWidth().height(900.dp), contentAlignment = Alignment.CenterEnd) {
                                Spacer(
                                    Modifier.fillMaxHeight().width(48.dp).clickable(onClickLabel = "Проверить касание у края") {
                                        taps++
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
        fun settle() {
            ui.mainClock.advanceTimeBy(800)
            ui.waitForIdle()
        }
        ui.onRoot().performTouchInput { click(Offset(width - 9f, centerY)) }
        settle()
        assertEquals(1, taps)
        ui.onRoot().performTouchInput { swipe(Offset(width - 10f, height * .78f), Offset(width - 12f, height * .22f)) }
        settle()
        assertTrue(position.value > 0)
        ui.onRoot().performTouchInput { swipeLeft(startX = width - 94f, endX = width * .38f) }
        settle()
        ui.onNodeWithTag("inspector_close").assertDoesNotExist()
        ui.onRoot().performTouchInput { swipeLeft(startX = width - 38f, endX = width * .38f) }
        settle()
        assertEquals(1, taps)
        ui.onNodeWithTag("inspector_close").assertIsDisplayed()
        ui.onNodeWithText("Этап 1").assertIsDisplayed()
        capture("android-inspector-short-top")
        ui.onNodeWithTag("inspector_journal").performScrollTo().assertIsDisplayed()
        settle()
        capture("android-inspector-short-actions")
        ui.onNodeWithTag("inspector_journal").performTouchInput { click(center) }
        settle()
        ui.onNodeWithTag("inspector_close").assertDoesNotExist()
        assertEquals("journal", opened)
        assertEquals(1, taps)
    }

    @Test fun motionFollowsAnAccessibilityChangeWhileVisibleAndTheEntireRowHasOneSwitch() {
        val resolver = ui.activity.contentResolver // Robolectric's in-memory settings only.
        val setting = Settings.Global.ANIMATOR_DURATION_SCALE
        Settings.Global.putFloat(resolver, setting, 1f)
        var reduced by mutableStateOf(false)
        val writes = mutableListOf<Boolean>()
        ui.setContent {
            LerNetTheme {
                val system = rememberSystemMotionReduced()
                InstrumentAppearance(100, reduced || system) {
                    AppearanceControls(100, reduced, {}, {
                        writes += it
                        reduced = it
                    })
                }
            }
        }
        val label = "Сейчас движение уже сокращено системой."
        val row = ui.onNodeWithTag("appearance_reduce")
        row.assertIsOff()
        ui.onNodeWithText(label).assertDoesNotExist()
        ui.runOnIdle {
            Settings.Global.putFloat(resolver, setting, 0f)
            resolver.notifyChange(Settings.Global.getUriFor(setting), null)
        }
        ui.waitUntil(5000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        row.assertIsOff().performTouchInput { click(centerLeft + Offset(12f, 0f)) }
        row.assertIsOn()
        ui.onNodeWithText(label).assertDoesNotExist()
        ui.runOnIdle {
            Settings.Global.putFloat(resolver, setting, 1f)
            resolver.notifyChange(Settings.Global.getUriFor(setting), null)
        }
        row.assertIsOn().performClick()
        row.assertIsOff()
        ui.waitUntil(5000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isEmpty() }
        assertEquals(listOf(true, false), writes)
    }
}
