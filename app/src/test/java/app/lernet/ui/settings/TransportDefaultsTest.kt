package app.lernet.ui.settings

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.lernet.config.model.DnsPolicy
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.RealityKeyShare
import app.lernet.engine.compile.XhttpMode
import app.lernet.review.recordFrame
import app.lernet.settings.AppSettings
import app.lernet.settings.SettingsStore
import app.lernet.ui.theme.LerNetTheme
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TransportDefaultsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun switchesAndKeyExchangeChangeIndependentlyInSettings() {
        val defaults = mutableStateOf(EngineDefaults())
        val dnsPolicy = mutableStateOf(DnsPolicy.DEFAULT)
        rule.setContent {
            LerNetTheme {
                SettingsScreen(
                    SettingsUiState(
                        settings = AppSettings(engineDefaults = defaults.value, defaultDnsPolicy = dnsPolicy.value)
                    ),
                    { intent ->
                        val d = defaults.value
                        defaults.value = when (intent) {
                            is SettingsIntent.SetXmuxSingleChannel -> d.copy(
                                xmuxChannels =
                                if (intent.enabled) XhttpMode.SINGLE_CHANNEL else XhttpMode.DEFAULT_CHANNELS
                            )
                            is SettingsIntent.SetTlsRecordFragment -> d.copy(tlsRecordFragment = intent.enabled)
                            is SettingsIntent.SetRealityKeyShare -> d.copy(realityKeyShare = intent.value.storage)
                            is SettingsIntent.SetDefaultDnsPolicy -> {
                                dnsPolicy.value = intent.value
                                d
                            }
                            is SettingsIntent.SetTunMtu -> d.copy(tunMtu = intent.value)
                            is SettingsIntent.SetDirectDnsServer -> d.copy(directDnsServer = intent.value)
                            else -> error("Unexpected settings command")
                        }
                    }, onBack = {}, onShareLogs = {}
                )
            }
        }
        rule.onNodeWithTag("settings_open_defaults").performScrollTo().performClick()
        rule.onNodeWithTag("settings_reality_key_share").performScrollTo()
        val first = rule.onNodeWithTag("settings_xmux_single")
        val second = rule.onNodeWithTag("settings_tls_fragment")
        first.assertIsOff()
        second.assertIsOff()
        val top = first.fetchSemanticsNode().boundsInWindow
        val bottom = second.fetchSemanticsNode().boundsInWindow
        fun photograph(state: String) {
            rule.mainClock.advanceTimeBy(300)
            rule.waitForIdle()
            rule.runOnIdle {
                val view = rule.activity.window.decorView
                val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(image))
                recordFrame("android-transport-$state.png", view)
                val rows = Bitmap.createBitmap(
                    image, top.left.roundToInt(), top.top.roundToInt(),
                    top.width.roundToInt(), (bottom.bottom - top.top).roundToInt()
                )
                for ((name, bitmap) in listOf("transport" to image, "switch" to rows)) {
                    val target = File("build/reports/ui/android-$name-$state.png")
                    target.parentFile?.mkdirs()
                    target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
                rows.recycle()
                image.recycle()
            }
        }
        photograph("off")
        first.performClick().assertIsOn()
        second.assertIsOff().performClick().assertIsOn()
        first.assertIsOn()
        assertEquals(top, first.fetchSemanticsNode().boundsInWindow)
        assertEquals(bottom, second.fetchSemanticsNode().boundsInWindow)
        photograph("on")
        rule.onNodeWithTag("settings_reality_key_share").performClick()
        rule.onNodeWithText("Классический").performClick()
        first.performClick().assertIsOff()
        second.assertIsOn()
        assertEquals(RealityKeyShare.CLASSICAL.storage, defaults.value.realityKeyShare)
        rule.onNodeWithTag("settings_dns").performScrollTo().performClick()
        rule.onNodeWithText("По профилю").performClick()
        assertEquals(DnsPolicy.PROFILE, dnsPolicy.value)
        val textMode = rule.onNodeWithTag("settings_dns_text_mode")
        textMode.performScrollTo().performClick()
        val address = rule.onNodeWithTag("settings_dns_address")
        address.performTextReplacement("192.0.2.999")
        rule.mainClock.advanceTimeBy(800)
        assertEquals(EngineDefaults().directDnsServer, defaults.value.directDnsServer)
        address.performTextReplacement("203.0.113.8")
        textMode.performClick()
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        assertEquals("203.0.113.8", defaults.value.directDnsServer)
        rule.onNodeWithTag("dns_ipv4_3").assertExists()
        rule.onNodeWithContentDescription("Увеличить — MTU туннеля").performScrollTo().performClick()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithTag("settings_open_defaults").assertExists()
        assertEquals(EngineDefaults().tunMtu + 1, defaults.value.tunMtu)
    }

    @Test fun quickSuccessiveChangesKeepTheOtherDelaysAndRejectUntrustedControlUrls() = runBlocking {
        val store = SettingsStore(rule.activity.applicationContext)
        coroutineScope {
            launch { store.updateReconnect { it.copy(maxAttempts = 11) } }
            launch { store.updateReconnect { it.copy(watchdogTimeoutMs = 57_000) } }
            launch { store.updateReconnect { it.copy(backoffCapMs = 19_000) } }
            launch { assertEquals(true, store.setHealthUrl("https://check.test/path")) }
        }
        val again = SettingsStore(rule.activity.applicationContext)
        assertEquals(false, again.setHealthUrl("https://name:password@other.example/"))
        assertEquals(false, again.setHealthUrl("http://insecure.example/"))
        val prefs = again.settings.first()
        assertEquals(11, prefs.reconnect.maxAttempts)
        assertEquals(57_000L, prefs.reconnect.watchdogTimeoutMs)
        assertEquals(19_000L, prefs.reconnect.backoffCapMs)
        assertEquals("https://check.test/path", prefs.healthUrl)
        store.updateReconnect { it.copy(backoffCapMs = 1_000L) }
        assertEquals(5_000L, again.settings.first().reconnect.backoffCapMs)
    }

    @Test fun concurrentPartialWritesPreserveOtherEngineDefaults() = runBlocking {
        val store = SettingsStore(rule.activity.applicationContext)
        val saved = EngineDefaults(directDnsServer = "192.0.2.53")
        store.setEngineDefaults(saved)
        coroutineScope {
            launch { store.updateEngineDefaults { it.copy(xmuxChannels = XhttpMode.SINGLE_CHANNEL) } }
            launch { store.updateEngineDefaults { it.copy(tlsRecordFragment = true) } }
            launch { store.updateEngineDefaults { it.copy(realityKeyShare = RealityKeyShare.HYBRID.storage) } }
        }
        assertEquals(
            saved.copy(
                xmuxChannels = XhttpMode.SINGLE_CHANNEL, tlsRecordFragment = true,
                realityKeyShare = RealityKeyShare.HYBRID.storage
            ),
            store.settings.first().engineDefaults
        )
    }
}
