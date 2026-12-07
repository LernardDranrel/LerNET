package app.lernet.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import app.lernet.LerNetApp
import app.lernet.MainActivity
import app.lernet.R
import app.lernet.config.transfer.*
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = LerNetApp::class, qualifiers = "w320dp-h700dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryMainNavigationTest {
    private val ui = createAndroidComposeRule<MainActivity>()
    @get:Rule val appRule: TestRule = RuleChain.outerRule(object : TestWatcher() {
        override fun starting(description: Description) {
            val context = ApplicationProvider.getApplicationContext<Context>()
            context.getSharedPreferences("client-updates", Context.MODE_PRIVATE).edit().putBoolean("automatic", false).commit()
        }
    }).around(ui)
    private val dir = File("build/reports/ui/cassette-touch").apply { mkdirs() }

    private fun capture(name: String) = ui.runOnIdle {
        val view = ui.activity.window.decorView
        val pixels = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(pixels))
        dir.resolve("$name.png").outputStream().use { pixels.compress(Bitmap.CompressFormat.PNG, 100, it) }
        pixels.recycle()
    }

    private fun waitFor(condition: () -> Boolean) = ui.waitUntil(15_000) {
        shadowOf(android.os.Looper.getMainLooper()).idle()
        ui.mainClock.advanceTimeBy(80)
        condition()
    }

    private fun settle() { ui.mainClock.advanceTimeBy(800); ui.waitForIdle() }

    private fun SemanticsNodeInteraction.tap() {
        performTouchInput { click(center) }
        settle()
    }

    private fun inputClosed() {
        ui.onNodeWithTag("library_search").assertDoesNotExist()
        assertTrue(ui.onAllNodes(hasSetTextAction() and isFocused(), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertFalse(shadowOf(ui.activity.getSystemService(InputMethodManager::class.java)).isSoftInputVisible)
    }

    private fun back() {
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    @Test fun changingProfilePersistsFromCassetteAndBothWorkspacesKeepTheirOwnNavigation() {
        ui.mainClock.autoAdvance = false
        val home = ui.runOnIdle { ViewModelProvider(ui.activity)[HomeViewModel::class.java] }
        fun profile(id: String, name: String) = TransferProfile(id, name, "JSON_PASTE", listOf(TransferOutbound("o$id",
            "proxy", "socks", """{"type":"socks","tag":"proxy","server":"127.0.0.1","server_port":1}""")), "o$id")
        val file = Uri.parse("content://fixture/isolated-cassettes")
        val groups = (1..36).map { TransferGroup("folder$it", "Архив %02d".format(it), emptyList()) } +
            TransferGroup("studio", "Студия", listOf("a", "b"))
        val archive = TransferCodec.encode(TransferBundle(scope = "all", groups = groups,
            profiles = listOf(profile("a", "Основной"), profile("b", "Резерв")), rules = emptyList(), selectedProfileId = "a"))
        shadowOf(ui.activity.contentResolver).registerInputStream(file, archive.byteInputStream())
        ui.runOnIdle { home.importTransfer(file) }
        waitFor {
            val imported = home.state.value
            imported.activeProfile?.name == "Основной" && imported.profiles.size == 2 &&
                imported.groups.size == groups.size && imported.groups.any { it.name == "Студия" && it.profileIds.size == 2 }
        }
        val studio = home.state.value.groups.single { it.name == "Студия" }.id
        assertTrue("fixture puts the mounted cassette well below the first viewport",
            home.state.value.groups.indexOfFirst { it.id == studio } > 24)
        val reserve = home.state.value.profiles.single { it.name == "Резерв" }.id
        ui.onNodeWithTag("home_profile_details", true).performScrollTo()
        settle()
        ui.onNodeWithTag("home_profile_details", true).tap()
        ui.onNodeWithTag("cassette_inspection").assertIsDisplayed()
        ui.onNodeWithText("Редактор конфига").assertIsDisplayed()
        ui.onNodeWithText("Плата маршрутов").assertIsDisplayed()
        ui.onNodeWithTag("library_picker_close").assertDoesNotExist()
        ui.onNodeWithText("Сменить кассету").tap()
        ui.onNodeWithTag("cassette_inspection").assertDoesNotExist()
        ui.onNodeWithTag("library_picker_close").assertIsDisplayed()
        back()
        ui.onNodeWithTag("home_profile_change", true).performScrollTo()
        settle()
        ui.onNodeWithTag("home_profile_change", true).tap()
        ui.onNodeWithTag("library_picker_close").assertIsDisplayed()
        ui.onNodeWithTag("library_search_toggle").assertIsDisplayed()
        ui.onNodeWithTag("library_folder_" + studio).assertIsDisplayed()
        ui.onNodeWithTag("library_profile_" + reserve).assertIsDisplayed()
        capture("main-picker-far-folder-320")
        ui.onNodeWithTag("library_expand_" + studio, true).tap()
        ui.onNodeWithTag("library_profile_" + reserve).assertDoesNotExist()
        ui.onNodeWithTag("library_expand_" + studio, true).tap()
        inputClosed()
        ui.onNodeWithTag("library_profile_" + reserve).assertIsDisplayed()
        capture("main-reopened-folder-320")
        ui.onNodeWithTag("library_profile_" + reserve).tap()
        waitFor { home.state.value.activeProfile?.id == reserve }
        waitFor { ui.onAllNodes(hasText("Резерв") and hasAnyAncestor(hasTestTag("home_profile_line")),
            useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        ui.mainClock.advanceTimeBy(6000)
        settle()
        inputClosed()
        ui.onNodeWithTag("home_diag").assertDoesNotExist()
        ui.onNodeWithTag("vpn_section_diag").assertIsDisplayed()
        capture("main-vpn-320")
        val openInspector = ui.onNode(hasTestTag("session_inspector") and hasClickAction())
        openInspector.tap()
        ui.onNodeWithTag("inspector_journal").assertIsDisplayed()
        inputClosed()
        capture("main-inspector-320")
        back()
        ui.onRoot().performTouchInput { swipeLeft(startX = width - 6f, endX = width * .4f) }
        settle()
        ui.onNodeWithTag("inspector_journal").assertIsDisplayed()
        back()

        ui.onNodeWithTag("home_settings").tap()
        ui.onNodeWithText("Настройки").assertIsDisplayed()
        ui.onNodeWithContentDescription(ui.activity.getString(R.string.cd_configs)).tap()
        ui.onNodeWithTag("library_picker_close").assertDoesNotExist()
        ui.onNodeWithTag("library_profile_" + reserve).assertDoesNotExist()
        inputClosed()
        ui.onNodeWithTag("library_search_toggle").tap()
        ui.onNodeWithTag("library_search").assertIsFocused()
        back()
        inputClosed()
        ui.onNodeWithTag("library_search_toggle").assertIsDisplayed()
        back()
        ui.onNodeWithText("Настройки").assertIsDisplayed()
        capture("main-settings-320")

        ui.onNodeWithTag("vpn_section_routes").tap()
        waitFor { ui.onAllNodesWithTag("branch-list-open").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("expert-branch-map").assertIsDisplayed()
        ui.onNodeWithTag("branch-list-open").assertIsDisplayed().tap()
        ui.onNodeWithTag("branch-map-open").assertIsDisplayed().tap()
        ui.onNodeWithTag("expert-branch-map").assertIsDisplayed()
        capture("main-routes-320")
        ui.onNodeWithTag("vpn_section_diag").tap()
        ui.onNodeWithTag("vpn_section_diag").assertIsSelected()
        ui.onNodeWithTag("diagnostics_network").tap()
        waitFor { ui.onAllNodesWithTag("report-actions").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("report-index").assertIsDisplayed()
        capture("main-network-320")

        ui.onNodeWithText(ui.activity.getString(R.string.expert_tab_expert)).performTouchInput { click(center) }
        waitFor { ui.onAllNodesWithTag("expert_tab_overview").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("expert_splash").assertDoesNotExist()
        val journal = ui.onNodeWithTag("expert_tab_journal")
        val area = ui.onNodeWithTag("expert_bottom_menu").fetchSemanticsNode().boundsInRoot
        listOf("overview", "schema", "journal").forEach {
            val key = ui.onNodeWithTag("expert_tab_" + it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue("whole $it cap within the phone", key.width >= 42f && key.left >= area.left && key.right <= area.right)
        }
        journal.assertIsDisplayed().tap()
        ui.onNodeWithTag("expert_tab_journal").assertIsSelected()
        ui.onNodeWithTag("expert_more").assertIsDisplayed()
        capture("main-expert-events-320")
        val toVpn = hasText(ui.activity.getString(R.string.expert_tab_vpn)) and hasAnyAncestor(hasTestTag("expert_mode_switch"))
        ui.onNode(toVpn).tap()
        ui.onNodeWithText(ui.activity.getString(R.string.expert_tab_expert)).performTouchInput { click(center) }
        waitFor { ui.onAllNodesWithTag("expert_tab_schema").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("expert_splash").assertDoesNotExist()
        ui.onNodeWithTag("expert_tab_schema").tap()
        ui.onNodeWithTag("expert_tab_schema").assertIsSelected()
    }
}
