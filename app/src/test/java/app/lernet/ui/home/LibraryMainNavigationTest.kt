package app.lernet.ui.home

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.ViewModelProvider
import app.lernet.LerNetApp
import app.lernet.R
import app.lernet.config.repo.ProfileRemoval
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.log.AppLogStore
import app.lernet.ui.importcfg.ArchiveStage
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = LerNetApp::class, qualifiers = "w320dp-h700dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryMainNavigationTest : MainActivityFixture() {
    @Test fun footerAndInspectorCannotBypassProtectionOfAnEditedCassette() {
        val home = savedFromFirstRun()
        val initial = home.state.value.profiles.single()
        ui.onNodeWithTag("home_profile_details", true).performScrollTo()
        settle()
        ui.onNodeWithTag("home_profile_details", true).assertIsDisplayed().tap()
        waitFor {
            ui.onAllNodesWithTag("cassette_inspection").fetchSemanticsNodes().any {
                it.boundsInRoot.width > 0 && it.boundsInRoot.height > 0
            }
        }
        settle()
        ui.onNodeWithText("Редактор конфига").assertIsDisplayed().tap()
        waitFor { hasTag("profile_name") }
        settle()
        ui.onNodeWithTag("profile_name").performTextReplacement("Мой черновик")
        waitFor { hasTag("profile_save") }
        settle()
        ui.onNodeWithTag("vpn_section_diag").tap()
        ui.onNodeWithText("Конфиг не сохранён").assertIsDisplayed()
        ui.onNodeWithTag("workspace_stay").tap()
        ui.onNodeWithTag("profile_name").assertTextContains("Мой черновик")

        ui.onNodeWithTag("workspace_library").tap()
        ui.onNodeWithTag("library_search_toggle").assertIsDisplayed()
        back()
        ui.onNodeWithTag("library_search_toggle").assertDoesNotExist()
        ui.onNodeWithText("Конфиг не сохранён").assertDoesNotExist()
        ui.onNodeWithTag("profile_name").assertTextContains("Мой черновик")

        ui.onNode(hasTestTag("session_inspector") and hasClickAction()).tap()
        ui.onNodeWithTag("inspector_journal").assertIsDisplayed().tap()
        ui.onNodeWithTag("workspace_discard").assertIsDisplayed().tap()
        ui.onNodeWithTag("vpn_section_diag").assertIsSelected()
        back()
        ui.onNodeWithTag("profile_name").assertDoesNotExist()
        ui.onNodeWithTag("vpn_section_home").assertIsSelected()
        assertEquals(initial, home.state.value.profiles.single())
    }

    @Test fun savingFromSettingsExplainsGapsEvenAfterTheJournalIsWritableAgain() {
        ui.mainClock.autoAdvance = false
        waitFor { hasTag("home_settings") }
        val app = ui.activity.application as LerNetApp
        val logs = requireNotNull(app.logStore.crashLastFile.parentFile).resolve("logs")
        val occupied = logs.resolve(AppLogStore.CRASH_NAME)
        val previous = logs.resolve("test-previous.txt")
        if (occupied.isFile) check(occupied.renameTo(previous))
        check(occupied.mkdirs()) { "Cannot prepare blocked crash file at $occupied" }
        val marker = occupied.resolve("busy")
        marker.writeText("test")
        try {
            app.logStore.writeCaughtFailure("journal test", IOException("token=PRIVATE-GAP"))
            assertTrue(app.logStore.incomplete.value)
        } finally {
            check(marker.delete())
            check(occupied.delete())
            if (previous.isFile) check(previous.renameTo(occupied))
        }
        settle()
        ui.onNodeWithTag("home_settings").tap()
        ui.onNodeWithTag("settings_open_logging").performScrollTo().tap()
        ui.onNodeWithText(app.getString(R.string.journal_incomplete)).assertIsDisplayed()
        capture("main-journal-incomplete-320")
        val export = ui.onNodeWithTag("settings_share_log")
        export.scrollForm()
        export.assertIsDisplayed().assertIsEnabled().tap()
        var pending: ShadowActivity.IntentForResult? = null
        waitFor {
            pending = shadowOf(ui.activity).nextStartedActivityForResult
            pending != null
        }
        val request = requireNotNull(pending)
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.intent.action)
        assertEquals("LerNET-journal.txt", request.intent.getStringExtra(Intent.EXTRA_TITLE))
        val output = Uri.parse("content://fixture/diagnostic-journal")
        val bytes = ByteArrayOutputStream()
        shadowOf(ui.activity.contentResolver).registerOutputStream(output, bytes)
        deliver(request.requestCode, output)
        waitFor { ShadowToast.getTextOfLatestToast() == app.getString(R.string.journal_saved_gaps) }
        assertTrue("В журнале возможны пропуски" in bytes.toString("UTF-8"))
        assertFalse("PRIVATE-GAP" in bytes.toString("UTF-8"))
    }

    @Test fun cancellingExpertStartAndExportKeepsTheLeverOffAndTheFooterReturnsToThePanel() {
        ui.mainClock.autoAdvance = false
        waitFor { hasTag("first_folder") }
        ui.onNodeWithText(ui.activity.getString(R.string.expert_tab_expert)).tap()
        waitFor { hasTag("expert_console") }
        settle()
        val lever = ui.onNodeWithContentDescription("Постоянный туннель", substring = true)
        lever.assertIsOff().performClick()
        waitFor { hasTag("expert_start_cancel") }
        settle()
        capture("main-expert-start-320", dialog = true)
        ui.onNodeWithTag("expert_start_cancel").assertIsDisplayed().tap()
        lever.assertIsOff()
        ui.onNodeWithTag("expert_more").tap()
        ui.onNodeWithTag("expert_menu_export").assertIsEnabled().performClick()
        settle()
        capture("main-expert-export-320", dialog = true)
        ui.onNodeWithTag("expert_export_cancel").assertIsDisplayed().tap()
        lever.assertIsOff()
        ui.onNodeWithTag("expert_settings").tap()
        ui.onNodeWithText("Настройки").assertIsDisplayed()
        ui.onNodeWithTag("expert_tab_overview").assertIsSelected()
        capture("main-expert-settings-320")
        ui.onNodeWithTag("expert_tab_journal").assertIsDisplayed().tap()
        ui.onNodeWithTag("expert_tab_journal").assertIsSelected()
        ui.onNodeWithText("Настройки").assertDoesNotExist()
        ui.onNodeWithTag("expert_tab_overview").tap()
        lever.assertIsOff()
    }

    @Test fun changingProfilePersistsFromCassetteAndBothWorkspacesKeepTheirOwnNavigation() {
        ui.mainClock.autoAdvance = false
        val home = ui.runOnIdle { ViewModelProvider(ui.activity)[HomeViewModel::class.java] }
        importDistantFolder(home)
        val studio = home.state.value.groups.single { it.name == "Студия" }.id
        assertTrue(
            "fixture puts the mounted cassette well below the first viewport",
            home.state.value.groups.indexOfFirst { it.id == studio } > 24
        )
        val reserve = home.state.value.profiles.single { it.name == "Резерв" }.id
        openPickerFromInspection()
        reopenFolder(studio, reserve)
        mountReserve(home, reserve)
        visitInspectorAndSettings(reserve)
        undoMoveAndDeletion(home, studio, reserve)
        openRoutesAndNetwork()
        restoreExpertNavigation()
    }

    private fun importDistantFolder(home: HomeViewModel) {
        fun profile(id: String, name: String) = TransferProfile(
            id, name, "JSON_PASTE",
            listOf(
                TransferOutbound(
                    "o$id",
                    "proxy", "socks", """{"type":"socks","tag":"proxy","server":"127.0.0.1","server_port":1}"""
                )
            ),
            "o$id"
        )
        val file = Uri.parse("content://fixture/isolated-cassettes")
        val groups = (1..36).map { TransferGroup("folder$it", "Архив %02d".format(it), emptyList()) } +
            TransferGroup("studio", "Студия", listOf("a", "b"))
        val archive = TransferCodec.encode(
            TransferBundle(
                scope = "all", groups = groups,
                profiles = listOf(profile("a", "Основной"), profile("b", "Резерв")), rules = emptyList(), selectedProfileId = "a"
            )
        )
        shadowOf(ui.activity.contentResolver).registerInputStream(file, archive.byteInputStream())
        ui.runOnIdle { home.archives.importTransfer(file) }
        waitFor { home.archives.stage.value is ArchiveStage.Reviewing }
        settle()
        assertTrue(home.state.value.profiles.isEmpty())
        val dismissed = requireNotNull(home.archives.stage.value) as ArchiveStage.Reviewing
        ui.onNodeWithTag("archive-back").tap()
        assertTrue(home.state.value.profiles.isEmpty())
        shadowOf(ui.activity.contentResolver).registerInputStream(file, archive.byteInputStream())
        ui.runOnIdle { home.archives.importTransfer(file) }
        waitFor { home.archives.stage.value is ArchiveStage.Reviewing }
        val next = requireNotNull(home.archives.stage.value)
        ui.runOnIdle {
            home.archives.dismissArchive(dismissed)
            home.archives.acceptArchive(dismissed, subscriptions = false, replace = false)
        }
        assertTrue(home.archives.stage.value === next)
        settle()
        ui.onNodeWithTag("archive-accept").tap()
        waitFor {
            val imported = home.state.value
            home.archives.stage.value == null &&
                imported.activeProfile?.name == "Основной" &&
                imported.profiles.size == 2 &&
                imported.groups.size == groups.size &&
                imported.groups.any { it.name == "Студия" && it.profileIds.size == 2 }
        }
        // Room can publish the selected row while the archive is still committing.
        // The modal saving surface must be gone before the first physical press.
        settle()
        ui.onNodeWithText(ui.activity.getString(R.string.archive_saving)).assertDoesNotExist()
    }

    private fun openPickerFromInspection() {
        ui.onNodeWithTag("home_profile_details", true).performScrollTo()
        settle()
        ui.onNodeWithTag("library_drawer").assertDoesNotExist()
        ui.onNodeWithTag("inspector_journal").assertDoesNotExist()
        capture("main-imported-320")
        ui.onNodeWithTag("home_profile_details", true).assertIsDisplayed().tap()
        waitFor {
            ui.onAllNodesWithTag("cassette_inspection").fetchSemanticsNodes().any {
                it.boundsInRoot.width > 0 && it.boundsInRoot.height > 0
            }
        }
        ui.onNodeWithTag("cassette_inspection").assertIsDisplayed()
        ui.onNodeWithText("Редактор конфига").assertIsDisplayed()
        ui.onNodeWithText("Плата маршрутов").assertIsDisplayed()
        ui.onNodeWithTag("library_picker_close").assertDoesNotExist()
        ui.onNodeWithText("Сменить кассету").tap()
        ui.onNodeWithTag("cassette_inspection").assertDoesNotExist()
        ui.onNodeWithTag("library_picker_close").assertIsDisplayed()
        back()
    }

    private fun reopenFolder(studio: String, reserve: String) {
        ui.onNodeWithTag("home_profile_change", true).performScrollTo()
        settle()
        ui.onNodeWithTag("home_profile_change", true).tap()
        ui.onNodeWithTag("library_picker_close").assertIsDisplayed()
        ui.onNodeWithTag("library_search_toggle").assertIsDisplayed()
        ui.onNodeWithTag("library_folder_" + studio).assertIsDisplayed()
        ui.onNodeWithTag("library_profile_" + reserve).assertIsDisplayed()
        capture("main-picker-far-folder-320")
        val reference = visibleInk(reserve, "Резерв")
        assertTrue("The mounted shelf must paint the label", reference > 40)
        repeat(3) { attempt ->
            ui.onNodeWithTag("library_expand_" + studio, true).tap()
            ui.onNodeWithTag("library_profile_" + reserve).assertDoesNotExist()
            ui.onNodeWithTag("library_expand_" + studio, true).tap()
            inputClosed()
            if (attempt == 0) capture("main-reopened-folder-320")
            ui.onNodeWithTag("library_profile_" + reserve).assertIsDisplayed()
            ui.onNodeWithTag("library_folder_" + studio).assertIsDisplayed()
            val ink = visibleInk(reserve, "Резерв")
            assertTrue("Reopened label $attempt only painted $ink of $reference light pixels", ink * 2 >= reference)
        }
    }

    private fun mountReserve(home: HomeViewModel, reserve: String) {
        ui.onNodeWithTag("library_profile_" + reserve).tap()
        waitFor { home.state.value.activeProfile?.id == reserve }
        waitFor {
            ui.onAllNodes(
                hasText("Резерв") and hasAnyAncestor(hasTestTag("home_profile_line")),
                useUnmergedTree = true
            ).fetchSemanticsNodes().isNotEmpty()
        }
        ui.mainClock.advanceTimeBy(6000)
        settle()
        inputClosed()
        ui.onNodeWithTag("home_diag").assertDoesNotExist()
        ui.onNodeWithTag("vpn_section_diag").assertIsDisplayed()
        ui.onNodeWithTag("library_drawer").assertDoesNotExist()
        capture("main-vpn-320")
    }

    private fun visitInspectorAndSettings(reserve: String) {
        val openInspector = ui.onNode(hasTestTag("session_inspector") and hasClickAction())
        openInspector.tap()
        ui.onNodeWithTag("inspector_journal").assertIsDisplayed()
        inputClosed()
        capture("main-inspector-320")
        ui.onNodeWithTag("inspector_close").assertIsDisplayed().tap()
        ui.onNodeWithTag("inspector_journal").assertDoesNotExist()
        ui.onRoot().performTouchInput { swipeLeft(startX = width - 38f, endX = width * .38f) }
        settle()
        ui.onNodeWithTag("inspector_journal").assertIsDisplayed()
        back()
        ui.onRoot().performTouchInput { swipeLeft(startX = width - 6f, endX = width * .4f) }
        settle()
        ui.onNodeWithTag("inspector_journal").assertIsDisplayed()
        back()

        ui.onNodeWithTag("inspector_journal").assertDoesNotExist()
        ui.onNodeWithTag("home_settings").tap()
        ui.onNodeWithText("Настройки").assertIsDisplayed()
        openInspector.tap()
        ui.onNodeWithTag("inspector_close").assertIsDisplayed()
        back()
        ui.onNodeWithTag("inspector_close").assertDoesNotExist()
        ui.onNodeWithText("Настройки").assertIsDisplayed()
        ui.onNodeWithContentDescription(ui.activity.getString(R.string.cd_configs)).tap()
        ui.onNodeWithTag("library_picker_close").assertDoesNotExist()
        ui.onNodeWithTag("library_profile_" + reserve).assertDoesNotExist()
        inputClosed()
        ui.onNodeWithTag("library_search_toggle").tap()
        ui.onNodeWithTag("library_search").assertIsFocused()
        back()
        inputClosed()
    }

    private fun undoMoveAndDeletion(home: HomeViewModel, studio: String, reserve: String) {
        val mainId = home.state.value.profiles.single { it.name == "Основной" }.id
        ui.runOnIdle { home.onIntent(HomeIntent.MoveProfile(mainId, null, 0)) }
        waitFor { home.edits.undoOffer.value != null && home.state.value.groups.none { mainId in it.profileIds } }
        val previous = requireNotNull(home.edits.undoOffer.value)
        settle()
        ui.onNodeWithTag("undo_delete").assertIsDisplayed()
        capture("main-undo-move-320")
        ui.onNodeWithTag("undo_delete").tap()
        waitFor { home.state.value.groups.single { it.id == studio }.profileIds == listOf(mainId, reserve) }
        ui.runOnIdle {
            val row = home.state.value.profiles.single { it.id == mainId }
            val reviewed = ProfileRemoval(row, studio, home.state.value.personalRules[mainId].orEmpty())
            home.onIntent(HomeIntent.DeleteProfile(reviewed))
        }
        waitFor { home.edits.undoOffer.value != null && home.state.value.profiles.none { it.id == mainId } }
        ui.runOnIdle { home.edits.undo(previous) }
        settle()
        ui.onNodeWithText("«Основной» удалён").assertIsDisplayed()
        capture("main-undo-delete-320")
        ui.onNodeWithTag("undo_delete").tap()
        waitFor { home.state.value.groups.single { it.id == studio }.profileIds == listOf(mainId, reserve) }
        assertTrue(home.state.value.activeProfile?.id == reserve)
        ui.onNodeWithTag("library_search_toggle").assertIsDisplayed()
        back()
        ui.onNodeWithText("Настройки").assertIsDisplayed()
        ui.onNodeWithTag("library_drawer").assertDoesNotExist()
        capture("main-settings-320")
    }

    private fun openRoutesAndNetwork() {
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
        val chapters = listOf("Выводы", "Путь", "Устройство", "История")
        // The chapters are already in place while the first asynchronous snapshot is collecting.
        waitFor {
            chapters.all {
                ui.onAllNodes(hasTestTag("report-chapter-$it") and isEnabled()).fetchSemanticsNodes().size == 1
            }
        }
        ui.onNodeWithTag("report-index").assertIsDisplayed()
        capture("main-network-320")
        for (chapter in chapters) {
            val lines = mutableListOf<TextLayoutResult>()
            ui.onNode(hasText(chapter) and hasAnyAncestor(hasTestTag("report-index")), useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(lines) }
            assertEquals(chapter, 1, lines.single().lineCount)
        }
    }

    private fun restoreExpertNavigation() {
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
