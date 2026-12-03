package app.lernet.vpn

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.lernet.ui.controls.*
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h720dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuickPanelRenderTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dir = File("build/reports/ui/quick").apply { mkdirs() }

    @Test fun notificationButtonsRetainTheirOwnOperationAndSession() {
        val context = rule.activity
        val buttons = listOf(QuickPanelActivity.pending(context, false), QuickPanelActivity.pending(context, true),
            QuickPanelActivity.pending(context, false, expert = true), QuickPanelActivity.expertExits(context))
        assertEquals(4, buttons.toSet().size)
        assertTrue(buttons.all { it.isImmutable })
        val targets = buttons.map { org.robolectric.Shadows.shadowOf(it).savedIntent }
        assertEquals(3, targets.take(3).map { it.action }.toSet().size)
        assertEquals(app.lernet.MainActivity.OPEN_EXPERT_EXITS, targets.last().action)
        val main = context.packageManager.getActivityInfo(requireNotNull(targets.last().component), 0)
        assertEquals(android.content.pm.ActivityInfo.LAUNCH_SINGLE_TASK, main.launchMode)
        assertNotEquals(main.taskAffinity, context.packageManager.getActivityInfo(requireNotNull(targets.first().component), 0).taskAffinity)
    }

    @Test fun panelShowsTheLiveStateAndSelectsAnExitFromHundreds() {
        val sources = (1..300).map { QuickSource("profile-$it", "Дежурный резерв · регион $it", group = "Производственная сеть") }
        var selected: QuickSource? = null
        rule.setContent {
            MaterialTheme(colorScheme = LightGuide.scheme) {
                QuickConnectionPanel("Нет ответа через VPN", "До сервера · 24 мс", sources.first().name,
                    sources, true, true, { selected = it }, {})
            }
        }
        rule.onNodeWithText("Нет ответа через VPN").assertIsDisplayed()
        val panel = rule.onNodeWithTag("quick_panel").fetchSemanticsNode().boundsInWindow
        rule.runOnIdle {
            val view = rule.activity.window.decorView
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            val cropped = Bitmap.createBitmap(image, panel.left.toInt(), panel.top.toInt(), panel.width.toInt(), panel.height.toInt())
            dir.resolve("android-quick-library.png").outputStream().use { cropped.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (cropped !== image) cropped.recycle()
            image.recycle()
        }
        rule.onNodeWithText("Конфиг или папка").performTextInput("300")
        rule.onNodeWithText(sources.last().name).performClick()
        rule.runOnIdle { assertEquals(sources.last(), selected) }
    }

    @Test fun realEdgeMarkerIsBoundedAndReadableOnBothBackgrounds() {
        var clicks = 0
        val view = edgeMarker(rule.activity, "Нет ответа") { clicks++ }
        assertTrue(view.performClick())
        assertEquals(1, clicks)
        val density = rule.activity.resources.displayMetrics.density
        val w = (48 * density).toInt()
        val h = (58 * density).toInt()
        view.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY))
        view.layout(0, 0, w, h)
        for ((name, color) in listOf("light" to 0xfff1efea.toInt(), "dark" to 0xff11191b.toInt())) {
            val image = Bitmap.createBitmap(w * 2, h * 2, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image); canvas.drawColor(color); canvas.translate(0f, h / 2f)
            view.draw(canvas)
            assertNotEquals(color, image.getPixel(w / 2, h))
            dir.resolve("android-edge-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
        }
    }
}
