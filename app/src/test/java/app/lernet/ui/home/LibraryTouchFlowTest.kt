package app.lernet.ui.home

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.ui.theme.LerNetTheme
import app.lernet.ui.nav.DismissInputOnDrawerOpen
import java.io.File
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w320dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryTouchFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val dir = File("build/reports/ui/cassette-touch").apply { mkdirs() }
    private val receipts = mutableListOf<String>()
    private lateinit var drawer: DrawerState
    private var choices = 0
    private val selections = mutableListOf<String>()

    private fun render(expert: Boolean = false, choosing: Boolean = !expert, activeFolder: String? = null) {
        fun profile(id: String, title: String) = Profile(id, title, 0, 0, ProfileSource.VLESS, "main", emptyList(), null, null)
        val profiles = listOf(profile("a", "Основной"), profile("b", "Резерв"))
        val groups = listOf(Group("office", "Работа", listOf("a")))
        ui.mainClock.autoAdvance = false
        ui.setContent { LerNetTheme {
            drawer = rememberDrawerState(DrawerValue.Closed)
            DismissInputOnDrawerOpen(drawer)
            val scope = rememberCoroutineScope()
            val close = { scope.launch { drawer.close() }; Unit }
            val actions = DrawerActions(
                onSelect = { selections += "profile/$it"; close() }, onImport = {}, onImportIntoGroup = {},
                onImportArchive = {}, onExportAll = {}, onExportGroup = {}, onCreateGroup = {}, onGroupRoutes = {},
                onRoutes = {}, onConfig = { selections += "editor/$it"; close() }, onDelete = {}, onDuplicate = {},
                onRename = { _, _ -> }, onProbe = {}, onMoveProfile = { _, _, _ -> }, onRenameGroup = { _, _ -> },
                onDeleteGroup = {}, onSetAutoFailover = { _, _ -> }, onMoveGroup = { _, _ -> },
                onReorderUngrouped = { _, _ -> }, managementOnly = expert,
                onSelectFolder = { selections += "folder/$it"; close() },
            )
            ModalNavigationDrawer(drawerState = drawer, drawerContent = {
                ConfigDrawer(profiles, groups, "a", mapOf("a" to ProfileProbe(reachable = false)), actions,
                    activeFolderId = activeFolder, visible = drawer.targetValue == DrawerValue.Open, onClose = close, choosingSource = choosing)
            }) {
                ProfileLine("Основной", groups.first(), false, { choices++; scope.launch { drawer.open() } }, latencyMs = 24)
            }
        } }
        settle()
    }

    private fun settle() { ui.mainClock.advanceTimeBy(600); ui.waitForIdle() }

    private fun tap(id: String, x: Float = .5f, y: Float = .5f) {
        val rect = ui.onNodeWithTag(id, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val point = Offset(rect.left + rect.width * x, rect.top + rect.height * y)
        ui.onRoot().performTouchInput { click(point) }
        settle()
        receipts += "$id tap=${point.x},${point.y} drawer=${drawer.isOpen}"
    }

    private fun input(expected: Boolean) {
        val focused = ui.onAllNodes(hasSetTextAction() and isFocused(), useUnmergedTree = true).fetchSemanticsNodes().size
        val ime = shadowOf(ui.activity.getSystemService(InputMethodManager::class.java)).isSoftInputVisible
        receipts += "editFocused=$focused imeVisible=$ime"
        assertEquals("focused editable", if (expected) 1 else 0, focused)
        assertEquals("Android input-method visibility", expected, ime)
        if (!expected) ui.onNodeWithTag("library_search").assertDoesNotExist()
    }

    private fun back() {
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    private fun capture(name: String) = ui.runOnIdle {
        val view = ui.activity.window.decorView
        val pixels = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(pixels))
        dir.resolve("$name.png").outputStream().use { pixels.compress(Bitmap.CompressFormat.PNG, 100, it) }
        pixels.recycle()
    }

    @Test fun everyCassetteSurfaceOpensOneUnfocusedShelfAndBackClosesIt() {
        render()
        capture("cassette-320")
        for ((target, x, y) in listOf(Triple("rim", .03f, .05f), Triple("label", .4f, .42f),
            Triple("reel", .76f, .37f), Triple("meter", .5f, .91f))) {
            val old = choices
            receipts += target
            tap("home_profile_line", x, y)
            assertEquals(old + 1, choices)
            assertTrue(drawer.isOpen)
            input(false)
            ui.onNodeWithTag("library_picker_close").assertIsDisplayed()
            val ungrouped = ui.activity.getString(app.lernet.R.string.drawer_ungrouped)
            ui.onNodeWithText(ungrouped).assertIsDisplayed()
            ui.onNode(hasText(ungrouped) and hasClickAction()).assertDoesNotExist()
            ui.onNodeWithContentDescription("Проверить все конфиги").assertDoesNotExist()
            ui.onNodeWithContentDescription(ui.activity.getString(app.lernet.R.string.more)).assertDoesNotExist()
            if (target == "label") capture("library-320")
            back()
            assertTrue(drawer.isClosed)
            input(false)
        }
        assertTrue(selections.isEmpty())
        dir.resolve("cassette-taps.txt").writeText(receipts.joinToString("\n"))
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
        row.onChildren().filterToOne(hasContentDescription(ui.activity.getString(app.lernet.R.string.more)))
            .performTouchInput { click(center) }
        settle()
        assertFalse(shadowOf(ui.activity.getSystemService(InputMethodManager::class.java)).isSoftInputVisible)
        assertEquals(0, ui.onAllNodes(hasSetTextAction() and isFocused(), useUnmergedTree = true).fetchSemanticsNodes().size)
        ui.onNodeWithText(ui.activity.getString(app.lernet.R.string.rename)).assertIsDisplayed()
        assertTrue(selections.isEmpty())
    }

    @Test fun managementUsesTheActualProbeAndDistinguishesMountedFolderFromMember() {
        render(choosing = false, activeFolder = "office")
        tap("home_profile_line")
        tap("library_expand_office")
        val overflow = hasContentDescription(ui.activity.getString(app.lernet.R.string.more)) and
            hasAnyAncestor(hasTestTag("library_profile_a"))
        ui.onNode(overflow).performTouchInput { click(center) }
        settle()
        ui.onNode(hasText("Сервер не отвечает") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        ui.onNodeWithText("Выбрать для VPN").assertIsDisplayed()
        ui.onNodeWithText("Нет измерения").assertDoesNotExist()
    }

    @Test fun directlyMountedProfileHasNoRepeatMountCommand() {
        render(choosing = false)
        tap("home_profile_line")
        tap("library_expand_office")
        ui.onNode(hasContentDescription(ui.activity.getString(app.lernet.R.string.more)) and
            hasAnyAncestor(hasTestTag("library_profile_a"))).performTouchInput { click(center) }
        settle()
        ui.onNode(hasText("Сервер не отвечает") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        ui.onNodeWithText("Выбрать для VPN").assertDoesNotExist()
        ui.onNodeWithText("Закрыть").assertIsDisplayed()
    }
}
