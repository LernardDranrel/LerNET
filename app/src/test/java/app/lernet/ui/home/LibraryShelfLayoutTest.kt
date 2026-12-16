package app.lernet.ui.home

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import app.lernet.R
import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.review.recordFrame
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.theme.LerNetTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test
    @Config(qualifiers = "w320dp-h700dp-mdpi")
    fun largePrintOnNarrowPhoneKeepsTheQueryAfterRecreation() = verifyShelf(1.5f)

    @Test fun expertShelfCanCreateAndImportWithoutMountingAProfile() {
        val called = mutableListOf<String>()
        val base = idleDrawerActions.copy(
            files = idleDrawerActions.files.copy(onImport = { called += "import" }),
            profiles = idleDrawerActions.profiles.copy(onConfig = { called += "inspect-$it" }),
            folders = idleDrawerActions.folders.copy(onCreateGroup = { called += it }),
            managementOnly = true,
        )
        val p = Profile(
            id = "a", name = "Кассета", createdAtEpochMs = 0, updatedAtEpochMs = 0,
            source = ProfileSource.VLESS, selectedOutboundId = "main", outbounds = emptyList(),
            subscriptionUrl = null, lastRefreshEpochMs = null
        )
        ui.mainClock.autoAdvance = false
        ui.setContent {
            LerNetTheme {
                ConfigDrawer(
                    DrawerCatalog(listOf(p), groups = emptyList(), activeProfileId = null, probes = emptyMap()),
                    base,
                )
            }
        }
        fun settle() = ui.mainClock.advanceTimeBy(400)
        settle()
        fun label(id: Int) = ui.activity.getString(id)
        fun openMenu() {
            ui.onNodeWithContentDescription(label(R.string.drawer_create)).performClick()
            settle()
        }
        openMenu()
        ui.onNodeWithText(label(R.string.drawer_new_profile)).performClick()
        settle()
        openMenu()
        ui.onNodeWithText(label(R.string.drawer_new_folder)).performClick()
        settle()
        ui.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement("Студия")
        settle()
        ui.onNodeWithText(label(R.string.create_group)).performClick()
        settle()
        ui.onNodeWithText("Кассета").performClick()
        ui.runOnIdle { assertEquals(listOf("import", "Студия", "inspect-a"), called) }
    }

    @Test fun folderFaceSelectsAndLeadingArrowOnlyExpands() {
        ui.mainClock.autoAdvance = false
        val selected = mutableListOf<String>()
        val actions = idleDrawerActions.copy(folders = idleDrawerActions.folders.copy(onSelectFolder = { selected += it }))
        val profile = Profile(
            id = "de", name = "Germany", createdAtEpochMs = 0, updatedAtEpochMs = 0,
            source = ProfileSource.VLESS, selectedOutboundId = "main", outbounds = emptyList(),
            subscriptionUrl = null, lastRefreshEpochMs = null
        )
        ui.setContent {
            LerNetTheme {
                ConfigDrawer(
                    DrawerCatalog(
                        listOf(profile),
                        groups = listOf(
                            Group(
                                "work", "Работа",
                                listOf("de")
                            )
                        ),
                        activeProfileId = null,
                        probes = emptyMap(),
                    ),
                    actions,
                )
            }
        }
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

    @Test fun restoredSearchClearTakesOnePhysicalTapAndDoesNotRefocusTheEditor() {
        val actions = mutableListOf<String>()
        val restoration = StateRestorationTester(ui)
        ui.mainClock.autoAdvance = false
        restoration.setContent {
            val text = rememberSaveable { mutableStateOf("") }
            LerNetTheme {
                InstrumentSearch(text.value, {
                    text.value = it
                    actions.add(it)
                }, "Поиск")
            }
        }
        ui.mainClock.advanceTimeBy(600)
        ui.onNode(hasSetTextAction()).performTextReplacement("Nether")
        ui.mainClock.advanceTimeBy(300)
        // Restoring disposes and then recreates the composition in separate idle turns.
        // Keeping the animation clock paused here would coalesce those two operations.
        ui.mainClock.autoAdvance = true
        restoration.emulateSavedInstanceStateRestore()
        ui.waitForIdle()
        ui.mainClock.advanceTimeBy(400)
        val field = ui.onNode(hasSetTextAction()).assertTextContains("Nether")
        val key = ui.onNodeWithContentDescription("Очистить поиск").assertIsDisplayed()
        field.assertIsNotFocused()
        key.performTouchInput { click(center) }
        ui.mainClock.advanceTimeBy(300)
        ui.waitForIdle()
        assertEquals(listOf("Nether", ""), actions)
        field.assertIsNotFocused()
        key.assertDoesNotExist()
        ui.onNodeWithText("Nether").assertDoesNotExist()
    }

    private fun capture(name: String) = ui.runOnIdle {
        val window = ui.activity.window.decorView
        val image = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
        try {
            window.draw(Canvas(image))
            val path = File("build/reports/ui/search-restore").apply { mkdirs() }
            recordFrame(name, window)
            path.resolve("$name.png").outputStream().use {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            image.recycle()
        }
    }

    private fun verifyShelf(scale: Float) {
        fun profile(id: String, name: String) = Profile(
            id = id, name = name, createdAtEpochMs = 0, updatedAtEpochMs = 0,
            source = ProfileSource.VLESS,
            selectedOutboundId = "main", outbounds = emptyList(), subscriptionUrl = null, lastRefreshEpochMs = null
        )
        val configs = listOf(profile("de", "Germany"), profile("nl", "Netherlands"), profile("local", "Личный профиль"))
        val actions = idleDrawerActions
        ui.mainClock.autoAdvance = false
        val restoration = StateRestorationTester(ui)
        restoration.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                LerNetTheme {
                    Box(Modifier.fillMaxSize().instrumentDesk()) {
                        ConfigDrawer(
                            DrawerCatalog(
                                configs,
                                groups = emptyList(),
                                activeProfileId = "de",
                                probes = mapOf("de" to ProfileProbe(tcpMs = 48, reachable = true)),
                            ),
                            actions,
                        )
                    }
                }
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
        // Restoring disposes and then recreates the composition in separate idle turns.
        // Keeping the animation clock paused here would coalesce those two operations.
        ui.mainClock.autoAdvance = true
        restoration.emulateSavedInstanceStateRestore()
        ui.waitForIdle()
        ui.mainClock.advanceTimeBy(400)
        ui.onNodeWithText("Netherlands").assertIsDisplayed()
        ui.onNodeWithText("Germany").assertDoesNotExist()
        val label = (scale * 100).toInt()
        capture("android-shelf-restored-$label")
        val clear = ui.onNodeWithContentDescription("Очистить поиск").assertIsDisplayed()
        if (scale > 1f) {
            clear.performSemanticsAction(SemanticsActions.OnClick)
        } else {
            clear.performClick()
        }
        ui.mainClock.advanceTimeBy(300)
        capture("android-shelf-reset-$label")
        ui.onNodeWithContentDescription("Очистить поиск").assertDoesNotExist()
        ui.onNodeWithText("Nether").assertDoesNotExist()
        ui.onNodeWithTag("library_found").assertDoesNotExist()
        ui.onNodeWithText("Germany").assertIsDisplayed()
        ui.onNodeWithText("Netherlands").assertIsDisplayed()
        ui.onNodeWithText("Личный профиль").assertIsDisplayed()
    }
}
