package app.lernet.vpn

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.lernet.ui.controls.*
import app.lernet.engine.policy.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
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
        val sources = listOf(QuickSource("office", "Работа", folder = true)) + (1..300).map {
            QuickSource("profile-$it", if (it == 1) "Основной" else "Дежурный резерв · регион $it", group = "Работа", selected = it == 1) }
        var selected by mutableStateOf<QuickSource?>(null)
        rule.setContent {
            MaterialTheme(colorScheme = LightGuide.scheme) {
                QuickConnectionPanel("Нет ответа через VPN", "До сервера · 24 мс", selected?.name ?: "Основной",
                    sources.map { row -> selected?.let { row.copy(selected = row.id == it.id) } ?: row },
                    EdgeLink.LOST, { selected = it }, {})
            }
        }
        rule.onNodeWithText("Нет ответа через VPN").assertIsDisplayed()
        rule.onNode(isSelected().and(hasClickAction())).assertIsNotEnabled()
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
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
        rule.onNodeWithTag("quick_search_open").performTouchInput { click(center) }
        rule.onNodeWithText("Конфиг или папка").performTextInput("300")
        rule.onNodeWithText(sources.last().name).performTouchInput { click(center) }
        rule.runOnIdle { assertEquals(sources.last(), selected) }
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
        assertFalse(org.robolectric.Shadows.shadowOf(rule.activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)).isSoftInputVisible)
        rule.onNodeWithText(sources.last().name).assertIsDisplayed()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun androidSystemMotionSettingKeepsTheSignalSteadyForTheWholeRecoveryWindow() = runTest {
        val context = rule.activity
        val resolver = context.contentResolver
        val key = android.provider.Settings.Global.ANIMATOR_DURATION_SCALE
        val previous = android.provider.Settings.Global.getFloat(resolver, key, 1f)
        try {
            android.provider.Settings.Global.putFloat(resolver, key, 0f)
            val link = MutableStateFlow(EdgeLink.LOST)
            val lights = mutableListOf<EdgeLight>()
            edgeLights(link, app.lernet.ui.motion.systemMotionReduced(context)) { testScheduler.currentTime }
                .onEach(lights::add).launchIn(backgroundScope)
            advanceTimeBy(12_000); runCurrent()
            assertEquals(EdgeLight.Alert, lights.last())
            link.value = EdgeLink.HEALTHY; runCurrent()
            val count = lights.size
            assertTrue(lights.last().visible && lights.last().recovering)
            advanceTimeBy(3_999); runCurrent()
            assertEquals(count, lights.size)
            advanceTimeBy(1); runCurrent()
            assertEquals(EdgeLight.Hidden, lights.last())
        } finally { android.provider.Settings.Global.putFloat(resolver, key, previous) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun nativeOverlayFadesInPlaceAndOpensThePickerDuringRecovery() = runTest {
        val context = rule.activity
        val links = MutableStateFlow(EdgeLink.LOST)
        var light = EdgeLight.Hidden
        edgeLights(links, flowOf(false)) { testScheduler.currentTime }.onEach { light = it }.launchIn(backgroundScope)
        var launched: android.content.Intent? = null
        val view = EdgeMarkerSurface(context) { launched = QuickPanelActivity.intent(context, true) }
        val w = (48 * context.resources.displayMetrics.density).toInt()
        val h = (58 * context.resources.displayMetrics.density).toInt()
        rule.runOnIdle { (context.findViewById<android.view.ViewGroup>(android.R.id.content))
            .addView(view, android.view.ViewGroup.LayoutParams(w, h)) }
        view.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY))
        view.layout(0, 0, w, h)
        for (ms in listOf(11_999L, 12_000L, 14_000L, 15_000L, 16_000L, 17_000L, 17_999L, 18_000L)) {
            advanceTimeBy(ms - testScheduler.currentTime); runCurrent()
            if (ms == 14_000L) { links.value = EdgeLink.HEALTHY; runCurrent() }
            assertEquals(ms in 12_000L until 18_000L, light.visible)
            view.show(light, "Нет ответа")
            val image = Bitmap.createBitmap(w * 2, h + 40, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image); canvas.drawColor(0xff192427.toInt()); canvas.translate(0f,20f)
            if (light.visible) view.draw(canvas)
            dir.resolve("android-edge-$ms.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
            if (ms == 16_000L) {
                val down = android.view.MotionEvent.obtain(ms, ms, android.view.MotionEvent.ACTION_DOWN, w/2f, h/2f, 0)
                val up = android.view.MotionEvent.obtain(ms, ms+80, android.view.MotionEvent.ACTION_UP, w/2f, h/2f, 0)
                assertTrue(view.dispatchTouchEvent(down)); assertTrue(view.dispatchTouchEvent(up))
                down.recycle(); up.recycle()
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                assertEquals(QuickPanelActivity.intent(context, true).action, launched?.action)
            }
        }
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
