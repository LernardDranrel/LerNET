package app.lernet.vpn

import android.R as AndroidR
import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import app.lernet.MainActivity
import app.lernet.engine.policy.EdgeLight
import app.lernet.engine.policy.EdgeLink
import app.lernet.engine.policy.PathReading
import app.lernet.engine.policy.QuickFeedback
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.QuickSwitch
import app.lernet.engine.policy.edgeLights
import app.lernet.review.recordFrame
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.QuickConnectionPanel
import app.lernet.ui.controls.QuickPanelActions
import app.lernet.ui.controls.QuickPanelReading
import app.lernet.ui.controls.QuickSource
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.motion.systemMotionReduced
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h720dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuickPanelRenderTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dir = File("build/reports/ui/quick").apply { mkdirs() }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun aNewSessionWithTheSameCassettesUsesTheLatestRenderedChoice() {
        var session by mutableStateOf(1)
        val rows = listOf(QuickSource("a", "Основной"), QuickSource("b", "Резерв"))
        val picked = mutableListOf<Int>()
        rule.setContent {
            MaterialTheme(colorScheme = LightGuide.scheme) {
                val shown = session
                val reading = QuickPanelReading("Подключено", "Сеанс $shown", null, EdgeLink.HEALTHY)
                QuickConnectionPanel(
                    reading,
                    rows,
                    QuickPanelActions(pick = { picked += shown }, close = {}),
                )
            }
        }
        rule.onNodeWithText("Сеанс 1").assertIsDisplayed()
        rule.runOnIdle { session = 2 }
        rule.onNodeWithText("Сеанс 2").assertIsDisplayed()
        rule.onNodeWithText("Резерв").performClick()
        rule.onNodeWithTag("quick_search_open").performClick()
        rule.onNodeWithTag("quick_search").performTextReplacement("Рез")
        rule.runOnIdle { session = 3 }
        rule.onNodeWithTag("quick_search").performKeyInput { pressKey(Key.Enter) }
        rule.runOnIdle { assertEquals(listOf(2, 3), picked) }
    }

    @Test
    @Config(qualifiers = "w292dp-h630dp-xhdpi")
    fun aLongSiblingNumberAndTheRefusedChoiceRemainReadableAtLargeScale() {
        val label = "Санкт-Петербург · Междугородняя линия"
        val first = QuickSource("a", "$label · №1", group = "Работа")
        val second = QuickSource("b", "$label · №2", group = "Работа")
        var feedback by mutableStateOf<QuickFeedback?>(null)
        val picks = mutableListOf<String>()
        rule.setContent {
            MaterialTheme(colorScheme = LightGuide.scheme) {
                InstrumentAppearance(150, true) {
                    Box(Modifier.fillMaxSize().instrumentDesk()) {
                        QuickConnectionPanel(
                            QuickPanelReading("Подключено", null, "Резерв", EdgeLink.HEALTHY, feedback),
                            listOf(first, second),
                            QuickPanelActions(
                                pick = {
                                    picks += it.id
                                    feedback = QuickFeedback(it.name, QuickResult.Refused("Выход не отвечает"))
                                },
                                close = {},
                            ),
                        )
                    }
                }
            }
        }
        fun complete(title: String) {
            val result = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText(title, useUnmergedTree = true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(result) }
            val text = result.single()
            val measured = text.multiParagraph
            assertFalse(
                "$title · ${text.size} / ${measured.width} × ${measured.height}, end ${text.getLineRight(0)}",
                text.hasVisualOverflow,
            )
            assertFalse(text.isLineEllipsized(text.lineCount - 1))
            assertEquals(title.length, text.getLineEnd(text.lineCount - 1, visibleEnd = true))
        }
        complete(first.name)
        complete(second.name)
        quickFrame("android-quick-siblings")
        rule.onNodeWithTag("quick_search_open").performClick()
        rule.onNodeWithTag("quick_search").performTextReplacement("Работа №2")
        rule.onNodeWithText(first.name).assertDoesNotExist()
        complete(second.name)
        rule.onNodeWithTag("quick_profile_b").performTouchInput { click(center) }
        rule.onNodeWithText("Выход не отвечает").assertIsDisplayed()
        complete("Переход на «${second.name}»")
        complete("Сейчас · Резерв")
        quickFrame("android-quick-sibling-refused")
        rule.onNodeWithTag("quick_hide_notice").assertIsDisplayed().performClick()
        rule.onNodeWithText("Выход не отвечает").assertDoesNotExist()
        rule.onNodeWithText("Резерв").assertIsDisplayed()
        rule.onNodeWithTag("quick_profile_b").performScrollTo().performClick()
        rule.onNodeWithText("Выход не отвечает").assertIsDisplayed()
        assertEquals(listOf("b", "b"), picks)
    }

    @Test
    @Config(qualifiers = "w384dp-h178dp-xhdpi")
    fun searchCanShowTheOnlyMatchAboveALandscapeKeyboard() {
        val sources = listOf(QuickSource("a", "Линия"), QuickSource("b", "Город"))
        val picks = mutableListOf<String>()
        rule.setContent {
            MaterialTheme(colorScheme = LightGuide.scheme) {
                InstrumentAppearance(150, true) {
                    Box(Modifier.fillMaxSize().instrumentDesk()) {
                        QuickConnectionPanel(
                            QuickPanelReading("Отключено", null, null, EdgeLink.INACTIVE),
                            sources,
                            QuickPanelActions(pick = { picks += it.id }, close = {}),
                        )
                    }
                }
            }
        }
        val open = rule.onNodeWithTag("quick_search_open")
        open.performClick()
        rule.onNodeWithTag("quick_search").performTextReplacement("Гор")
        val row = rule.onNodeWithTag("quick_profile_b").assertIsDisplayed()
        val density = rule.activity.resources.displayMetrics.density
        assertTrue(row.fetchSemanticsNode().boundsInWindow.height >= 48f * density)
        quickFrame("android-quick-flat-search")
        open.performTouchInput { click(center) }
        rule.onNodeWithTag("quick_search").assertDoesNotExist()
        quickFrame("android-quick-flat-return")
        rule.onNodeWithText("Отключено").assertIsDisplayed()
        assertTrue(picks.isEmpty())
    }

    private fun quickFrame(name: String) {
        rule.runOnIdle {
            val view = rule.activity.window.decorView
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(image))
                recordFrame("$name.png", view)
                dir.resolve("$name.png").outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                image.recycle()
            }
        }
    }

    @Test
    @Config(qualifiers = "w330dp-h315dp-mdpi")
    fun aLongQuickListReturnsToTheSwitchResultAndShowsARefusalOnAShortScreen() {
        val sources = (1..85).map { QuickSource("id$it", "Кассета $it", group = "Группа $it") }
        var feedback by mutableStateOf<QuickFeedback?>(null)
        val reason = "Выбранный выход сейчас не отвечает"
        rule.setContent {
            MaterialTheme(colorScheme = LightGuide.scheme) {
                QuickConnectionPanel(
                    QuickPanelReading("Подключено", null, "Нидерланды", EdgeLink.HEALTHY, feedback),
                    sources,
                    QuickPanelActions(
                        pick = { feedback = QuickFeedback(it.name, QuickResult.Refused(reason)) },
                        close = {},
                    ),
                )
            }
        }
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(85)
        rule.onNodeWithText("Кассета 85").assertIsDisplayed().performClick()
        rule.onNodeWithText(reason).assertIsDisplayed()
        rule.onNodeWithText("Переход на «Кассета 85»").assertIsDisplayed()
        rule.onNodeWithText("Сейчас · Нидерланды").assertIsDisplayed()
    }

    @Test
    fun newerSelectionHidesThePreviousAcknowledgementWithoutWaitingForATimer() {
        var switched by mutableStateOf(false)
        val feedback = QuickFeedback("Резерв", QuickResult.Connected, "b")
        rule.setContent {
            MaterialTheme(colorScheme = LightGuide.scheme) {
                val sources = listOf(
                    QuickSource("a", "Основной", selected = switched),
                    QuickSource("b", "Резерв", selected = !switched),
                )
                val name = if (switched) "Основной" else "Резерв"
                QuickConnectionPanel(
                    QuickPanelReading("Подключено", null, name, EdgeLink.HEALTHY, feedback),
                    sources,
                    QuickPanelActions(pick = {}, close = {}),
                )
            }
        }
        rule.onNodeWithText("Трафик проходит · Резерв").assertIsDisplayed()
        rule.runOnIdle { switched = true }
        rule.onNodeWithText("Трафик проходит · Резерв").assertDoesNotExist()
        rule.onNode(hasText("Основной") and hasAnyAncestor(hasTestTag("quick_status"))).assertIsDisplayed()
        rule.runOnIdle { switched = false }
        rule.onNodeWithText("Трафик проходит · Резерв").assertDoesNotExist()
        rule.onNode(hasText("Резерв") and hasAnyAncestor(hasTestTag("quick_status"))).assertIsDisplayed()
    }

    @Test
    fun aDismissedRefusalStaysDismissedAcrossPanelRecreationAndANewAttemptStillReportsIt() {
        var generation by mutableStateOf(1)
        val rows = listOf(QuickSource("a", "Основной", selected = true), QuickSource("b", "Резерв"))
        rule.setContent {
            MaterialTheme(colorScheme = LightGuide.scheme) {
                val scope = rememberCoroutineScope()
                val picker = remember { QuickSwitch(scope) }
                val feedback by picker.feedback.collectAsState()
                key(generation) {
                    QuickConnectionPanel(
                        QuickPanelReading("Подключено", null, "Основной", EdgeLink.HEALTHY, feedback),
                        rows,
                        QuickPanelActions(
                            pick = { row -> picker.pick(row.name, row.id) { QuickResult.Refused("Сервер не отвечает") } },
                            close = {},
                        ),
                    )
                }
            }
        }
        rule.onNodeWithTag("quick_profile_b").performClick()
        rule.onNodeWithText("Сервер не отвечает").assertIsDisplayed()
        rule.onNodeWithTag("quick_hide_notice").performClick()
        rule.onNodeWithText("Сервер не отвечает").assertDoesNotExist()
        rule.runOnIdle { generation++ }
        rule.onNodeWithText("Сервер не отвечает").assertDoesNotExist()
        rule.onNodeWithTag("quick_profile_b").performClick()
        rule.onNodeWithText("Сервер не отвечает").assertIsDisplayed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun quickSearchUsesTheFolderAndNameTogetherWithEnter() {
        val a = QuickSource("a", "Осень", group = "Работа")
        val b = QuickSource("b", "Осень", group = "Дома")
        val sources = listOf(a, b, QuickSource("c", "Весна", group = "Работа"))
        var chosen: QuickSource? = null
        rule.setContent {
            MaterialTheme(colorScheme = LightGuide.scheme) {
                QuickConnectionPanel(
                    QuickPanelReading("Отключено", null, null, EdgeLink.INACTIVE),
                    sources,
                    QuickPanelActions(pick = { chosen = it }, close = {}),
                )
            }
        }
        rule.onNodeWithTag("quick_search_open").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("осеНь рабо")
        rule.onNodeWithText("Осень").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
        rule.runOnIdle { assertEquals(a, chosen) }
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
        rule.onNodeWithText("Отключено").assertIsDisplayed()
    }

    @Test fun theLastItemDroppingOutOfThePickerRestoresTheLiveSignalAndClosesTheKeyboard() {
        var sources by mutableStateOf(listOf(QuickSource("a", "Весна")))
        rule.setContent {
            MaterialTheme(colorScheme = LightGuide.scheme) {
                QuickConnectionPanel(
                    QuickPanelReading("Ждём сеть", null, null, EdgeLink.LOST),
                    sources,
                    QuickPanelActions(pick = { error("Unavailable") }, close = {}),
                )
            }
        }
        rule.onNodeWithTag("quick_search_open").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("ве")
        rule.runOnIdle { sources = emptyList() }
        rule.onNodeWithText("Ждём сеть").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
    }

    @Test fun notificationButtonsRetainTheirOwnOperationAndSession() {
        val context = rule.activity
        val buttons = listOf(
            QuickPanelActivity.pending(context, false), QuickPanelActivity.pending(context, true),
            QuickPanelActivity.pending(context, false, expert = true), QuickPanelActivity.expertExits(context)
        )
        assertEquals(4, buttons.toSet().size)
        assertTrue(buttons.all { it.isImmutable })
        val targets = buttons.map { Shadows.shadowOf(it).savedIntent }
        assertEquals(3, targets.take(3).map { it.action }.toSet().size)
        assertEquals(MainActivity.OPEN_EXPERT_EXITS, targets.last().action)
        val main = context.packageManager.getActivityInfo(requireNotNull(targets.last().component), 0)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, main.launchMode)
        assertNotEquals(
            main.taskAffinity,
            context.packageManager.getActivityInfo(requireNotNull(targets.first().component), 0).taskAffinity
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h380dp-xhdpi")
    fun panelChecksTheCurrentPathWithoutSwitchingAndShowsAutomaticBoostActivity() {
        var path by mutableStateOf<PathReading>(PathReading.Ready)
        var count = 0
        rule.setContent {
            MaterialTheme(colorScheme = LightGuide.scheme) {
                Box(Modifier.fillMaxSize().instrumentDesk()) {
                    QuickConnectionPanel(
                        QuickPanelReading(
                            "Подключено", "До сервера · 9 мс", "Берлин", EdgeLink.HEALTHY,
                            path = path, boostSummary = "Boost · с ответом 41 из 42"
                        ),
                        listOf(QuickSource("a", "Берлин", selected = true), QuickSource("b", "Роттердам")),
                        QuickPanelActions(
                            pick = { error("Unrequested switch") },
                            close = {},
                            checkPath = {
                                count++
                                path = PathReading.Checking
                            },
                        ),
                    )
                }
            }
        }
        rule.onNodeWithTag("quick_boost").assertIsDisplayed()
        rule.onNodeWithTag("quick_check").performTouchInput { click(center) }
        rule.onNodeWithTag("quick_check").assertIsNotEnabled()
        rule.runOnIdle { path = PathReading.Waiting(8) }
        rule.onNodeWithText("Проверим через 8 с").assertIsDisplayed()
        rule.runOnIdle { path = PathReading.Result(54, 1_790_000_000_000) }
        rule.onNodeWithText("Через выход · 54 мс", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("quick_check").assertIsEnabled()
        rule.runOnIdle {
            assertEquals(1, count)
            val view = rule.activity.window.decorView
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            recordFrame("android-quick-check.png", view)
            dir.resolve("android-quick-check.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
        }
    }

    @Test fun panelShowsTheLiveStateAndSelectsAnExitFromHundreds() {
        val sources = listOf(QuickSource("office", "Работа", folder = true)) + (1..300).map {
            QuickSource("profile-$it", if (it == 1) "Основной" else "Дежурный резерв · регион $it", group = "Работа", selected = it == 1)
        }
        var selected by mutableStateOf<QuickSource?>(null)
        rule.setContent {
            MaterialTheme(colorScheme = LightGuide.scheme) {
                QuickConnectionPanel(
                    QuickPanelReading("Нет ответа через VPN", "До сервера · 24 мс", selected?.name ?: "Основной", EdgeLink.LOST),
                    sources.map { row -> selected?.let { row.copy(selected = row.id == it.id) } ?: row },
                    QuickPanelActions(pick = { selected = it }, close = {}),
                )
            }
        }
        rule.onNodeWithText("Нет ответа через VPN").assertIsDisplayed()
        rule.onNode(isSelected().and(hasClickAction())).assertIsNotEnabled()
        val panel = rule.onNodeWithTag("quick_panel").fetchSemanticsNode().boundsInWindow
        rule.runOnIdle {
            val view = rule.activity.window.decorView
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            recordFrame("android-quick-library.png", view)
            val cropped = Bitmap.createBitmap(image, panel.left.toInt(), panel.top.toInt(), panel.width.toInt(), panel.height.toInt())
            dir.resolve("android-quick-library.png").outputStream().use { cropped.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (cropped !== image) cropped.recycle()
            image.recycle()
        }
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
        rule.onNodeWithTag("quick_search_open").performTouchInput { click(center) }
        rule.onNodeWithTag("quick_search").assertContentDescriptionEquals("Конфиг или папка").performTextInput("300")
        rule.onNodeWithText(sources.last().name).performTouchInput { click(center) }
        rule.runOnIdle { assertEquals(sources.last(), selected) }
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
        assertFalse(
            Shadows.shadowOf(
                rule.activity.getSystemService(InputMethodManager::class.java)
            ).isSoftInputVisible
        )
        rule.onNodeWithText(sources.last().name).assertIsDisplayed()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun androidSystemMotionSettingKeepsTheSignalSteadyForTheWholeRecoveryWindow() = runTest {
        val context = rule.activity
        val resolver = context.contentResolver
        val key = Settings.Global.ANIMATOR_DURATION_SCALE
        val previous = Settings.Global.getFloat(resolver, key, 1f)
        try {
            Settings.Global.putFloat(resolver, key, 0f)
            val link = MutableStateFlow(EdgeLink.LOST)
            val lights = mutableListOf<EdgeLight>()
            edgeLights(link, systemMotionReduced(context)) { testScheduler.currentTime }
                .onEach(lights::add).launchIn(backgroundScope)
            advanceTimeBy(12_000)
            runCurrent()
            assertEquals(EdgeLight.Alert, lights.last())
            link.value = EdgeLink.HEALTHY
            runCurrent()
            val count = lights.size
            assertTrue(lights.last().visible && lights.last().recovering)
            advanceTimeBy(3_999)
            runCurrent()
            assertEquals(count, lights.size)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(EdgeLight.Hidden, lights.last())
        } finally {
            Settings.Global.putFloat(resolver, key, previous)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun nativeOverlayFadesInPlaceAndOpensThePickerDuringRecovery() = runTest {
        val context = rule.activity
        val links = MutableStateFlow(EdgeLink.LOST)
        var light = EdgeLight.Hidden
        edgeLights(links, flowOf(false)) { testScheduler.currentTime }.onEach { light = it }.launchIn(backgroundScope)
        var launched: Intent? = null
        val view = EdgeMarkerSurface(context) { launched = QuickPanelActivity.intent(context, true) }
        val w = (48 * context.resources.displayMetrics.density).toInt()
        val h = (58 * context.resources.displayMetrics.density).toInt()
        rule.runOnIdle {
            (context.findViewById<ViewGroup>(AndroidR.id.content))
                .addView(view, ViewGroup.LayoutParams(w, h))
        }
        view.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, w, h)
        for (ms in listOf(11_999L, 12_000L, 14_000L, 15_000L, 16_000L, 17_000L, 17_999L, 18_000L)) {
            advanceTimeBy(ms - testScheduler.currentTime)
            runCurrent()
            if (ms == 14_000L) {
                links.value = EdgeLink.HEALTHY
                runCurrent()
            }
            assertEquals(ms in 12_000L until 18_000L, light.visible)
            view.show(light, "Нет ответа")
            val image = Bitmap.createBitmap(w * 2, h + 40, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image)
            canvas.drawColor(0xff192427.toInt())
            canvas.translate(0f, 20f)
            if (light.visible) view.draw(canvas)
            dir.resolve("android-edge-$ms.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
            if (ms == 16_000L) {
                val down = MotionEvent.obtain(ms, ms, MotionEvent.ACTION_DOWN, w / 2f, h / 2f, 0)
                val up = MotionEvent.obtain(ms, ms + 80, MotionEvent.ACTION_UP, w / 2f, h / 2f, 0)
                assertTrue(view.dispatchTouchEvent(down))
                assertTrue(view.dispatchTouchEvent(up))
                down.recycle()
                up.recycle()
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                assertEquals(QuickPanelActivity.intent(context, true).action, launched?.action)
            }
        }
    }

    @Test fun theMarkerFollowsTheStartEdgeAndKeepsItsTouchAreaInBothDirections() {
        val width = 96
        val height = 116
        var opened = 0
        for (rtl in listOf(false, true)) {
            val view = EdgeMarkerSurface(rule.activity) { opened++ }
            view.layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            view.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
            )
            view.layout(0, 0, width, height)
            val lens = view.getChildAt(0)
            assertEquals(view.layoutDirection, lens.layoutDirection)
            val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            val near = if (rtl) width - 6 else 5
            assertTrue(Color.alpha(image.getPixel(near, 10)) > 0)
            assertEquals(0, Color.alpha(image.getPixel(width - 1 - near, 10)))
            assertTrue(lens.performClick())
            image.recycle()
        }
        assertEquals(2, opened)
    }

    @Test fun realEdgeMarkerIsBoundedAndReadableOnBothBackgrounds() {
        var clicks = 0
        val view = edgeMarker(rule.activity, "Нет ответа") { clicks++ }
        assertTrue(view.performClick())
        assertEquals(1, clicks)
        val density = rule.activity.resources.displayMetrics.density
        val w = (48 * density).toInt()
        val h = (58 * density).toInt()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, w, h)
        for ((name, color) in listOf("light" to 0xfff1efea.toInt(), "dark" to 0xff11191b.toInt())) {
            val image = Bitmap.createBitmap(w * 2, h * 2, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image)
            canvas.drawColor(color)
            canvas.translate(0f, h / 2f)
            view.draw(canvas)
            assertNotEquals(color, image.getPixel(w / 2, h))
            dir.resolve("android-edge-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
        }
    }
}
