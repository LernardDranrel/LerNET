package app.lernet.ui.expert

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.PatchBayDialog
import app.lernet.ui.theme.LerNetTheme
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h720dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PatchPanelDialogTest : DeviceDialogFixture() {
    @Test
    @Config(qualifiers = "w640dp-h320dp-land-mdpi")
    fun aShortPhoneShowsTheActualConnectionAndCanReturnFromAFilteredList() {
        val choices = (1..180).map { it to "Резерв $it" }
        val selections = mutableListOf<Int>()
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    PatchBayDialog("Куда направить", choices, 180, { it != 7 }, {}, selections::add)
                }
            }
        }
        capture("android-patch-short-active")
        rule.onNodeWithText("Резерв 180").assertIsSelected().assertIsDisplayed()
        val chosen = rule.onNode(
            hasText("Резерв 180", substring = true) and hasClickAction() and
                SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected)
        )
        chosen.assertIsDisplayed()
        rule.onNode(hasSetTextAction()).performTextInput("Резерв 7")
        rule.onNodeWithTag("patch_port:6").assertIsDisplayed().assertIsNotEnabled()
        capture("android-patch-short-filtered")
        chosen.assertIsDisplayed().performClick()
        rule.onNodeWithText("Резерв 180").assertIsDisplayed().assertIsSelected()
        assertEquals(emptyList<Int>(), selections)
    }

    @Test
    @Config(qualifiers = "w360dp-h718dp-mdpi")
    fun aFingerCanGrabTheBottomOfTheCableAndDropItOverTheExactPort() {
        val choices = (0..5).map { it to "Гнездо $it" }
        val selections = mutableListOf<Int>()
        rule.setContent {
            LerNetTheme {
                PatchBayDialog("Выход", choices, 2, { it != 3 }, {}, { selections += it })
            }
        }
        fun control(id: String) = rule.onNodeWithTag(id)
        val cable = control("patch_cable")
        val box = cable.fetchSemanticsNode().boundsInRoot
        fun drag(index: Int, outside: Boolean = false, cancelGesture: Boolean = false, keep: Boolean = false) {
            val port = control("patch_port:$index").fetchSemanticsNode().boundsInRoot
            val socket = Offset(if (outside) box.left - 10 else port.left + 4f, port.top + 6f)
            val end = socket - box.topLeft
            cable.performTouchInput {
                val start = Offset(4f, height - 4f)
                down(start)
                moveTo((start + end) / 2f, 85)
                moveTo(end, 120)
                if (keep) moveTo(end + Offset(2f, 4f), 60)
                if (cancelGesture) {
                    cancel()
                } else if (!keep) {
                    up()
                }
            }
        }
        drag(1, cancelGesture = true)
        drag(1, outside = true)
        drag(3)
        assertEquals(emptyList<Int>(), selections)
        rule.mainClock.autoAdvance = false
        try {
            drag(4, keep = true)
            rule.mainClock.advanceTimeBy(80)
            capture("android-patch-cable-held")
            assertEquals(emptyList<Int>(), selections)
            cable.performTouchInput { up() }
            rule.mainClock.advanceTimeBy(80)
        } finally {
            rule.mainClock.autoAdvance = true
        }
        assertEquals(listOf(4), selections)
    }

    @Test fun patchPanelKeepsAScrollableViewportAndConnectsAFilteredPort() {
        val names = listOf("Рабочий VPN", "Напрямую", "Блокировка", "Папка «Работа»", "Канал «Офис»", "Внешний прокси") +
            (7..180).map { "Резерв $it" }
        val choices = names.mapIndexed { index, name -> index to name }
        var chosen: Int? = null
        rule.setContent {
            LerNetTheme {
                Surface(Modifier.fillMaxSize()) {
                    PatchBayDialog("Выбор выхода", choices, 0, { true }, {}, { chosen = it })
                }
            }
        }
        rule.onNodeWithText("Рабочий VPN").assertIsSelected()
        capture("android-patch-panel")
        rule.onNode(hasSetTextAction()).performTextInput("180")
        rule.onNodeWithText("Резерв 180").performClick()
        assertEquals(179, chosen)
    }
}
