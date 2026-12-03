package app.lernet.ui.status

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.lernet.engine.net.HopStop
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

    @Test fun recordedRouteKeepsSilentNodesAndSelectsCountryWithoutRefreshing() {
        val hops = listOf(HopStop("192.168.1.1", null, false), HopStop(null, null, true),
            HopStop("77.88.8.8", "RU", false, rttMs = 14), HopStop("8.8.8.8", "US", false, rttMs = 72))
        val snapshot = app.lernet.engine.ConnectionSnapshot.idle().copy(hops = hops, hopHost = "vpn.example")
        ui.setContent { LerNetTheme {
            androidx.compose.material3.Surface(color = app.lernet.ui.controls.LightGuide.background) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                    HopPathLine(snapshot, { error("Unexpected live probe") }, modifier = androidx.compose.ui.Modifier.testTag("phone_trace"))
                }
            }
        } }
        ui.onNodeWithTag("route_hop_2").performClick()
        ui.onNodeWithText("Узел 2 · Без ответа").assertIsDisplayed()
        ui.onNodeWithTag("route_hop_4").performClick()
        ui.onNodeWithText("8.8.8.8 · 72 мс").assertIsDisplayed()
        val panelHeight = ui.onNodeWithTag("phone_trace").fetchSemanticsNode().boundsInRoot.bottom.toInt()
        ui.runOnIdle {
            val view = ui.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val file = File("build/reports/ui/android-trace-map.png")
            file.parentFile.mkdirs()
            val height = panelHeight.coerceIn(1, bitmap.height)
            val panel = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, height)
            file.outputStream().use { assertTrue(panel.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            if (panel !== bitmap) panel.recycle()
            bitmap.recycle()
        }
    }
}
