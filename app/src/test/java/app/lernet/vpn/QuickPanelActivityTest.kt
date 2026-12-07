package app.lernet.vpn

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.lifecycle.viewModelScope
import app.lernet.config.repo.ConfigRepository
import app.lernet.engine.*
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveVia
import app.lernet.engine.policy.VpnStatus
import app.lernet.settings.SettingsStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowVpnService
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.CopyOnWriteArrayList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import app.lernet.LerNetApp
import app.lernet.config.transfer.*
import app.lernet.ui.home.HomeViewModel
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = LerNetApp::class, qualifiers = "w320dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuickPanelActivityTest {
    @get:Rule val rule = createAndroidComposeRule<QuickPanelActivity>()

    private fun awaitState(ready: () -> Boolean) = rule.waitUntil(15_000) {
        shadowOf(android.os.Looper.getMainLooper()).idle()
        ready()
    }

    private fun seed(home: HomeViewModel) {
        val activity = rule.activity
        fun profile(id: String, name: String) = TransferProfile(id, name, "VLESS", listOf(TransferOutbound("o$id",
            "proxy", "vless", """{"type":"vless","tag":"proxy","server":"127.0.0.1","server_port":1,"uuid":"11111111-1111-4111-8111-111111111111"}""")), "o$id")
        val uri = Uri.parse("content://review/selected-archive")
        val archive = TransferCodec.encode(TransferBundle(scope = "all", groups = emptyList(),
            profiles = listOf(profile("a", "Основной"), profile("b", "Резерв")), rules = emptyList(), selectedProfileId = "a"))
        org.robolectric.Shadows.shadowOf(activity.contentResolver).registerInputStream(uri, archive.byteInputStream())
        rule.runOnIdle { home.importTransfer(uri) }
        awaitState {
            val stored = home.state.value
            stored.profiles.size == 2 && stored.profiles.all { it.selectedOutbound() != null } &&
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
        val home = rule.runOnIdle { HomeViewModel(app, repo, settings, controller, app.expertCoordinator, app.subscriptions) }
        val outcomes = CopyOnWriteArrayList<QuickResult>()
        scope.launch { home.quickSwitch.feedback.mapNotNull { it?.result }.collect(outcomes::add) }
        fun prompt(): Int {
            rule.onNodeWithText("Резерв").performClick()
            var request: org.robolectric.shadows.ShadowActivity.IntentForResult? = null
            awaitState { request = shadowOf(activity).nextStartedActivityForResult; request != null }
            assertEquals("review.VPN_CONSENT", request!!.intent.action)
            assertTrue(home.quickSwitch.feedback.value!!.pending)
            return request!!.requestCode
        }
        fun reply(code: Int, granted: Boolean) = rule.runOnIdle {
            assertTrue(activity.activityResultRegistry.dispatchResult(code,
                if (granted) Activity.RESULT_OK else Activity.RESULT_CANCELED, Intent()))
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
                    val (owner, _) = repo.routingOwnerForProfile(primary.id)
                    controller.connect(primary, repo.ensureDefaultElse(owner), RunMode.PROXY)
                }
                try { awaitState { home.state.value.snapshot.vpnStatus == VpnStatus.CHECKING } } catch (failure: ComposeTimeoutException) {
                    throw AssertionError("Expected controlled primary, UI=${home.state.value.snapshot.vpnStatus}, " +
                        "engine=${controller.snapshot.value.vpnStatus}, cause=${controller.snapshot.value.cause?.labelRu()}, starts=${started.size}", failure)
                }
            }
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
            awaitState { started.size == 3 && home.state.value.snapshot.activeProfileId == reserve.id &&
                home.state.value.snapshot.vpnStatus == VpnStatus.CHECKING }
            runBlocking { signals.emit(EngineSignal(old, EngineEvent.Failed(ConnectionCause.ServiceRevoked))) }
            assertTrue(home.quickSwitch.feedback.value!!.pending)
            val target = started.last()
            val reply = LiveConn(id = "receipt", app = "fixture", uid = 1, destHost = "127.0.0.1",
                destPort = 443, domain = "example.invalid", outbound = "proxy", via = LiveVia.PROXY, uplink = 10, downlink = 90)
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
        } finally {
            ShadowVpnService.reset()
            runBlocking { controller.disconnect() }
            home.viewModelScope.cancel()
            scope.cancel()
        }
    }

    @Test fun shadeOpensTheActualActivityAndOneTapPersistsTheChoice() {
        val home = rule.runOnIdle { ViewModelProvider(rule.activity)[HomeViewModel::class.java] }
        seed(home)
        rule.onNodeWithText("Резерв").performClick()
        val acknowledgement = "Выбрано для подключения · Резерв"
        awaitState {
            home.state.value.activeProfile?.name == "Резерв" &&
                home.quickSwitch.feedback.value?.result == QuickResult.Selected &&
                rule.onAllNodesWithText(acknowledgement).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(acknowledgement).assertIsDisplayed()
        rule.onNode(isSelected().and(hasClickAction())).assertIsNotEnabled()
        assertNull(home.state.value.nextSourceName)
        capture("android-activity-320")
    }

    private fun capture(name: String) {
        val activity = rule.activity
        val bounds = rule.onNodeWithTag("quick_panel").fetchSemanticsNode().boundsInWindow
        rule.runOnIdle {
            val view = activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val cropped = Bitmap.createBitmap(bitmap, bounds.left.toInt(), bounds.top.toInt(), bounds.width.toInt(), bounds.height.toInt())
            File("build/reports/ui/quick").apply { mkdirs() }.resolve("$name.png")
                .outputStream().use { cropped.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (cropped !== bitmap) cropped.recycle()
            bitmap.recycle()
        }
    }
}
