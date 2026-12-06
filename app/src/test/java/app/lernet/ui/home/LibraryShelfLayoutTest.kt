package app.lernet.ui.home

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.ui.theme.LerNetTheme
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
class LibraryShelfLayoutTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun smallLibraryIsSearchableAndKeepsItsGutters() = verifyShelf(1f)

    @Test @Config(qualifiers = "w320dp-h700dp-mdpi")
    fun largePrintOnNarrowPhoneKeepsTheQueryAfterRecreation() = verifyShelf(1.5f)

    @Test fun expertShelfCanCreateAndImportWithoutMountingAProfile() {
        val called = mutableListOf<String>()
        val base = DrawerActions({}, { called += "import" }, {}, {}, {}, {}, { called += it }, {}, {},
            { called += "inspect-$it" }, {}, {}, { _, _ -> }, {}, { _, _, _ -> }, { _, _ -> }, {},
            { _, _ -> }, { _, _ -> }, { _, _ -> }, managementOnly = true)
        val p = Profile(id = "a", name = "Кассета", createdAtEpochMs = 0, updatedAtEpochMs = 0,
            source = ProfileSource.VLESS, selectedOutboundId = "main", outbounds = emptyList(),
            subscriptionUrl = null, lastRefreshEpochMs = null)
        ui.mainClock.autoAdvance = false
        ui.setContent { LerNetTheme { ConfigDrawer(listOf(p), emptyList(), null, emptyMap(), base) } }
        fun settle() = ui.mainClock.advanceTimeBy(400)
        settle()
        fun label(id: Int) = ui.activity.getString(id)
        fun openMenu() { ui.onNodeWithContentDescription(label(app.lernet.R.string.drawer_create)).performClick(); settle() }
        openMenu()
        ui.onNodeWithText(label(app.lernet.R.string.drawer_new_profile)).performClick()
        settle()
        openMenu()
        ui.onNodeWithText(label(app.lernet.R.string.drawer_new_folder)).performClick()
        settle()
        ui.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement("Студия")
        settle()
        ui.onNodeWithText(label(app.lernet.R.string.create_group)).performClick()
        settle()
        ui.onNodeWithText("Кассета").performClick()
        ui.runOnIdle { assertEquals(listOf("import","Студия","inspect-a"), called) }
    }

    @Test fun folderFaceSelectsAndLeadingArrowOnlyExpands() {
        ui.mainClock.autoAdvance = false
        val selected = mutableListOf<String>()
        val actions = DrawerActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, { _, _ -> }, {},
            { _, _, _ -> }, { _, _ -> }, {}, { _, _ -> }, { _, _ -> }, { _, _ -> }, onSelectFolder = { selected += it })
        val profile = Profile(id = "de", name = "Germany", createdAtEpochMs = 0, updatedAtEpochMs = 0,
            source = ProfileSource.VLESS, selectedOutboundId = "main", outbounds = emptyList(),
            subscriptionUrl = null, lastRefreshEpochMs = null)
        ui.setContent { LerNetTheme { ConfigDrawer(listOf(profile), listOf(app.lernet.config.model.Group("work", "Работа",
            listOf("de"))), null, emptyMap(), actions) } }
        ui.mainClock.advanceTimeBy(500)
        ui.onNodeWithTag("library_folder_work").performClick()
        ui.mainClock.advanceTimeBy(350)
        ui.runOnIdle { assertEquals(listOf("work"), selected) }
        val initiallyOpen = ui.onAllNodesWithText("Germany").fetchSemanticsNodes().isNotEmpty()
        val arrow = ui.onNodeWithTag("library_expand_work", useUnmergedTree = true)
        arrow.performClick()
        ui.mainClock.advanceTimeBy(400)
        if (initiallyOpen) ui.onNodeWithText("Germany").assertDoesNotExist() else ui.onNodeWithText("Germany").assertIsDisplayed()
        arrow.performClick()
        ui.mainClock.advanceTimeBy(400)
        ui.runOnIdle { assertEquals(listOf("work"), selected) }
    }

    private fun verifyShelf(scale: Float) {
        fun profile(id: String, name: String) = Profile(id = id, name = name, createdAtEpochMs = 0, updatedAtEpochMs = 0,
            source = ProfileSource.VLESS, selectedOutboundId = "main", outbounds = emptyList(), subscriptionUrl = null, lastRefreshEpochMs = null)
        val configs = listOf(profile("de", "Germany"), profile("nl", "Netherlands"), profile("local", "Личный профиль"))
        val actions = DrawerActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, { _, _ -> }, {},
            { _, _, _ -> }, { _, _ -> }, {}, { _, _ -> }, { _, _ -> }, { _, _ -> })
        ui.mainClock.autoAdvance = false
        val restoration = StateRestorationTester(ui)
        restoration.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                LerNetTheme { ConfigDrawer(configs, emptyList(), "de", mapOf("de" to ProfileProbe(tcpMs = 48, reachable = true)), actions) }
            }
        }
        ui.mainClock.advanceTimeBy(600)
        val plainTitle = ui.onNodeWithText("Личный профиль", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        for ((name, code) in listOf("Germany" to "DE", "Netherlands" to "NL")) {
            val title = ui.onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val flag = ui.onNodeWithTag("flag_$code", useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertEquals("country does not indent the name", plainTitle.left, title.left, 1f)
            assertEquals("flag belongs to the text column", title.left, flag.left, 1f)
            assertTrue("flag sits below the name", flag.top >= title.bottom - 1f)
            assertEquals("4:3 flag", flag.width * 3f, flag.height * 4f, 3f)
        }
        val drawer = ui.onNodeWithTag("library_drawer").fetchSemanticsNode().boundsInRoot
        ui.onNodeWithTag("library_search").assertDoesNotExist()
        ui.onNodeWithTag("library_search_toggle").performTouchInput { click(center) }
        ui.mainClock.advanceTimeBy(300)
        val input = ui.onNodeWithTag("library_search")
        val field = input.fetchSemanticsNode().boundsInRoot
        assertTrue(field.left - drawer.left >= 10f && drawer.right - field.right >= 10f)
        assertTrue(field.height >= 44f)
        input.performTextReplacement("Nether")
        ui.mainClock.advanceTimeBy(300)
        ui.onNodeWithText("Germany").assertDoesNotExist()
        restoration.emulateSavedInstanceStateRestore()
        ui.mainClock.advanceTimeBy(400)
        ui.onNodeWithText("Netherlands").assertIsDisplayed()
        ui.onNodeWithText("Germany").assertDoesNotExist()
        ui.onNodeWithContentDescription("Очистить поиск").performClick()
        ui.mainClock.advanceTimeBy(300)
        ui.onNodeWithText("Germany").assertIsDisplayed()
    }
}
