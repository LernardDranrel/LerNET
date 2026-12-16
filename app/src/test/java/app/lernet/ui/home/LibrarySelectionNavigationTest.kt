package app.lernet.ui.home

import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import app.lernet.LerNetApp
import app.lernet.R
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.ConnectionState
import app.lernet.ui.importcfg.ArchiveStage
import org.junit.Assert.assertEquals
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
class LibrarySelectionNavigationTest : MainActivityFixture() {
    @Test fun providerCopyOpensDirectlyAndBackRestoresTheProviderWithoutChangingTheMountedCassette() {
        val url = "https://provider.example/private-token"
        val home = libraryWithSubscription(url)
        val saved = home.state.value
        val provider = saved.profiles.single { it.name == "Пример" }
        val personal = saved.profiles.single { it.name == "Путевая" }
        assertEquals(personal.id, saved.activeProfile?.id)
        assertEquals(url, provider.subscriptionUrl)
        fun press(tag: String) {
            waitFor { hasTag(tag) }
            ui.onNodeWithTag(tag).performScrollTo()
            settle()
            ui.onNodeWithTag(tag).assertIsDisplayed().performClick()
            settle()
        }
        ui.onNodeWithContentDescription(ui.activity.getString(R.string.cd_configs)).tap()
        if (!hasTag("library_manage_" + provider.id)) press("library_expand_" + saved.groups.single().id)
        press("library_manage_" + provider.id)
        ui.onNodeWithText("Изменить конфиг").assertDoesNotExist()
        press("library_subscription_profile")
        press("cfg-subscription-copy")
        waitFor { hasTag("message_action") && home.state.value.profiles.size == 3 }
        settle()
        val copy = home.state.value.profiles.single { it.id != personal.id && it.id != provider.id }
        assertNull(copy.subscriptionUrl)
        assertTrue(home.state.value.groups.none { copy.id in it.profileIds })
        capture("main-copy-offer-320")
        ui.onNodeWithTag("message_action").assertIsDisplayed().tap()
        waitFor { hasTag("profile_name") }
        settle()
        ui.onNodeWithTag("profile_name").assertTextContains(copy.name).performScrollTo().performTextReplacement("Моя кассета")
        waitFor { hasTag("profile_save") }
        settle()
        ui.onNodeWithTag("profile_save").tap()
        waitFor { !hasTag("profile_save") && home.state.value.profiles.any { it.id == copy.id && it.name == "Моя кассета" } }
        settle()
        back()
        waitFor { hasTag("cfg-subscription-copy") }
        settle()
        ui.onNodeWithTag("profile_name").assertDoesNotExist()
        ui.onNodeWithTag("message_action").assertDoesNotExist()
        // From that same editor, explicitly pick another cassette. Its owner must be fresh.
        ui.onNodeWithTag("workspace_library").tap()
        press("library_manage_" + personal.id)
        press("library_profile_edit")
        waitFor { hasTag("profile_name") }
        settle()
        ui.onNodeWithTag("profile_name").assertTextContains(personal.name)
        assertEquals(provider, home.state.value.profiles.single { it.id == provider.id })
        assertEquals(personal.id, home.state.value.activeProfile?.id)
        ui.onNodeWithTag("workspace_library").tap()
        if (!hasTag("library_manage_" + provider.id)) press("library_expand_" + saved.groups.single().id)
        press("library_manage_" + provider.id)
        press("library_profile_copy")
        waitFor { hasTag("library_open_copy") && home.state.value.profiles.size == 4 }
        settle()
        val latest = home.state.value.profiles.single { it.id !in setOf(provider.id, personal.id, copy.id) }
        capture("main-shelf-copy-320")
        ui.onNodeWithTag("library_open_copy").assertIsDisplayed().tap()
        waitFor { ui.onAllNodes(hasTestTag("profile_name") and hasText(latest.name)).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("library_open_copy").assertDoesNotExist()
        ui.onNodeWithTag("profile_name").assertTextContains(latest.name)
        assertEquals(personal.id, home.state.value.activeProfile?.id)
        ui.onAllNodesWithText("private-token", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun draggingAcrossTheActualDrawerKeepsTheFolderAndMountsOnlyAfterRelease() {
        ui.mainClock.autoAdvance = false
        val home = ui.runOnIdle { ViewModelProvider(ui.activity)[HomeViewModel::class.java] }
        fun profile(id: String, name: String, port: String) = TransferProfile(
            id, name, "JSON_PASTE", listOf(TransferOutbound("o$id", "Local", "socks", sample.replace("2033", port))), "o$id"
        )
        val incoming = Uri.parse("content://fixture/drag-to-console")
        val archive = TransferCodec.encode(
            TransferBundle(
                scope = "all", selectedProfileId = "de",
                profiles = listOf(profile("de", "Германия", "39011"), profile("nl", "Нидерланды", "39012")),
                groups = listOf(TransferGroup("base", "База", listOf("de"))), rules = emptyList()
            )
        )
        shadowOf(ui.activity.contentResolver).registerInputStream(incoming, archive.byteInputStream())
        ui.runOnIdle { home.archives.importTransfer(incoming) }
        waitFor { home.archives.stage.value is ArchiveStage.Reviewing }
        settle()
        ui.onNodeWithTag("archive-accept").tap()
        waitFor {
            home.archives.stage.value == null &&
                home.state.value.groups.singleOrNull()?.profileIds?.size == 1 &&
                home.state.value.profiles.size == 2 &&
                home.state.value.activeProfile?.name == "Германия"
        }
        settle()
        val group = home.state.value.groups.single().id
        val reserve = home.state.value.profiles.single { it.name == "Нидерланды" }.id
        fun point(key: String): Offset {
            val row = ui.onNodeWithTag(key, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            return Offset(row.left + row.width * .28f, row.center.y)
        }
        fun hold(key: String) {
            val item = point(key)
            ui.onRoot().performTouchInput { down(item) }
            ui.mainClock.advanceTimeBy(720)
            ui.waitForIdle()
            ui.onRoot().performTouchInput { advanceEventTime(720) }
            ui.onNodeWithText("Вставить в пульт").assertIsDisplayed()
        }
        fun hover(target: Offset) {
            ui.onRoot().performTouchInput { moveTo(target, 55L) }
            ui.mainClock.advanceTimeBy(160)
            ui.waitForIdle()
        }
        ui.onNodeWithContentDescription(ui.activity.getString(R.string.cd_configs)).tap()
        hold("library_profile_$reserve")
        hover(point("library_folder_$group"))
        assertEquals(1, home.state.value.groups.single().profileIds.size)
        ui.onRoot().performTouchInput { up() }
        waitFor { reserve in home.state.value.groups.single().profileIds }
        settle()
        assertNull(home.state.value.settings.selectedFolderId)
        assertEquals("Германия", home.state.value.activeProfile?.name)
        hold("library_folder_$group")
        hover(ui.onNodeWithText("Вставить в пульт").fetchSemanticsNode().boundsInRoot.center)
        ui.onNodeWithText(ui.activity.getString(R.string.drawer_ungrouped)).assertDoesNotExist()
        capture("main-drag-folder-320")
        ui.onNodeWithText("Отпустите для выбора").assertIsDisplayed()
        assertNull(home.state.value.settings.selectedFolderId)
        ui.onRoot().performTouchInput { up() }
        waitFor { home.state.value.settings.selectedFolderId == group }
        settle()
        ui.onNodeWithTag("home_profile_line").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Вставить в пульт").assertDoesNotExist()
        assertEquals(ConnectionState.DISCONNECTED, home.state.value.snapshot.state)
        assertNull(shadowOf(ui.activity).nextStartedActivityForResult)
    }

    @Test fun anUnselectedBoostFolderCanBeMountedFromTheEmptyReportWithoutLaunchingATunnel() {
        ui.mainClock.autoAdvance = false
        val home = ui.runOnIdle { ViewModelProvider(ui.activity)[HomeViewModel::class.java] }
        fun profile(id: String, name: String, port: String) = TransferProfile(
            id, name, "JSON_PASTE", listOf(TransferOutbound("o$id", "Local", "socks", sample.replace("2033", port))), "o$id",
        )
        val incoming = Uri.parse("content://fixture/boost-setup")
        val archive = TransferCodec.encode(
            TransferBundle(
                scope = "all", selectedProfileId = "de",
                profiles = listOf(profile("de", "Германия", "39011"), profile("nl", "Нидерланды", "39012")),
                groups = listOf(TransferGroup("base", "База", listOf("de", "nl"))), rules = emptyList()
            )
        )
        shadowOf(ui.activity.contentResolver).registerInputStream(incoming, archive.byteInputStream())
        ui.runOnIdle { home.archives.importTransfer(incoming) }
        waitFor { home.archives.stage.value is ArchiveStage.Reviewing }
        settle()
        ui.onNodeWithTag("archive-accept").tap()
        waitFor { home.archives.stage.value == null && home.state.value.groups.singleOrNull()?.profileIds?.size == 2 }
        settle()
        val group = home.state.value.groups.single().id
        assertNull(home.state.value.settings.selectedFolderId)
        fun push(tag: String) = ui.onNodeWithTag(tag).performScrollTo().tap()
        ui.onNodeWithContentDescription(ui.activity.getString(R.string.cd_configs)).tap()
        push("library_folder_actions_$group")
        push("library_folder_boost")
        push("folder-boost-toggle")
        ui.onNodeWithTag("boost_scope_confirm").assertIsDisplayed().tap()
        ui.onNodeWithText("Папка не выбрана источником").assertIsDisplayed()
        capture("android-boost-choose-folder-320", dialog = true)
        push("folder-boost-statistics")
        ui.onNodeWithTag("boost_choose_folder").assertTextContains("Сохранить и выбрать папку")
        capture("android-boost-choose-in-report-320", dialog = true)
        push("boost_choose_folder")
        waitFor { home.state.value.settings.selectedFolderId == group && home.state.value.groups.single().connection.boost.enabled }
        settle()
        ui.onNodeWithTag("home_boost").assertExists()
        capture("android-boost-folder-mounted-320")
        assertNull(home.state.value.review)
        assertEquals(ConnectionState.DISCONNECTED, home.state.value.snapshot.state)
        assertNull(shadowOf(ui.activity).nextStartedActivityForResult)
    }
}
