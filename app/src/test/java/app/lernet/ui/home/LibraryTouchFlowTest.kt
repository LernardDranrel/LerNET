package app.lernet.ui.home

import android.app.Application
import android.view.inputmethod.InputMethodManager
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import app.lernet.R
import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.ui.controls.CassetteReading
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.nav.DismissInputOnDrawerOpen
import app.lernet.ui.theme.LerNetTheme
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w320dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryTouchFlowTest : LibraryTouchFixture() {
    private fun render(expert: Boolean = false, choosing: Boolean = !expert, activeFolder: String? = null) {
        fun profile(id: String, title: String) = Profile(id, title, 0, 0, ProfileSource.VLESS, "main", emptyList(), null, null)
        val profiles = listOf(profile("a", "Основной"), profile("b", "Резерв"))
        val groups = listOf(Group("office", "Работа", listOf("a")))
        ui.mainClock.autoAdvance = false
        ui.setContent {
            LerNetTheme {
                drawer = rememberDrawerState(DrawerValue.Closed)
                DismissInputOnDrawerOpen(drawer)
                val scope = rememberCoroutineScope()
                val close = {
                    scope.launch { drawer.close() }
                    Unit
                }
                val actions = idleDrawerActions.copy(
                    profiles = idleDrawerActions.profiles.copy(
                        onSelect = {
                            selections += "profile/$it"
                            close()
                        },
                        onConfig = {
                            selections += "editor/$it"
                            close()
                        },
                    ),
                    folders = idleDrawerActions.folders.copy(
                        onSelectFolder = {
                            selections += "folder/$it"
                            close()
                        },
                    ),
                    onProbe = { checked.add(it) },
                    managementOnly = expert,
                )
                ModalNavigationDrawer(modifier = Modifier.instrumentDesk(), drawerState = drawer, drawerContent = {
                    ConfigDrawer(
                        DrawerCatalog(
                            profiles,
                            groups = groups,
                            activeProfileId = if (expert) "b" else "a",
                            probes = mapOf("a" to ProfileProbe(reachable = false)),
                            activeFolderId = activeFolder,
                        ),
                        actions,
                        window = DrawerWindow(
                            visible = drawer.targetValue == DrawerValue.Open,
                            onClose = close,
                            choosingSource = choosing,
                        ),
                    )
                }) {
                    ProfileLine(
                        MountedProfile("Основной", group = groups.first(), empty = false),
                        {
                            choices++
                            scope.launch { drawer.open() }
                        },
                        reading = CassetteReading(latencyMs = 24),
                    )
                }
            }
        }
        settle()
    }

    @Test fun everyCassetteSurfaceOpensOneUnfocusedShelfAndBackClosesIt() {
        render()
        capture("cassette-320")
        for ((target, x, y) in listOf(
            Triple("rim", .03f, .05f), Triple("label", .4f, .42f),
            Triple("reel", .76f, .37f), Triple("meter", .5f, .91f)
        )) {
            val old = choices
            receipts += target
            tap("home_profile_line", x, y)
            assertEquals(old + 1, choices)
            assertTrue(drawer.isOpen)
            input(false)
            ui.onNodeWithTag("library_picker_close").assertIsDisplayed()
            val ungrouped = ui.activity.getString(R.string.drawer_ungrouped)
            ui.onNodeWithText(ungrouped).assertIsDisplayed()
            ui.onNode(hasText(ungrouped) and hasClickAction()).assertDoesNotExist()
            ui.onNodeWithContentDescription("Проверить все конфиги").assertDoesNotExist()
            ui.onNodeWithContentDescription(ui.activity.getString(R.string.more)).assertDoesNotExist()
            if (target == "label") capture("library-320")
            back()
            assertTrue(drawer.isClosed)
            input(false)
        }
        assertTrue(selections.isEmpty())
        dir.resolve("cassette-taps.txt").writeText(receipts.joinToString("\n"))
    }

    @Test fun onlyVisibleResultsAreCheckedAndFilterResetKeepsTheSearchField() {
        render(choosing = false)
        tap("home_profile_line")
        tap("library_search_toggle")
        tap("library_filter")
        ui.onNodeWithText("Без ответа").performClick()
        settle()
        ui.onNodeWithTag("library_profile_a").assertIsDisplayed().assertIsSelected()
        ui.onNodeWithTag("library_profile_b").assertDoesNotExist()
        ui.onNodeWithTag("library_found").assertTextEquals("Без ответа · 1")
        capture("library-filter-320")
        ui.onNodeWithContentDescription("Проверить найденные конфиги").performClick()
        assertEquals(listOf(listOf("a")), checked)
        ui.onNodeWithTag("library_filter_reset").performTouchInput { click() }
        settle()
        ui.onNodeWithTag("library_found").assertDoesNotExist()
        ui.onNodeWithTag("library_search").performTextReplacement("Резерв")
        settle()
        ui.onNodeWithContentDescription("Проверить найденные конфиги").performClick()
        assertEquals(listOf("b"), checked.last())
        assertTrue(selections.isEmpty())
    }

    @Test fun listSearchSelectionBackAndSwipeReleaseTheKeyboard() {
        render()
        tap("home_profile_line")
        tap("library_search_toggle")
        input(true)
        ui.onNodeWithTag("library_search").performTextReplacement("Резерв")
        settle()
        tap("library_profile_b", .4f)
        assertEquals(listOf("profile/b"), selections)
        assertTrue(drawer.isClosed)
        input(false)

        tap("home_profile_line")
        tap("library_search_toggle")
        input(true)
        back()
        assertTrue(drawer.isOpen)
        input(false)
        tap("library_folder_office", .45f)
        assertEquals(listOf("profile/b", "folder/office"), selections)
        assertTrue(drawer.isClosed)

        tap("home_profile_line")
        tap("library_search_toggle")
        input(true)
        ui.onRoot().performTouchInput { swipeLeft(startX = width * .8f, endX = width * .1f) }
        settle()
        assertTrue(drawer.isClosed)
        input(false)
        tap("home_profile_line")
        input(false)
        dir.resolve("list-gestures.txt").writeText(receipts.joinToString("\n"))
    }

    @Test fun expertShelfOpensEditorOnTheFirstProfileTap() {
        render(expert = true)
        tap("home_profile_line")
        input(false)
        ui.onNodeWithTag("library_profile_b").assertIsNotSelected()
        tap("library_profile_b", .4f)
        assertEquals(listOf("editor/b"), selections)
        assertTrue(drawer.isClosed)
        input(false)
    }

    @Test fun searchKeyAndOverflowFreeTheKeyboardAndKeepTheMatchedObject() {
        render(choosing = false)
        tap("home_profile_line")
        tap("library_search_toggle")
        val search = ui.onNodeWithTag("library_search")
        search.performTextReplacement("Резерв")
        search.performImeAction()
        settle()
        assertFalse(shadowOf(ui.activity.getSystemService(InputMethodManager::class.java)).isSoftInputVisible)
        ui.onNodeWithTag("library_profile_b").assertIsDisplayed()
        ui.onNodeWithTag("library_folder_office").assertDoesNotExist()
        search.performTouchInput { click(center) }
        settle()
        input(true)
        val row = ui.onNodeWithTag("library_profile_b")
        row.onChildren().filterToOne(hasContentDescription(ui.activity.getString(R.string.more)))
            .performTouchInput { click(center) }
        settle()
        assertFalse(shadowOf(ui.activity.getSystemService(InputMethodManager::class.java)).isSoftInputVisible)
        assertEquals(0, ui.onAllNodes(hasSetTextAction() and isFocused(), useUnmergedTree = true).fetchSemanticsNodes().size)
        ui.onNodeWithText(ui.activity.getString(R.string.rename)).assertIsDisplayed()
        assertTrue(selections.isEmpty())
    }

    @Test fun managementUsesTheActualProbeAndDistinguishesMountedFolderFromMember() {
        render(choosing = false, activeFolder = "office")
        tap("home_profile_line")
        tap("library_expand_office")
        val overflow = hasContentDescription(ui.activity.getString(R.string.more)) and
            hasAnyAncestor(hasTestTag("library_profile_a"))
        ui.onNode(overflow).performTouchInput { click(center) }
        settle()
        ui.onNode(hasText("Сервер не отвечает") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        ui.onNodeWithText("На пульт").assertIsDisplayed()
        ui.onNodeWithText("Нет измерения").assertDoesNotExist()
    }

    @Test fun directlyMountedProfileHasNoRepeatMountCommand() {
        render(choosing = false)
        tap("home_profile_line")
        tap("library_expand_office")
        ui.onNode(
            hasContentDescription(ui.activity.getString(R.string.more)) and
                hasAnyAncestor(hasTestTag("library_profile_a"))
        ).performTouchInput { click(center) }
        settle()
        ui.onNode(hasText("Сервер не отвечает") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        ui.onNodeWithText("На пульт").assertDoesNotExist()
        ui.onNodeWithText("Закрыть").assertIsDisplayed()
    }
}
