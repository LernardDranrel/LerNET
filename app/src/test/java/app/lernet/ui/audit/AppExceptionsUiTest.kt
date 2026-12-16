package app.lernet.ui.audit

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import app.lernet.R
import app.lernet.ui.nav.Dest
import app.lernet.ui.settings.AppsThroughVpnScreen
import app.lernet.ui.settings.DeviceApp
import app.lernet.ui.settings.SettingField
import app.lernet.ui.settings.SettingIssue
import app.lernet.ui.settings.SettingsIntent
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppExceptionsUiTest : ScreenFixture() {
    @Test fun settingsAppsThroughVpn() {
        val packages = Shadows.shadowOf(rule.activity.packageManager)
        val browser = "org.example.browser"
        val office = "org.example.office"
        listOf(browser to "Браузер", office to "Офисный клиент").forEach { (id, label) ->
            packages.installPackage(
                PackageInfo().apply {
                    packageName = id
                    applicationInfo = ApplicationInfo().apply {
                        packageName = id
                        nonLocalizedLabel = label
                    }
                }
            )
        }
        val bypass = mutableStateOf(setOf(office))
        show(Dest.Apps) { AppsThroughVpnScreen(bypass.value, { bypass.value = it }, {}) }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Офисный клиент").fetchSemanticsNodes().isNotEmpty() }
        shot("android-settings-vpn-apps")
        rule.onNodeWithTag("app_" + office).performClick()
        rule.runOnIdle { Assert.assertTrue(bypass.value.isEmpty()) }
    }

    @Test
    @Config(qualifiers = "w320dp-h670dp-mdpi")
    fun unavailableAppsCanBeRetriedAndHiddenExceptionsNeedAnExplicitReset() {
        val listed = "org.example.game"
        val absent = "org.example.editor"
        val bypass = mutableStateOf(setOf(listed, absent))
        val failed = mutableStateOf(false)
        val reads = AtomicInteger()
        show(Dest.Apps, 150) {
            val failure = if (failed.value) SettingIssue(SettingField.APPS, 1) else null
            AppsThroughVpnScreen(bypass.value, { bypass.value = it }, {}, failure) {
                if (reads.incrementAndGet() == 1) throw SecurityException("not available")
                listOf(
                    DeviceApp("Игра", listed, false),
                    DeviceApp("Архив", "org.example.tools", true)
                )
            }
        }
        fun reveal(tag: String) = rule.onNodeWithTag("apps_list").performScrollToNode(hasTestTag(tag))
        fun tap(tag: String) {
            reveal(tag)
            rule.onNodeWithTag(tag).assertIsDisplayed().performTouchInput { click(center) }
        }
        rule.waitUntil(10_000) { reads.get() != 0 }
        tap("apps_retry")
        rule.waitUntil(10_000) { reads.get() > 1 }
        reveal("app_$absent")
        rule.onNodeWithTag("app_$absent").assertIsOff().assertTextContains(rule.activity.getString(R.string.apps_missing))
        shot("android-settings-apps-absent")
        tap("apps_exceptions")
        reveal("apps_query")
        rule.onNodeWithTag("apps_query").performTextReplacement("editor")
        tap("apps_reset")
        rule.onNodeWithText(rule.activity.getString(R.string.apps_reset_detail, 2)).assertIsDisplayed()
        shot("android-settings-apps-reset", dialog = true)
        rule.onNodeWithTag("apps_reset_cancel").performClick()
        rule.runOnIdle { Assert.assertEquals(setOf(listed, absent), bypass.value) }
        tap("apps_reset")
        rule.onNodeWithTag("apps_reset_confirm").performClick()
        rule.runOnIdle { Assert.assertTrue(bypass.value.isEmpty()) }
        reveal("apps_query")
        rule.onNodeWithText(rule.activity.getString(R.string.search_profiles_empty)).assertExists()
        rule.onNodeWithTag("apps_query").performTextClearance()
        tap("apps_system")
        reveal("app_org.example.tools")
        rule.onNodeWithTag("app_org.example.tools").assertIsOn()
        rule.runOnIdle { failed.value = true }
        rule.onNodeWithText(rule.activity.getString(R.string.settings_save_failed)).assertIsDisplayed()
        shot("android-settings-apps-write-failed")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun aSecondTapOnTheSameApplicationDoesNotChangeTheNeighbour() {
        val bypass = mutableStateOf(emptySet<String>())
        val packages = listOf("org.example.archive", "org.example.browser", "org.example.mail")
        val labels = listOf("Архив", "Браузер", "Почта")
        val busy = mutableStateOf(false)
        show(Dest.Apps) {
            AppsThroughVpnScreen(bypass.value, {
                bypass.value = it
                busy.value = true
            }, {}, saving = busy.value) {
                packages.mapIndexed { i, id -> DeviceApp(labels[i], id, false) }
            }
        }
        fun rows() = packages.map { rule.onNodeWithTag("app_$it").assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        val last = "app_" + packages.last()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag(last).fetchSemanticsNodes().isNotEmpty() }
        val before = rows()
        shot("android-settings-apps-all")
        rule.onNodeWithTag(last).assertIsOn().performTouchInput { click(center) }
        rule.runOnIdle { check(bypass.value == setOf(packages.last())) }
        rule.onNodeWithText(rule.activity.getString(R.string.settings_saving_apps)).assertIsDisplayed()
        shot("android-settings-apps-saving")
        Assert.assertEquals(before, rows())
        rule.runOnIdle { busy.value = false }
        shot("android-settings-apps-exception")
        Assert.assertEquals(before, rows())
        rule.onNodeWithTag(last).assertIsOff().performTouchInput { click(center) }
        rule.runOnIdle { check(bypass.value.isEmpty()) }
        Assert.assertEquals(before, rows())
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun aFilteredCheckboxCanBeUndoneInPlaceEvenForAnAppMissingFromTheCatalogue() {
        val listed = "org.example.mail"
        val missing = "org.example.archived"
        val original = setOf(listed, missing)
        val bypass = mutableStateOf(original)
        show(Dest.Apps) {
            AppsThroughVpnScreen(bypass.value, { bypass.value = it }, {}) {
                listOf(DeviceApp("Почта", listed, false))
            }
        }
        val filter = rule.onNodeWithTag("apps_exceptions")
        fun item(id: String) = rule.onNodeWithTag("app_$id")
        fun bounds() = listOf(listed, missing).map { item(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Почта").fetchSemanticsNodes().isNotEmpty() }
        filter.performClick()
        val before = bounds()
        shot("android-settings-review-before")
        item(listed).assertIsOff().performTouchInput { click(center) }
        item(listed).assertIsOn()
        Assert.assertEquals(before, bounds())
        item(missing).assertIsOff().performTouchInput { click(center) }
        shot("android-settings-review-after")
        item(missing).assertIsOn()
        rule.runOnIdle { check(bypass.value.isEmpty()) }
        Assert.assertEquals(before, bounds())
        item(listed).performTouchInput { click(center) }
        rule.runOnIdle { check(bypass.value == setOf(listed)) }
        filter.performClick()
        item(missing).assertDoesNotExist()
    }

    @Test fun rapidAppTogglesOnlyChangeThePackagesShownAtEachTap() {
        val shown = setOf("org.mail", "org.game")
        val first = SettingsIntent.SetBypassApps(shown, shown - "org.mail")
        val second = SettingsIntent.SetBypassApps(shown, shown + "org.voice")
        val current = shown.toList() + "org.other"
        val kept = listOf("org.game", "org.other", "org.voice")
        Assert.assertEquals(kept, second.merge(first.merge(current)))
        Assert.assertEquals(kept, first.merge(second.merge(current)))
        val reset = SettingsIntent.SetBypassApps(shown, emptySet())
        Assert.assertEquals(listOf("org.other"), reset.merge(current))
    }
}
