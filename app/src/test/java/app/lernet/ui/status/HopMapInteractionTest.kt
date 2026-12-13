package app.lernet.ui.status

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.lernet.engine.net.HopStop
import app.lernet.ui.controls.RouteWorldMap
import app.lernet.ui.routes.RouteMapHop
import app.lernet.ui.theme.LerNetTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HopMapInteractionTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun recordedRouteDrawsAGapAndShowsSilentHopsOnDemand() {
        val hops = listOf(HopStop("192.168.1.1", null, false), HopStop("77.88.8.8", "RU", false, rttMs = 14),
            HopStop(null, null, true), HopStop("8.8.8.8", "US", false, rttMs = 72))
        val snapshot = app.lernet.engine.ConnectionSnapshot.idle().copy(hops = hops, hopHost = "vpn.example")
        ui.setContent { LerNetTheme {
            androidx.compose.material3.Surface(color = app.lernet.ui.controls.LightGuide.background) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                    HopPathLine(snapshot, { error("Unexpected live probe") }, modifier = androidx.compose.ui.Modifier.testTag("phone_trace"))
                }
            }
        } }
        ui.onNodeWithTag("route_hop_3").assertDoesNotExist()
        ui.onNodeWithText("Пунктир отмечает пропуск", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Все переходы измерения").performClick()
        ui.onNodeWithTag("route_hop_3").performClick()
        ui.onNodeWithText("Узел 3 · Без ответа").assertIsDisplayed()
        ui.onNodeWithText("Свернуть подробности").performClick()
        ui.onNodeWithTag("route_hop_4").performClick()
        ui.onNodeWithText("8.8.8.8 · 72 мс").assertIsDisplayed()
        val panelHeight = ui.onNodeWithTag("phone_trace").fetchSemanticsNode().boundsInRoot.bottom.toInt()
        ui.runOnIdle {
            val view = ui.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val file = File("build/reports/ui/android-trace-map.png")
            file.parentFile?.mkdirs()
            val height = panelHeight.coerceIn(1, bitmap.height)
            val panel = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, height)
            file.outputStream().use { assertTrue(panel.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            if (panel !== bitmap) panel.recycle()
            bitmap.recycle()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h700dp-mdpi")
    fun replayPausesAtTheSameHopAndZoomDoesNotRestartMeasurement() {
        val saved = listOf(
            HopStop("84.200.69.80", "DE", false, rttMs = 24),
            HopStop(null, null, true),
            HopStop("8.8.8.8", "US", false, rttMs = 92),
        )
        val snapshot = app.lernet.engine.ConnectionSnapshot.idle().copy(hops = saved, hopHost = "vpn.example")
        ui.setContent {
            LerNetTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    HopPathLine(snapshot, { error("Replay must use saved hops") })
                }
            }
        }
        ui.onNodeWithTag("trace_zoom_in").performClick()
        ui.onNodeWithTag("trace_world_fit").performClick()
        ui.mainClock.autoAdvance = false
        ui.onNodeWithTag("trace_play").performClick()
        ui.mainClock.advanceTimeBy(320)
        ui.onNodeWithText("Пауза").assertIsDisplayed()
        val scrubber = ui.onNodeWithTag("trace_seek")
        fun progress() = scrubber.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        assertTrue("The marker should be between the two map points", progress() in 0.1f..0.9f)
        ui.onNodeWithTag("trace_play").performClick()
        ui.mainClock.advanceTimeBy(50)
        val frozen = progress()
        ui.mainClock.advanceTimeBy(3000)
        assertEquals(frozen, progress(), 0f)
        ui.onNodeWithTag("trace_play").performClick()
        ui.mainClock.advanceTimeBy(510)
        ui.onNodeWithTag("trace_step").assertTextEquals("02 / 02")
        ui.mainClock.autoAdvance = true
        ui.onNodeWithText("Все переходы измерения").performScrollTo().performClick()
        ui.onNodeWithTag("route_hop_2").performScrollTo().performClick()
        ui.onNodeWithText("Узел 2 · Без ответа").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun serverTraceCanBeOpenedFromPastedOutputWithoutADeviceProbe() {
        ui.setContent {
            LerNetTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    app.lernet.ui.controls.TraceSurface({}, {}) {}
                }
            }
        }
        ui.onNodeWithTag("trace_origin_server").performClick()
        ui.onNodeWithTag("trace_import").performClick()
        ui.onNodeWithTag("trace_import_text").performTextInput("ошибка")
        ui.onNodeWithTag("trace_import_confirm").performClick()
        ui.onNodeWithText("Переходы не найдены.", substring = true).assertIsDisplayed()
        ui.onNodeWithTag("trace_import_text").performTextReplacement("1  10.1.0.1  1.51 ms\n2  * * *\n3  8.8.8.8  51 ms")
        ui.onNodeWithTag("trace_import_confirm").performClick()
        ui.onNodeWithText("Из вставленной трассы").assertIsDisplayed()
        ui.onNodeWithText("Переходов · 3", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Без ответа · 1", substring = true).assertIsDisplayed()
        ui.onNodeWithTag("trace_play").assertDoesNotExist()
        ui.onNodeWithText("Все переходы измерения").performClick()
        ui.onNodeWithTag("route_hop_2").performClick()
        ui.onNodeWithText("Узел 2 · Без ответа").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun verticalGestureOverTheFittedMapScrollsToTheTraceControls() {
        val page = ScrollState(0)
        val hops = listOf(RouteMapHop(1, "84.200.69.80", "DE", 14), RouteMapHop(2, "8.8.8.8", "US", 26))
        ui.setContent {
            LerNetTheme {
                Column(Modifier.fillMaxSize().verticalScroll(page)) {
                    Spacer(Modifier.height(530.dp))
                    RouteWorldMap(hops)
                    Spacer(Modifier.height(500.dp))
                }
            }
        }
        ui.onNodeWithTag("trace_play").assertIsNotDisplayed()
        ui.onNodeWithTag("route_world_glass").performTouchInput { swipeUp() }
        ui.runOnIdle { assertTrue("The map consumed the page scroll", page.value > 0) }
        ui.onNodeWithTag("trace_play").assertIsDisplayed()
    }
}
