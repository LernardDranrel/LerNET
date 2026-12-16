package app.lernet.ui.network

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import app.lernet.config.net.AppTraffic
import app.lernet.engine.net.LocalAsn
import app.lernet.ui.controls.IpCheckPath
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NetworkConsentTest : NetworkReportFixture() {
    @Test fun changingRulesInvalidatesEvenAnOpenConfirmationOnTheSameSystemTunnel() {
        val handover = AppTraffic.Handover()
        AppTraffic.set(AppTraffic.Route.Direct)
        var checks = 0
        try {
            handover.begin()
            handover.ready()
            rule.setContent {
                LerNetTheme {
                    NetworkObservationScreen(
                        NetworkObservationUiState(snapshot = snapshot),
                        {},
                        actions = ObservationActions(onRefresh = {}, onCheckIp = { checks++ }, onExport = {}),
                    )
                }
            }
            rule.onNodeWithTag("report_pages").performScrollToNode(hasText("Проверить внешний IP"))
            rule.onNodeWithText("Проверить внешний IP").performScrollTo().performClick()
            rule.onNodeWithText("По правилам Эксперта").assertIsDisplayed()
            rule.onNodeWithText("Проверить").assertIsEnabled()
            capture("android-network-ip-policy.png", dialog = true)
            rule.runOnIdle { handover.revised() }
            rule.onNodeWithText("Проверить").assertIsNotEnabled()
            rule.onNodeWithText("Отмена").performClick()
            rule.runOnIdle { assertThat(checks).isEqualTo(0) }
            rule.onNodeWithText("Проверить внешний IP").performScrollTo().performClick()
            rule.onNodeWithText("Проверить").assertIsEnabled().performClick()
            rule.runOnIdle { assertThat(checks).isEqualTo(1) }
        } finally {
            handover.finish()
        }
    }

    @Test fun aNewNetworkRequiresNewConsentEvenAfterReturningToTheSamePath() {
        AppTraffic.set(AppTraffic.Route.Direct)
        var checks = 0
        try {
            rule.setContent {
                LerNetTheme {
                    NetworkObservationScreen(
                        NetworkObservationUiState(snapshot = snapshot),
                        {},
                        actions = ObservationActions(onRefresh = {}, onCheckIp = { checks++ }, onExport = {}),
                    )
                }
            }
            rule.onNodeWithTag("report_pages").performScrollToNode(hasText("Проверить внешний IP"))
            rule.onNodeWithText("Проверить внешний IP").performScrollTo().performClick()
            rule.onNodeWithText("Проверить").assertIsEnabled()
            rule.runOnIdle {
                AppTraffic.set(AppTraffic.Route.Closed)
                AppTraffic.set(AppTraffic.Route.Direct)
            }
            rule.onNodeWithText("Проверить").assertIsNotEnabled()
            capture("android-network-ip-changed.png", dialog = true)
            rule.onNodeWithText("Отмена").performClick()
            rule.onNodeWithText("Проверить внешний IP").performScrollTo().performClick()
            rule.onNodeWithText("Проверить").assertIsEnabled().performClick()
            rule.runOnIdle { assertThat(checks).isEqualTo(1) }
        } finally {
            AppTraffic.set(AppTraffic.Route.Direct)
        }
    }

    @Test fun externalObserverIsContactedOnlyAfterExplicitConfirmation() {
        var checks = 0
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    NetworkObservationUiState(snapshot = snapshot),
                    {},
                    actions = ObservationActions(onRefresh = {}, onCheckIp = { checks++ }, onExport = {}),
                )
            }
        }
        // This item starts outside LazyColumn's composed viewport. Find it through the list,
        // then interact with the actual button; no callback bypasses the confirmation dialog.
        rule.onNodeWithTag("report_pages").performScrollToNode(hasText("Проверить внешний IP"))
        rule.onNodeWithText("Проверить внешний IP").performScrollTo().performClick()
        rule.onNodeWithText("Проверить внешний IP?").assertIsDisplayed()
        rule.runOnIdle { assertThat(checks).isEqualTo(0) }
        val cancel = requestByLabel("Отмена")
        val stale = requestByLabel("Проверить")
        rule.runOnIdle {
            check(cancel())
            check(stale())
            assertThat(checks).isEqualTo(0)
        }
        rule.onNodeWithText("Проверить внешний IP").performScrollTo().performClick()
        val approve = requestByLabel("Проверить")
        rule.runOnIdle {
            check(stale())
            assertThat(checks).isEqualTo(0)
            check(approve())
            check(approve())
        }
        rule.runOnIdle { assertThat(checks).isEqualTo(1) }
    }

    @Test fun theExitNetworkHasASnapshotDateAndDisappearsWithTheAddress() {
        val assets = rule.activity.assets
        val network = LocalAsn { assets.open(LocalAsn.FILE_NAME) }.find("8.8.8.8")
        var state by mutableStateOf(
            NetworkObservationUiState(
                snapshot = snapshot, externalIp = "8.8.8.8", countryCode = "US", ipSource = IpCheckPath.LISTENER,
                externalIpAt = 123456L, origin = requireNotNull(network),
            )
        )
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    state,
                    {},
                    actions = ObservationActions(
                        onRefresh = {},
                        onCheckIp = { error("Unexpected lookup") },
                        onExport = {},
                    ),
                )
            }
        }
        val list = rule.onNodeWithTag("report_pages")
        list.performScrollToNode(hasTestTag("observation_exit_network"))
        rule.onNodeWithTag("observation_exit_network").performScrollTo().assertTextContains("AS15169", substring = true)
        rule.onNodeWithTag("observation_exit_network_source").performScrollTo()
            .assertTextContains("IPtoASN · 01.11.2026", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Проверить внешний IP").performScrollTo()
        rule.onNodeWithText("Страна выхода · ", substring = true).assertExists()
        rule.onNodeWithText("United States", substring = true).assertDoesNotExist()
        capture("android-network-exit.png")
        rule.runOnIdle { state = NetworkObservationUiState(snapshot = snapshot) }
        list.performScrollToNode(hasText("Проверить внешний IP"))
        rule.onNodeWithTag("observation_exit_network").assertDoesNotExist()
        rule.onNodeWithTag("observation_exit_network_source").assertDoesNotExist()
    }

    @Test fun hiddenCellularDetailsOfferAccessOnlyAfterAUserTap() {
        var asks = 0
        val withRadio = AndroidNetworkCollector(radioReader = { AndroidRadio(wifi = false, cellular = true) }) { emptyList() }
            .collect { 1000L }
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    NetworkObservationUiState(snapshot = withRadio),
                    {},
                    actions = ObservationActions(
                        onRefresh = {},
                        onCheckIp = {},
                        onExport = {},
                        onAllowPhone = { asks++ },
                    ),
                )
            }
        }
        rule.onNodeWithTag("report_pages").performScrollToNode(hasTestTag("network_allow_phone"))
        rule.runOnIdle { assertThat(asks).isEqualTo(0) }
        rule.onNodeWithTag("network_allow_phone").performScrollTo().assertIsDisplayed().performClick()
        rule.runOnIdle { assertThat(asks).isEqualTo(1) }
    }

    @Test fun hiddenWifiNameOffersLocationOnlyByButton() {
        var asks = 0
        val withRadio = AndroidNetworkCollector(
            radioReader = { AndroidRadio(wifi = true, rssiDbm = -60, frequencyMhz = 2437) }
        ) { emptyList() }.collect { 1000L }
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    NetworkObservationUiState(snapshot = withRadio),
                    {},
                    actions = ObservationActions(
                        onRefresh = {},
                        onCheckIp = {},
                        onExport = {},
                        onAllowLocation = { asks++ },
                    ),
                )
            }
        }
        rule.runOnIdle { assertThat(asks).isEqualTo(0) }
        rule.onNodeWithTag("report_pages").performScrollToNode(hasText("Разрешить, чтобы видеть имя Wi-Fi"))
        rule.onNodeWithText("Разрешить, чтобы видеть имя Wi-Fi").performClick()
        rule.runOnIdle { assertThat(asks).isEqualTo(1) }
    }

    @Test fun wifiSettingsAreOfferedOnlyOnAnExplicitTapAndReflectTheNewReading() {
        fun sample(access: Boolean, location: Boolean, name: String? = null) =
            AndroidNetworkCollector(radioReader = {
                AndroidRadio(wifi = true, ssid = name, locationGranted = access, locationOn = location, frequencyMhz = 5180)
            }) { emptyList() }.collect { 1000L }
        var state by mutableStateOf(NetworkObservationUiState(snapshot = sample(true, false)))
        var requests = 0
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    state,
                    {},
                    actions = ObservationActions(
                        onRefresh = {},
                        onCheckIp = {},
                        onExport = {},
                        onAllowLocation = { requests++ },
                        onAllowPhone = { error("Phone access") },
                    ),
                )
            }
        }
        val list = rule.onNodeWithTag("report_pages")
        val tag = "network_allow_location"
        list.performScrollToNode(hasTestTag(tag))
        rule.runOnIdle { assertThat(requests).isEqualTo(0) }
        rule.onNodeWithText("Открыть настройки геолокации").performScrollTo().assertIsDisplayed().performClick()
        rule.runOnIdle { assertThat(requests).isEqualTo(1) }
        openPage("source-wlan")
        list.performScrollToNode(hasTestTag(tag))
        rule.onNodeWithText("Открыть настройки геолокации").performScrollTo().assertIsDisplayed()
        capture("android-network-wifi-location-off.png")
        rule.runOnIdle {
            assertThat(requests).isEqualTo(1)
            state = state.copy(snapshot = sample(false, true))
        }
        list.performScrollToNode(hasTestTag(tag))
        rule.onNodeWithText("Разрешить, чтобы видеть имя Wi-Fi").performScrollTo().performClick()
        rule.runOnIdle {
            assertThat(requests).isEqualTo(2)
            state = state.copy(snapshot = sample(true, true, "Workshop"))
        }
        rule.onNodeWithTag(tag).assertDoesNotExist()
        list.performScrollToNode(hasTestTag("network-row-wifi"))
        rule.onNodeWithTag("network-row-wifi").performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithText("Workshop").assertIsDisplayed()
        capture("android-network-wifi-granted.png", dialog = true)
        rule.runOnIdle { assertThat(requests).isEqualTo(2) }
    }

    @Test fun aCellularSourceDoesNotRequestLocationOrPhoneAccessWhenOpened() {
        val sample = AndroidNetworkCollector(radioReader = { AndroidRadio(false, cellular = true) }) { emptyList() }
            .collect { 2000L }
        var requests = 0
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    NetworkObservationUiState(snapshot = sample),
                    {},
                    actions = ObservationActions(
                        onRefresh = {},
                        onCheckIp = {},
                        onExport = {},
                        onAllowLocation = { error("Location") },
                        onAllowPhone = { requests++ },
                    ),
                )
            }
        }
        openPage("source-wlan")
        rule.onNodeWithTag("report_pages").performScrollToNode(hasTestTag("network_allow_phone"))
        rule.runOnIdle { assertThat(requests).isEqualTo(0) }
        rule.onNodeWithTag("network_allow_phone").performScrollTo().assertIsDisplayed().performClick()
        rule.runOnIdle { assertThat(requests).isEqualTo(1) }
    }
}
