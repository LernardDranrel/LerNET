package app.lernet.ui.home

import android.net.Uri
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import app.lernet.LerNetApp
import app.lernet.R
import app.lernet.config.policy.PolicyWorkspaceCodec
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.ConnectionState
import app.lernet.ui.importcfg.ArchiveStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = LerNetApp::class, qualifiers = "w320dp-h700dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryExportNavigationTest : MainActivityFixture() {
    @Test fun anExpertWorkspaceWithNoRefreshLinksSurvivesRotationDuringThePicker() {
        val link = "https://provider.example/private-token"
        val home = libraryWithSubscription(link)
        val expert = (ui.activity.application as LerNetApp).expertCoordinator
        ui.onNodeWithText(ui.activity.getString(R.string.expert_tab_expert)).tap()
        waitFor { hasTag("expert_console") && expert.state.value.inventory?.groups?.singleOrNull()?.subscriptionUrl == link }
        settle()
        fun review() {
            ui.onNodeWithTag("expert_more").tap()
            ui.onNodeWithTag("expert_menu_export").assertIsEnabled().performClick()
            settle()
            ui.onNodeWithTag("archive_export_subscriptions").assertIsDisplayed().assertIsOn()
            ui.onAllNodesWithText("private-token", substring = true, useUnmergedTree = true).assertCountEquals(0)
        }
        review()
        ui.onNodeWithTag("archive_export_subscriptions").tap()
        waitFor { hasTag("archive_export_detached") }
        ui.onNodeWithTag("archive_export_subscriptions").assertIsOff()
        ui.onNodeWithTag("archive_export_detached").assertIsDisplayed()
        capture("main-expert-workspace-detached-320", dialog = true)
        val file = "LerNET-network-workspace.json"
        val request = chooseArchive(file, "expert_export_accept")
        ui.activityRule.scenario.recreate()
        waitFor { hasTag("expert_console") }
        val text = savedArchive(request, "workspace-local")
        assertFalse("private-token" in text)
        val local = PolicyWorkspaceCodec.decode(text)
        assertEquals(2, local.legacy.profiles.size)
        assertNull(local.legacy.groups.single().subscriptionUrl)
        assertTrue(local.legacy.profiles.all { it.subscriptionUrl == null })
        assertEquals(link, home.state.value.groups.single().subscriptionUrl)
        settle()
        review()
        val full = PolicyWorkspaceCodec.decode(savedArchive(chooseArchive(file, "expert_export_accept"), "workspace-full"))
        assertEquals(link, full.legacy.groups.single().subscriptionUrl)
        assertEquals(link, full.legacy.profiles.single { it.name == "Пример" }.subscriptionUrl)
        assertEquals(full.templateChoices, local.templateChoices)
        assertEquals(full.saved, local.saved)
        assertEquals(full.draft, local.draft)
        assertEquals(ConnectionState.DISCONNECTED, home.state.value.snapshot.state)
    }

    @Test fun returningFromTheFilePickerAfterRotationDoesNotExportAnyOtherFolder() {
        ui.mainClock.autoAdvance = false
        val home = ui.runOnIdle { ViewModelProvider(ui.activity)[HomeViewModel::class.java] }
        fun profile(id: String) = TransferProfile(
            id, id, "JSON_PASTE",
            listOf(
                TransferOutbound(
                    "o$id",
                    "proxy", "socks", sample
                )
            ),
            "o$id"
        )
        val incoming = Uri.parse("content://fixture/both-folders")
        val groups = listOf(
            TransferGroup("left", "Отдел", listOf("private")),
            TransferGroup("right", "Выбранная", listOf("send"))
        )
        val archive = TransferCodec.encode(
            TransferBundle(
                scope = "all", groups = groups,
                profiles = listOf(profile("private"), profile("send")), rules = emptyList(), selectedProfileId = "send"
            )
        )
        shadowOf(ui.activity.contentResolver).registerInputStream(incoming, archive.byteInputStream())
        ui.runOnIdle { home.archives.importTransfer(incoming) }
        waitFor { home.archives.stage.value is ArchiveStage.Reviewing }
        settle()
        ui.onNodeWithTag("archive-accept").tap()
        waitFor { home.archives.stage.value == null && home.state.value.groups.size == 2 }
        settle()
        val chosen = home.state.value.groups.single { it.name == "Выбранная" }.id
        ui.onNodeWithContentDescription(ui.activity.getString(R.string.cd_configs)).tap()
        fun folderPanel() = ui.onNodeWithTag("library_folder_actions_$chosen").performScrollTo().tap()
        fun pressTag(tag: String) {
            ui.onNodeWithTag(tag).performScrollTo().performClick()
            settle()
        }
        fun pressText(text: String) {
            ui.onNodeWithText(text).performClick()
            settle()
        }
        folderPanel()
        pressTag("library_folder_settings")
        pressTag("folder-forecast")
        ui.onNodeWithTag("folder-forecast-list").assertExists()
        pressText("Назад")
        pressText("Отмена")
        folderPanel()
        pressTag("library_folder_boost")
        pressTag("folder-boost-statistics")
        ui.onNodeWithText("Статистика Boost").assertIsDisplayed()
        pressText("Назад")
        pressText("Назад")
        assertEquals(chosen, home.state.value.groups.single { it.name == "Выбранная" }.id)
        folderPanel()
        ui.onNodeWithText("Экспортировать папку").performScrollTo().performClick()
        settle()
        ui.onNodeWithTag("archive_export_scope").assertTextContains("Выбранная", substring = true)
        ui.onNodeWithTag("archive_export_templates").assertDoesNotExist()
        val single = chooseArchive("LerNET-Выбранная.lernet.json")
        ui.activityRule.scenario.recreate()
        waitFor { hasTag("vpn_section_home") }
        val selected = TransferCodec.decode(savedArchive(single, "folder"))
        assertEquals("group", selected.scope)
        assertEquals("Выбранная", selected.groups.single().name)
        assertEquals("send", selected.profiles.single().name)
        settle()
        ui.onNodeWithContentDescription(ui.activity.getString(R.string.cd_configs)).tap()
        ui.onNodeWithContentDescription(ui.activity.getString(R.string.drawer_create)).tap()
        ui.onNodeWithText(ui.activity.getString(R.string.transfer_export_all)).performClick()
        settle()
        ui.onNodeWithTag("archive_export_templates").assertIsOn()
        val full = PolicyWorkspaceCodec.decode(savedArchive(chooseArchive("LerNET-all.lernet.json"), "all"))
        assertEquals(2, full.legacy.groups.size)
        assertEquals(2, full.legacy.profiles.size)
        assertEquals(home.state.value.settings.activeProfileId, full.legacy.selectedProfileId)
    }
}
