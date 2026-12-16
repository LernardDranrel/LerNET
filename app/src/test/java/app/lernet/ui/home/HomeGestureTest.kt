package app.lernet.ui.home

import android.app.Application
import android.provider.Settings
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import app.lernet.ui.controls.AppearanceControls
import app.lernet.ui.controls.InspectorReading
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.motion.rememberSystemMotionReduced
import app.lernet.ui.nav.SessionInspectorDrawer
import app.lernet.ui.theme.LerNetTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h720dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeGestureTest : HomeScreenFixture() {
    @Test
    @Config(qualifiers = "w568dp-h320dp-land-mdpi")
    fun aSidePullBeginsInsideTheBackInsetWithoutStealingTapsOrScrolling() {
        var taps = 0
        var opened = ""
        val position = ScrollState(0)
        val rows = (1..9).map { InspectorReading("Этап $it", "Доступен") }
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    SessionInspectorDrawer(
                        "Проверка пути", rows, { opened = "report" },
                        onJournal = { opened = "journal" }, onTrace = { opened = "trace" }
                    ) {
                        Box(Modifier.fillMaxSize().verticalScroll(position)) {
                            Box(Modifier.fillMaxWidth().height(900.dp), contentAlignment = Alignment.CenterEnd) {
                                Spacer(
                                    Modifier.fillMaxHeight().width(48.dp).clickable(onClickLabel = "Проверить касание у края") {
                                        taps++
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
        fun settle() {
            ui.mainClock.advanceTimeBy(800)
            ui.waitForIdle()
        }
        ui.onRoot().performTouchInput { click(Offset(width - 9f, centerY)) }
        settle()
        assertEquals(1, taps)
        ui.onRoot().performTouchInput { swipe(Offset(width - 10f, height * .78f), Offset(width - 12f, height * .22f)) }
        settle()
        assertTrue(position.value > 0)
        ui.onRoot().performTouchInput { swipeLeft(startX = width - 94f, endX = width * .38f) }
        settle()
        ui.onNodeWithTag("inspector_close").assertDoesNotExist()
        ui.onRoot().performTouchInput { swipeLeft(startX = width - 38f, endX = width * .38f) }
        settle()
        assertEquals(1, taps)
        ui.onNodeWithTag("inspector_close").assertIsDisplayed()
        ui.onNodeWithText("Этап 1").assertIsDisplayed()
        capture("android-inspector-short-top")
        ui.onNodeWithTag("inspector_journal").performScrollTo().assertIsDisplayed()
        settle()
        capture("android-inspector-short-actions")
        ui.onNodeWithTag("inspector_journal").performTouchInput { click(center) }
        settle()
        ui.onNodeWithTag("inspector_close").assertDoesNotExist()
        assertEquals("journal", opened)
        assertEquals(1, taps)
    }

    @Test fun motionFollowsAnAccessibilityChangeWhileVisibleAndTheEntireRowHasOneSwitch() {
        val resolver = ui.activity.contentResolver // Robolectric's in-memory settings only.
        val setting = Settings.Global.ANIMATOR_DURATION_SCALE
        Settings.Global.putFloat(resolver, setting, 1f)
        var reduced by mutableStateOf(false)
        val writes = mutableListOf<Boolean>()
        ui.setContent {
            LerNetTheme {
                val system = rememberSystemMotionReduced()
                InstrumentAppearance(100, reduced || system) {
                    AppearanceControls(100, reduced, {}, {
                        writes += it
                        reduced = it
                    })
                }
            }
        }
        val label = "Сейчас движение уже сокращено системой."
        val row = ui.onNodeWithTag("appearance_reduce")
        row.assertIsOff()
        ui.onNodeWithText(label).assertDoesNotExist()
        ui.runOnIdle {
            Settings.Global.putFloat(resolver, setting, 0f)
            resolver.notifyChange(Settings.Global.getUriFor(setting), null)
        }
        ui.waitUntil(5000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        row.assertIsOff().performTouchInput { click(centerLeft + Offset(12f, 0f)) }
        row.assertIsOn()
        ui.onNodeWithText(label).assertDoesNotExist()
        ui.runOnIdle {
            Settings.Global.putFloat(resolver, setting, 1f)
            resolver.notifyChange(Settings.Global.getUriFor(setting), null)
        }
        row.assertIsOn().performClick()
        row.assertIsOff()
        ui.waitUntil(5000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isEmpty() }
        assertEquals(listOf(true, false), writes)
    }
}
