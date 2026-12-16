package app.lernet.ui.home

import android.app.Application
import android.content.ClipboardManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.repo.RouteOwners
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.FailoverBanner
import app.lernet.engine.RunMode
import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.live.LiveReplyWindow
import app.lernet.engine.policy.PathReading
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.text.HomeWords
import app.lernet.engine.text.TrafficUnits
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.ConnectionNetworkInventory
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.LocalConnectionNetworkInventory
import app.lernet.ui.theme.LerNetTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h720dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeStatusTest : HomeScreenFixture() {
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
                    HomeScreen(
                        state,
                        {},
                        HomeNavigation(
                            HomeLibraryNavigation({}, onOpenConfig = {}),
                            onOpenSettings = {},
                            onOpenDiag = {},
                        ),
                        HomeReadings({}, sessionTrail = samples),
                    )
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
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(125, true) {
                    HomeScreen(
                        state,
                        {},
                        HomeNavigation(
                            HomeLibraryNavigation({}, onOpenConfig = {}),
                            onOpenSettings = {},
                            onOpenDiag = {},
                        ),
                        HomeReadings({}),
                    )
                }
            }
        }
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
                    HomeScreen(
                        state,
                        {},
                        HomeNavigation(
                            HomeLibraryNavigation({}, onOpenConfig = {}),
                            onOpenSettings = {},
                            onOpenDiag = {},
                        ),
                        HomeReadings({}, pathReading = reading),
                    )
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
                    HomeScreen(
                        state,
                        {},
                        HomeNavigation(
                            HomeLibraryNavigation({}, onOpenConfig = {}),
                            onOpenSettings = {},
                            onOpenDiag = {},
                        ),
                        HomeReadings({}),
                    )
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
                    HomeScreen(
                        model,
                        {},
                        HomeNavigation(
                            HomeLibraryNavigation({}, onOpenConfig = {}),
                            onOpenSettings = {},
                            onOpenDiag = {},
                        ),
                        HomeReadings({}),
                    )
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
                    HomeScreen(
                        state,
                        {},
                        HomeNavigation(
                            HomeLibraryNavigation({}, onOpenConfig = {}),
                            onOpenSettings = {},
                            onOpenDiag = { clicks++ },
                        ),
                        HomeReadings({}),
                    )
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
                    HomeScreen(
                        state,
                        { sent += it },
                        HomeNavigation(
                            HomeLibraryNavigation({}, onOpenConfig = {}),
                            onOpenSettings = {},
                            onOpenDiag = {},
                        ),
                        HomeReadings({}),
                    )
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
                            state,
                            {},
                            HomeNavigation(
                                HomeLibraryNavigation(
                                    {},
                                    onOpenConfig = { calls += it },
                                    onOpenRoutes = { calls += it },
                                ),
                                onOpenSettings = {},
                                onOpenDiag = {},
                                onOpenNetwork = { calls += "network" },
                            ),
                            HomeReadings({}),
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
}
