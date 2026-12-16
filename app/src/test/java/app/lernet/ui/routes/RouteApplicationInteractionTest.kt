package app.lernet.ui.routes

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import app.lernet.R
import app.lernet.ui.settings.AppsThroughVpnScreen
import app.lernet.ui.settings.DeviceApp
import app.lernet.ui.theme.LerNetTheme
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w320dp-h700dp-mdpi")
class RouteApplicationInteractionTest : RouteValueFixture() {
    @Test fun anUnlistedAppCanBeReviewedAndTakenOutWithoutLosingItsNeighbour() {
        val listed = ui.activity.packageName
        val missing = "org.example.notes"
        val initial = listOf("!$listed", missing)
        var selected by mutableStateOf(initial)
        content(1.35f) { AppSelectionField(selected) { selected = it } }
        click("route_app_pick")
        ui.waitUntil(6000) { ui.onAllNodesWithTag("route_app_$listed").fetchSemanticsNodes().isNotEmpty() }
        tag("route_app_selected").assertIsDisplayed().performClick()
        val entry = tag("route_app_$missing")
        entry.assertIsDisplayed().assertIsOn().assertTextContains(ui.activity.getString(R.string.apps_missing))
        val before = entry.fetchSemanticsNode().boundsInWindow
        capture("android-rule-app-missing")
        entry.performTouchInput { click(center) }
        entry.assertIsOff()
        assertEquals(before, entry.fetchSemanticsNode().boundsInWindow)
        tag("route_app_$listed").assertIsOn().assertTextContains(ui.activity.getString(R.string.rule_except_app))
        tag("route_app_apply").performClick()
        ui.runOnIdle { assertEquals(listOf("!$listed"), selected) }
    }

    @Test fun anInterruptedAppReadCanBeRetriedWithoutClosingSettings() {
        val id = "org.example.notes"
        val calls = AtomicInteger()
        ui.setContent {
            LerNetTheme {
                AppsThroughVpnScreen(setOf(id), { error("Unexpected edit") }, {}) {
                    if (calls.incrementAndGet() == 1) throw CancellationException("Only the app lookup stopped")
                    listOf(DeviceApp("Заметки", id, false))
                }
            }
        }
        ui.waitUntil(5000) { ui.onAllNodesWithTag("apps_retry").fetchSemanticsNodes().isNotEmpty() }
        tag("apps_retry").performScrollTo().performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("Заметки").fetchSemanticsNodes().isNotEmpty() }
        tag("app_$id").assertIsOff()
        tag("apps_retry").assertDoesNotExist()
        ui.runOnIdle { assertEquals(2, calls.get()) }
    }

    @Test fun anAppRuleKeepsItsDraftAndSearchWhenPermissionReturns() {
        val notes = "org.example.notes"
        val calls = AtomicInteger()
        val accepted = mutableListOf<List<String>>()
        content(1.35f) {
            InstalledAppDialog(listOf("!$notes"), single = false, onChange = { accepted += it }, onDismiss = {}) {
                if (calls.incrementAndGet() == 1) throw SecurityException("No list yet")
                listOf(InstalledApp("Заметки", notes), InstalledApp("Браузер", "org.example.browser"))
            }
        }
        ui.waitUntil(6000) { ui.onAllNodesWithTag("route_app_retry").fetchSemanticsNodes().isNotEmpty() }
        val row = tag("route_app_$notes")
        tag("route_app_search").performTextReplacement("notes")
        row.assertIsOn().assertTextContains(ui.activity.getString(R.string.rule_apps_saved))
        row.performClick()
        capture("android-rule-app-locked")
        tag("route_app_retry").performScrollTo().performClick()
        ui.waitUntil(6000) { ui.onAllNodesWithText("Заметки").fetchSemanticsNodes().isNotEmpty() }
        tag("route_app_retry").assertDoesNotExist()
        tag("route_app_org.example.browser").assertDoesNotExist()
        row.assertIsOff()
        capture("android-rule-app-recovered")
        tag("route_app_apply").performClick()
        ui.runOnIdle {
            assertEquals(2, calls.get())
            assertEquals(listOf(emptyList<String>()), accepted)
        }
    }

    @Test
    @Config(qualifiers = "w670dp-h320dp-land-mdpi")
    fun aSingleSimulationAppCanBeChangedInLandscape() {
        val name = "org.example.notes"
        val accepted = mutableListOf<List<String>>()
        content(1.5f) {
            InstalledAppDialog(listOf("org.other.saved"), single = true, onChange = { accepted += it }, onDismiss = {}) {
                listOf(InstalledApp("Заметки", name))
            }
        }
        ui.waitUntil(6000) { ui.onAllNodesWithTag("route_app_rows").fetchSemanticsNodes().isNotEmpty() }
        tag("route_app_search").performTextReplacement("Заметки")
        tag("route_app_selected").assertDoesNotExist()
        tag("route_app_$name").performScrollTo().assertIsDisplayed().performTouchInput { click(center) }
        tag("route_app_apply").assertIsDisplayed()
        capture("android-rule-app-landscape")
        tag("route_app_apply").performTouchInput { click(center) }
        ui.runOnIdle { assertEquals(listOf(listOf(name)), accepted) }
    }

    @Test fun installedAppSelectionCannotCreateBothSignsAndCancelLeavesTheOriginalBlockIntact() {
        val id = ui.activity.packageName
        var selected by mutableStateOf(listOf("!" + id, "org.spare.app"))
        content { AppSelectionField(selected) { selected = it } }
        fun pick() {
            click("route_app_pick")
            tag("route_app_search").performTextReplacement(id)
            ui.waitUntil(6000) { ui.onAllNodesWithTag("route_app_" + id).fetchSemanticsNodes().isNotEmpty() }
        }
        val app = tag("route_app_" + id)
        pick()
        app.assertIsOn()
        val before = app.fetchSemanticsNode().boundsInWindow
        capture("android-rule-app")
        app.performClick().assertIsOff().assertTextContains(ui.activity.getString(R.string.rule_app_removed))
        assertEquals(before, app.fetchSemanticsNode().boundsInWindow)
        tag("route_app_cancel").performClick()
        ui.runOnIdle { assertEquals(listOf("!" + id, "org.spare.app"), selected) }
        pick()
        app.performClick().performClick().assertTextContains(ui.activity.getString(R.string.rule_app_included))
        tag("route_app_apply").performClick()
        ui.runOnIdle { assertEquals(listOf("org.spare.app", id), selected) }
    }
}
