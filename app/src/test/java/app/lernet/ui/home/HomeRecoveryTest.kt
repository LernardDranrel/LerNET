package app.lernet.ui.home

import android.app.Application
import android.content.ClipboardManager
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import app.lernet.R
import app.lernet.engine.ConnectionCause
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.FailoverBanner
import app.lernet.engine.policy.LinkCheck
import app.lernet.engine.policy.TunnelReachability
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.theme.LerNetTheme
import java.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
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
class HomeRecoveryTest : HomeScreenFixture() {
    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun deferredCrashReportRemainsAvailableEvenIfTheLibraryIsEmpty() {
        val sent = mutableListOf<HomeIntent>()
        val state = HomeUiState(loading = false, offerLastLogs = true)
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    HomeScreen(
                        state,
                        { sent += it },
                        HomeNavigation(HomeLibraryNavigation({}), onOpenSettings = {}, onOpenDiag = {}),
                        HomeReadings({}),
                    )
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
                    HomeScreen(
                        model,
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
                    HomeScreen(
                        state,
                        { sent += it },
                        HomeNavigation(
                            HomeLibraryNavigation({ opened++ }, onOpenConfig = {}),
                            onOpenSettings = {},
                            onOpenDiag = {},
                        ),
                        HomeReadings({}),
                    )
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
}
