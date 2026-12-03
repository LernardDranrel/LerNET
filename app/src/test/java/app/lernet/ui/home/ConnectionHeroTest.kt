package app.lernet.ui.home

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.config.model.Group
import app.lernet.config.repo.RouteOwners
import app.lernet.R
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnStatus
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConnectionHeroTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun connectingPowerControlLetsUserCancelTheSession() {
        var toggles = 0
        rule.setContent {
            LerNetTheme {
                Box(Modifier.width(320.dp)) {
                    ConnectionHero(
                        vpn = app.lernet.engine.policy.VpnStatus.STARTING,
                        status = "Подключение…",
                        enabled = true,
                        onToggle = { toggles++ },
                    )
                }
            }
        }
        rule.onNodeWithContentDescription("Отключить").assertIsEnabled().performClick()
        rule.runOnIdle { assertThat(toggles).isEqualTo(1) }
    }

    @Test
    fun emptyProfileCannotStartConnection() {
        var toggles = 0
        rule.setContent {
            LerNetTheme {
                ConnectionHero(
                    vpn = app.lernet.engine.policy.VpnStatus.OFF,
                    status = "Отключено",
                    enabled = false,
                    onToggle = { toggles++ },
                )
            }
        }
        rule.onNodeWithContentDescription("Подключить").assertIsNotEnabled()
        rule.runOnIdle { assertThat(toggles).isEqualTo(0) }
    }

    @Test
    fun stoppingKeepsItsOwnStatusAndDoesNotAskForAProfile() {
        val status = VpnStatus.STOPPING
        rule.setContent {
            LerNetTheme {
                ConnectionHero(vpn = status, status = status.text, enabled = false, onToggle = {})
            }
        }
        rule.onNodeWithContentDescription(status.text).assertIsNotEnabled()
        rule.onNodeWithText(status.text).assertIsDisplayed()
        rule.onNodeWithText(rule.activity.getString(R.string.home_choose_before_connect)).assertDoesNotExist()
    }

    @Test
    fun confirmedTimeoutNamesTheFaultAndKeepsTheStopAction() {
        val snapshot = ConnectionSnapshot.idle().copy(state = ConnectionState.CONNECTED, reachability = TunnelReachability.NO_REPLY)
        var stopped = false
        rule.setContent { LerNetTheme {
            ConnectionHero(vpn = snapshot.vpnStatus, status = snapshot.vpnStatus.text, enabled = true, onToggle = { stopped = true })
        } }
        rule.onNodeWithText("Нет ответа через VPN").assertIsDisplayed()
        rule.onNodeWithContentDescription("Отключить").assertIsEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Нет ответа через VPN")).performClick()
        rule.runOnIdle { assertThat(stopped).isTrue() }
    }

    @Test
    fun mobileHomeShowsServerAndTunnelLatency() {
        var openedOwner: String? = null
        var reachability by mutableStateOf(TunnelReachability.VERIFIED)
        var probeLatency by mutableStateOf<Long?>(147L)
        val profile = Profile(
            id = "selected",
            name = "Amsterdam · основной",
            createdAtEpochMs = 0,
            updatedAtEpochMs = 0,
            source = ProfileSource.VLESS,
            selectedOutboundId = "main",
            outbounds = emptyList(),
            subscriptionUrl = null,
            lastRefreshEpochMs = null,
        )
        rule.setContent {
            LerNetTheme {
                HomeScreen(
                    state = HomeUiState(
                        snapshot = ConnectionSnapshot.idle().copy(
                            state = ConnectionState.CONNECTED,
                            activeProfileId = profile.id,
                            serverTcpMs = 46,
                            reachability = reachability,
                        ),
                        activeProfile = profile,
                        profiles = listOf(profile),
                        engineAvailable = true,
                        probes = mapOf(profile.id to ProfileProbe(tcpMs = 46, reachable = true, tunnelMs = probeLatency, tunnelChecked = true)),
                    ),
                    onIntent = {},
                    onOpenDrawer = {},
                    onOpenSettings = {},
                    onOpenDiag = {},
                    onOpenRoutes = { openedOwner = it },
                    onRefreshHop = {},
                    onOpenExpert = {},
                )
            }
        }
        rule.onNodeWithContentDescription("Отключить").assertIsDisplayed()
        rule.onNodeWithContentDescription("Правила").assertIsEnabled().performClick()
        rule.runOnIdle { assertThat(openedOwner).isEqualTo(profile.id) }
        rule.onNodeWithTag("home_profile_name", useUnmergedTree = true).assertTextEquals(profile.name).assertIsDisplayed()
        // m1: one «Связь» card below the button; on a 844 dp screen it is reached by scrolling.
        rule.onNodeWithText("отвечает · 46 мс").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("работает · 147 мс").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Интернет через VPN").performScrollTo().assertIsDisplayed()
        val screenshot = File("build/reports/ui/mobile-home.png")
        screenshot.parentFile?.mkdirs()
        rule.runOnIdle {
            val view = rule.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            screenshot.outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
        rule.runOnIdle { reachability = TunnelReachability.UNCHECKED }
        rule.onNodeWithText("Проверяем соединение…").assertExists()
        rule.onNodeWithText("проверяем…").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("работает · 147 мс").assertDoesNotExist()

        rule.runOnIdle { reachability = TunnelReachability.NO_REPLY }
        rule.onNodeWithText("Нет ответа через VPN").assertExists()
        rule.onNodeWithText("нет ответа").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("отвечает · 46 мс").assertIsDisplayed()
        rule.onNodeWithText("работает · 147 мс").assertDoesNotExist()

        rule.runOnIdle {
            reachability = TunnelReachability.VERIFIED
            probeLatency = null
        }
        rule.onNodeWithText("Последняя проверка VPN").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("работает").assertIsDisplayed()
        rule.onNodeWithText("нет ответа").assertIsDisplayed()
    }

    @Test
    fun allConfigsDownShowsWhatWasTriedAndThatVpnIsHeld() {
        val profile = Profile(
            id = "selected", name = "Amsterdam", createdAtEpochMs = 0, updatedAtEpochMs = 0,
            source = ProfileSource.VLESS, selectedOutboundId = "main", outbounds = emptyList(),
            subscriptionUrl = null, lastRefreshEpochMs = null,
        )
        val now = System.currentTimeMillis()
        val report = app.lernet.engine.policy.FailoverReport(
            "Европа",
            listOf(
                app.lernet.engine.policy.FailoverAttempt("Frankfurt", "нет ответа · время истекло", now - 60_000),
                app.lernet.engine.policy.FailoverAttempt("Helsinki", "сервер отклонил соединение", now),
            ),
            "1 мин 10 с",
        )
        rule.setContent {
            LerNetTheme {
                HomeScreen(
                    state = HomeUiState(
                        snapshot = ConnectionSnapshot.idle().copy(
                            state = ConnectionState.RECONNECTING, activeProfileId = profile.id, tried = report,
                        ),
                        activeProfile = profile, profiles = listOf(profile), engineAvailable = true,
                        skippedRules = listOf("Блокнот на работе"),
                    ),
                    onIntent = {}, onOpenDrawer = {}, onOpenSettings = {}, onOpenDiag = {},
                    onOpenRoutes = {}, onRefreshHop = {},
                )
            }
        }
        rule.onNodeWithText("Нет связи · VPN держим").assertExists()
        rule.onNodeWithText("Конфиг из другой папки").assertExists()
        rule.onNodeWithText("Выключить VPN").assertExists()
        // H7: one hint at a time in the attention zone; the skipped-conditions card folds behind «Ещё 1».
        rule.onNodeWithText("Ещё 1").performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithText("Пропущенные условия").assertExists()
        rule.onNodeWithText("Все конфиги папки «Европа» недоступны").assertExists()
        rule.onNodeWithText("Helsinki").assertExists()
        val screenshot = File("build/reports/ui/mobile-home-all-configs-down.png")
        screenshot.parentFile?.mkdirs()
        rule.runOnIdle {
            val view = rule.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            screenshot.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    @Test
    fun routeShortcutOpensRunningProfilesGroupAndStandaloneProfile() {
        val selected = Profile(
            id = "selected",
            name = "Нидерланды",
            createdAtEpochMs = 0,
            updatedAtEpochMs = 0,
            source = ProfileSource.VLESS,
            selectedOutboundId = "main",
            outbounds = emptyList(),
            subscriptionUrl = null,
            lastRefreshEpochMs = null,
        )
        val running = selected.copy(id = "running", name = "Германия")
        val group = Group(id = "folder", name = "Европа", profileIds = listOf(running.id))
        val connected = HomeUiState(
            snapshot = ConnectionSnapshot.idle().copy(
                state = ConnectionState.CONNECTED,
                activeProfileId = running.id,
            ),
            activeProfile = selected,
            profiles = listOf(selected, running),
            groups = listOf(group),
        )
        assertThat(homeRouteOwnerId(connected)).isEqualTo(RouteOwners.group(group.id))
        assertThat(homeRouteOwnerId(connected.copy(groups = emptyList()))).isEqualTo(running.id)
        assertThat(homeRouteOwnerId(connected.copy(snapshot = ConnectionSnapshot.idle()))).isEqualTo(selected.id)
    }
}
