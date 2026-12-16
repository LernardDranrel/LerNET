package app.lernet.vpn

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import android.view.KeyEvent
import android.view.inspector.WindowInspector
import androidx.activity.compose.setContent
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import app.lernet.LerNetApp
import app.lernet.LibraryMonitor
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.BoxEngine
import app.lernet.engine.ConnectionCause
import app.lernet.engine.ConnectionController
import app.lernet.engine.EngineEvent
import app.lernet.engine.EngineSignal
import app.lernet.engine.RunMode
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveVia
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.VpnStatus
import app.lernet.review.recordFrame
import app.lernet.settings.SettingsStore
import app.lernet.ui.home.HomeViewModel
import app.lernet.ui.importcfg.ArchiveStage
import app.lernet.vpn.expert.ExpertNotificationFeed
import app.lernet.vpn.expert.ExpertNotificationStatus
import app.lernet.vpn.expert.ExpertVpnSession
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowVpnService
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = LerNetApp::class, qualifiers = "w320dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuickPanelActivityTest {
    @get:Rule val rule = createAndroidComposeRule<QuickPanelActivity>()

    private fun awaitState(ready: () -> Boolean) = rule.waitUntil(15_000) {
        shadowOf(Looper.getMainLooper()).idle()
        ready()
    }

    private fun awaitPanel(home: HomeViewModel, ready: () -> Boolean) {
        try {
            awaitState(ready)
        } catch (failure: ComposeTimeoutException) {
            val state = home.state.value
            val change = home.quickSwitch.feedback.value
            throw AssertionError(
                "Quick selection: active=${state.activeProfile?.name}, epoch=${state.intentEpoch}, " +
                    "mode=${state.effectiveMode}, status=${state.snapshot.vpnStatus}, " +
                    "pending=${change?.pending}, choice=${change?.name}, result=${change?.result}",
                failure,
            )
        }
    }

    private fun seed(home: HomeViewModel) {
        val activity = rule.activity
        fun profile(id: String, name: String) = TransferProfile(
            id, name, "VLESS",
            listOf(
                TransferOutbound(
                    "o$id",
                    "proxy", "vless",
                    """{"type":"vless","tag":"proxy","server":"127.0.0.1","server_port":1,"uuid":"11111111-1111-4111-8111-111111111111"}"""
                )
            ),
            "o$id"
        )
        val uri = Uri.parse("content://review/selected-archive")
        val archive = TransferCodec.encode(
            TransferBundle(
                scope = "all", groups = emptyList(),
                profiles = listOf(profile("a", "Основной"), profile("b", "Резерв")), rules = emptyList(), selectedProfileId = "a"
            )
        )
        Shadows.shadowOf(activity.contentResolver).registerInputStream(uri, archive.byteInputStream())
        rule.runOnIdle { home.importTransfer(uri) }
        awaitState { home.archive.value is ArchiveStage.Reviewing }
        rule.runOnIdle {
            val offer = home.archive.value as ArchiveStage.Reviewing
            home.acceptArchive(offer, subscriptions = false, replace = false)
        }
        awaitState {
            val stored = home.state.value
            stored.profiles.size == 2 &&
                stored.profiles.all { it.selectedOutbound() != null } &&
                stored.settings.activeProfileId == stored.profiles.firstOrNull { it.name == "Основной" }?.id
        }
    }

    @Test fun consentDenialStopLateGrantAndVerifiedReplacementUseTheOriginalClick() {
        val activity = rule.activity
        val app = activity.application as LerNetApp
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val signals = MutableSharedFlow<EngineSignal>(extraBufferCapacity = 16)
        val started = CopyOnWriteArrayList<Long>()
        val engine = object : BoxEngine {
            override val engineVersion = "controlled"
            override val isNativeAvailable = true
            override val events = signals.asSharedFlow()
            override suspend fun start(compiledJson: String, mode: RunMode, intent: Long) {
                started.add(intent)
                signals.emit(EngineSignal(intent, EngineEvent.Started))
            }
            override suspend fun stop() = Unit
            override fun abort() = Unit
        }
        val controller = ConnectionController(engine, scope)
        // Reuse the Activity's real database and preferences. Only native I/O and network evidence are controlled.
        val supplied = rule.runOnIdle { ViewModelProvider(activity)[HomeViewModel::class.java] }
        val repo = ReflectionHelpers.getField<ConfigRepository>(supplied, "repository")
        val settings = ReflectionHelpers.getField<SettingsStore>(supplied, "settingsStore")
        val home = rule.runOnIdle {
            HomeViewModel(app, repo, settings, controller, app.expertCoordinator, app.subscriptions, LibraryMonitor(repo, settings, scope))
        }
        val outcomes = CopyOnWriteArrayList<QuickResult>()
        scope.launch { home.quickSwitch.feedback.mapNotNull { it?.result }.collect(outcomes::add) }
        fun prompt(): Int {
            rule.onNodeWithText("Резерв").performClick()
            awaitPanel(home) { rule.onAllNodesWithTag("quick_mode_change").fetchSemanticsNodes().isNotEmpty() }
            assertNull(shadowOf(activity).nextStartedActivityForResult)
            rule.onNodeWithText("Включить VPN").performClick()
            var request: ShadowActivity.IntentForResult? = null
            try {
                awaitState {
                    request = shadowOf(activity).nextStartedActivityForResult
                    request != null
                }
            } catch (failure: ComposeTimeoutException) {
                throw AssertionError(
                    "Expected Android request, mode=${home.state.value.effectiveMode}, " +
                        "status=${home.state.value.snapshot.vpnStatus}, result=${home.quickSwitch.feedback.value?.result}",
                    failure
                )
            }
            assertEquals("review.VPN_CONSENT", request!!.intent.action)
            assertTrue(home.quickSwitch.feedback.value!!.pending)
            return request.requestCode
        }
        fun reply(code: Int, granted: Boolean) = rule.runOnIdle {
            assertTrue(
                activity.activityResultRegistry.dispatchResult(
                    code,
                    if (granted) Activity.RESULT_OK else Activity.RESULT_CANCELED, Intent()
                )
            )
        }
        try {
            rule.runOnUiThread { activity.setContent { activity.Panel(home) } }
            rule.waitForIdle()
            seed(home)
            awaitState { signals.subscriptionCount.value > 0 }
            val primary = home.state.value.profiles.single { it.name == "Основной" }
            val reserve = home.state.value.profiles.single { it.name == "Резерв" }
            fun connectPrimary() {
                runBlocking {
                    val routes = requireNotNull(repo.profileRoutes(primary.id))
                    controller.connect(primary, routes.effective, RunMode.PROXY)
                }
                try {
                    awaitState { home.state.value.snapshot.vpnStatus == VpnStatus.CHECKING }
                } catch (failure: ComposeTimeoutException) {
                    throw AssertionError(
                        "Expected controlled primary, UI=${home.state.value.snapshot.vpnStatus}, " +
                            "engine=${controller.snapshot.value.vpnStatus}, " +
                            "cause=${controller.snapshot.value.cause?.labelRu()}, starts=${started.size}",
                        failure
                    )
                }
            }
            runBlocking { settings.setMode(RunMode.FULL_VPN) }
            awaitState { home.state.value.settings.mode == RunMode.FULL_VPN }
            connectPrimary()
            ShadowVpnService.setPrepareResult(Intent("review.VPN_CONSENT"))
            reply(prompt(), false)
            awaitState { outcomes.size == 1 }
            rule.onNodeWithText("Переход на «Резерв»").assertIsDisplayed()
            rule.onNodeWithText("Android не разрешил запуск VPN.").assertIsDisplayed()
            capture("android-denied-consent")
            assertEquals(QuickResult.Refused("Android не разрешил запуск VPN."), outcomes[0])
            assertEquals(primary.id, home.state.value.settings.activeProfileId)
            val late = prompt()
            runBlocking { controller.disconnect() }
            awaitState { outcomes.size == 2 && home.state.value.snapshot.vpnStatus == VpnStatus.OFF }
            reply(late, true)
            assertEquals(QuickResult.Refused("Сеанс остановлен."), outcomes[1])
            assertEquals(1, started.size)
            assertEquals(primary.id, home.state.value.settings.activeProfileId)

            connectPrimary()
            val old = started.last()
            val grant = prompt()
            runBlocking { signals.emit(EngineSignal(old, EngineEvent.Failed(ConnectionCause.TlsFailure("obsolete")))) }
            reply(grant, true)
            awaitState {
                started.size == 3 &&
                    home.state.value.snapshot.activeProfileId == reserve.id &&
                    home.state.value.snapshot.vpnStatus == VpnStatus.CHECKING
            }
            runBlocking { signals.emit(EngineSignal(old, EngineEvent.Failed(ConnectionCause.ServiceRevoked))) }
            assertTrue(home.quickSwitch.feedback.value!!.pending)
            val target = started.last()
            val reply = LiveConn(
                id = "receipt", app = "fixture", uid = 1, destHost = "127.0.0.1",
                destPort = 443, domain = "example.invalid", outbound = "proxy", via = LiveVia.PROXY, uplink = 10, downlink = 90
            )
            runBlocking {
                signals.emit(EngineSignal(target, EngineEvent.Connections(true, listOf(reply))))
                signals.emit(EngineSignal(target, EngineEvent.Status(64, 128, 64, 128, 1)))
            }
            awaitState { outcomes.size == 3 }
            rule.onNodeWithText("Трафик проходит · Резерв").assertIsDisplayed()
            capture("android-verified-replacement")
            assertEquals(QuickResult.Connected, outcomes.last())
            assertEquals(reserve.id, home.state.value.settings.activeProfileId)
            assertEquals(3, started.size)

            // A quick tap must not drop the VPN because a different mode is pending in settings.
            runBlocking { settings.setMode(RunMode.PROXY) }
            awaitState { home.state.value.settings.mode == RunMode.PROXY }
            rule.onNodeWithText("Основной").performScrollTo().performClick()
            awaitState { started.size > 3 || rule.onAllNodesWithTag("quick_mode_change").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(3, started.size)
            assertEquals(RunMode.FULL_VPN, controller.snapshot.value.mode)
            rule.onNodeWithTag("switch_impact").assertTextContains("VPN отключится", substring = true)
            capture("android-quick-proxy-320", dialog = true)
            rule.onNodeWithText("Отмена").performClick()
            awaitState { home.quickSwitch.feedback.value?.pending != true }
            assertEquals(reserve.id, home.state.value.settings.activeProfileId)
            assertEquals(3, started.size)
            rule.onNodeWithText("Основной").performScrollTo().performClick()
            awaitState { rule.onAllNodesWithTag("quick_mode_change").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("Включить прокси").performClick()
            awaitState { started.size == 4 && controller.snapshot.value.activeProfileId == primary.id }
            assertEquals(RunMode.PROXY, controller.snapshot.value.mode)
        } finally {
            ShadowVpnService.reset()
            runBlocking { controller.disconnect() }
            home.viewModelScope.cancel()
            scope.cancel()
        }
    }

    @Test fun quickPanelFollowsTheLiveOwnerEvenIfTheNotificationIsStale() {
        val home = rule.runOnIdle { ViewModelProvider(rule.activity)[HomeViewModel::class.java] }
        seed(home)
        val owner = ExpertVpnSession
        val feed = ExpertNotificationFeed
        val before = feed.status.value
        val ticket = rule.runOnIdle {
            owner.reserve { _, _ -> }.also { feed.status.value = ExpertNotificationStatus.CHECKING }
        }
        try {
            awaitState { rule.onAllNodesWithTag("quick_expert_exits").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithTag("quick_expert_exits").assertIsDisplayed()
            rule.onNodeWithText("Резерв").assertDoesNotExist()
            rule.runOnIdle {
                InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(
                    rule.activity, QuickPanelActivity.intent(rule.activity, choose = false, expert = true),
                )
            }
            rule.onNodeWithTag("quick_expert_exits").assertIsDisplayed()
            rule.runOnIdle { assertTrue(owner.release(ticket)) }
            awaitState { rule.onAllNodesWithText("Резерв").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithTag("quick_expert_exits").assertDoesNotExist()
            rule.onNodeWithText("Резерв").assertIsDisplayed()
            assertEquals("Основной", home.state.value.activeProfile?.name)
        } finally {
            rule.runOnIdle {
                owner.release(ticket)
                feed.status.value = before
            }
        }
    }

    @Test
    fun systemBackFromSearchReturnsToThePanelWithoutChangingTheConnection() {
        val home = rule.runOnIdle { ViewModelProvider(rule.activity)[HomeViewModel::class.java] }
        seed(home)
        val chosen = home.state.value.settings.activeProfileId
        rule.onNodeWithTag("quick_search_open").performClick()
        rule.onNodeWithTag("quick_search").performTextReplacement("Рез")
        rule.onNodeWithText("Резерв").assertIsDisplayed()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertFalse(rule.activity.isFinishing)
        rule.onNodeWithTag("quick_search").assertDoesNotExist()
        rule.onNodeWithTag("quick_status").assertIsDisplayed()
        assertEquals(chosen, home.state.value.settings.activeProfileId)
        assertNull(home.quickSwitch.feedback.value)
    }

    @Test
    fun aHardwareBackKeyClosesTheFocusedEditorAndFilterTogether() {
        val home = rule.runOnIdle { ViewModelProvider(rule.activity)[HomeViewModel::class.java] }
        seed(home)
        rule.onNodeWithTag("quick_search_open").performClick()
        rule.onNodeWithTag("quick_search").performTextReplacement("Рез")
        rule.onNodeWithTag("quick_search").assertIsFocused()
        rule.onNodeWithText("Резерв").assertIsDisplayed()
        rule.runOnUiThread {
            rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        }
        rule.onNodeWithTag("quick_search").assertDoesNotExist()
        rule.onNodeWithTag("quick_status").assertIsDisplayed()
        assertFalse(rule.activity.isFinishing)
        assertNull(home.quickSwitch.feedback.value)
    }

    @Test fun shadeOpensTheActualActivityAndOneTapPersistsTheChoice() {
        val home = rule.runOnIdle { ViewModelProvider(rule.activity)[HomeViewModel::class.java] }
        seed(home)
        rule.onNodeWithText("Резерв").performClick()
        val acknowledgement = "Выбрано для подключения · Резерв"
        awaitPanel(home) {
            home.state.value.activeProfile?.name == "Резерв" &&
                home.quickSwitch.feedback.value?.result == QuickResult.Selected &&
                rule.onAllNodesWithText(acknowledgement).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(acknowledgement).assertIsDisplayed()
        rule.onNode(isSelected().and(hasClickAction())).assertIsNotEnabled()
        assertNull(home.state.value.nextSourceName)
        capture("android-activity-320")
    }

    private fun capture(name: String, dialog: Boolean = false) {
        val activity = rule.activity
        val bounds = if (dialog) null else rule.onNodeWithTag("quick_panel").fetchSemanticsNode().boundsInWindow
        rule.runOnIdle {
            val window = activity.window.decorView
            val view = if (dialog) {
                WindowInspector.getGlobalWindowViews().last {
                    it.isShown && it !== window && it.width > 0 && it.height > 0
                }
            } else {
                window
            }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            recordFrame(name, view)
            val cropped = if (bounds == null) {
                bitmap
            } else {
                Bitmap.createBitmap(
                    bitmap,
                    bounds.left.toInt(),
                    bounds.top.toInt(),
                    bounds.width.toInt(),
                    bounds.height.toInt()
                )
            }
            File("build/reports/ui/quick").apply { mkdirs() }.resolve("$name.png")
                .outputStream().use { cropped.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (cropped !== bitmap) cropped.recycle()
            bitmap.recycle()
        }
    }
}
