package app.lernet.ui.home

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import app.lernet.LerNetApp
import app.lernet.R
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import java.io.ByteArrayInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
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
class LibraryImportNavigationTest : MainActivityFixture() {
    @Test fun theFirstSlotStopsBetweenChunksAndKeepsAChangedDraftWhenThePickerReturnsLate() {
        ui.mainClock.autoAdvance = false
        waitFor { hasTag("first_file_slot") }
        settle()
        val bounds = ui.onNodeWithTag("first_file_slot").fetchSemanticsNode().boundsInRoot
        val slow = Uri.parse("content://fixture/first-slow")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val reads = AtomicInteger()
        val files = shadowOf(ui.activity.contentResolver)
        files.registerInputStream(
            slow,
            object : ByteArrayInputStream(ByteArray(65_536) { 65 }) {
                override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                    reads.incrementAndGet()
                    entered.countDown()
                    release.await(12, TimeUnit.SECONDS)
                    return super.read(bytes, offset, length)
                }
                override fun close() {
                    super.close()
                    closed.countDown()
                }
            }
        )
        try {
            deliver(picker("first_file_slot"), slow)
            waitFor { entered.count == 0L && hasTag("first_file_cancel") }
            settle()
            val key = ui.onNodeWithTag("first_file_cancel")
            assertEquals(bounds, key.fetchSemanticsNode().boundsInRoot)
            capture("main-first-file-reading-320")
            key.assertIsDisplayed().performTouchInput {
                down(center)
                advanceEventTime(110)
                up()
            }
            ui.waitUntil(2_000) {
                shadowOf(Looper.getMainLooper()).idle()
                ui.mainClock.advanceTimeBy(80)
                hasTag("first_file_slot")
            }
            ui.onNodeWithTag("first_file_slot").assertExists()
        } finally {
            release.countDown()
        }
        waitFor { closed.count == 0L }
        assertEquals(1, reads.get())
        ui.onNodeWithTag("first_review").assertIsNotEnabled()

        val code = picker("first_file_slot")
        ui.onNodeWithTag("import_input").performTextReplacement("manual-draft")
        settle()
        val next = Uri.parse("content://fixture/next")
        files.registerInputStream(next, sample.byteInputStream())
        deliver(code, next)
        waitFor { hasTag("first_file_slot") && !hasTag("first_file_cancel") }
        settle()
        ui.onNodeWithTag("import_input").assertTextContains("manual-draft")
        ui.onNodeWithTag("import_concealed").assertDoesNotExist()
        files.registerInputStream(next, sample.byteInputStream())
        deliver(picker("first_file_slot"), next)
        waitFor { hasTag("import_concealed") }
        ui.onNodeWithTag("first_review").assertIsEnabled()
        ui.onNodeWithTag("import_reveal").performClick()
        settle()
        ui.onNodeWithTag("import_input").assertTextContains(sample)
    }

    @Test fun anArchiveOpenedAsAFileNeedsFreshConsentAndKeepsSubscriptionsDisconnectedByDefault() {
        val home = importFromFirstRun()
        val destination = home.state.value.groups.single().id
        val source = "https://sub.example/private-token"
        fun reviewFile(id: String) {
            val archive = TransferCodec.encode(
                TransferBundle(
                    scope = "all",
                    groups = listOf(TransferGroup(id, "Архив $id", listOf("item"), subscriptionUrl = source)),
                    profiles = listOf(
                        TransferProfile(
                            "item", "Сервер $id", "SUBSCRIPTION",
                            listOf(TransferOutbound("item-out", "Local", "socks", sample)), "item-out", subscriptionUrl = source
                        )
                    ),
                    rules = emptyList()
                )
            )
            val request = picker("import_from_file")
            val file = Uri.parse("content://fixture/$id")
            shadowOf(ui.activity.contentResolver).registerInputStream(file, archive.byteInputStream())
            deliver(request, file)
            waitFor {
                isReady() &&
                    ui.onAllNodesWithContentDescription(ui.activity.getString(R.string.archive_preview))
                        .fetchSemanticsNodes().isNotEmpty()
            }
            settle()
            ui.onAllNodesWithText("private-token", substring = true, useUnmergedTree = true).assertCountEquals(0)
            ui.onNodeWithTag("import_submit").performScrollTo().assertIsDisplayed().tap()
            waitFor { hasTag("archive-accept") }
            settle()
            ui.onNodeWithTag("archive-replace").assertDoesNotExist()
            ui.onNodeWithTag("archive-subscriptions").performScrollTo().assertIsOff()
            settle()
            ui.onNodeWithTag("archive-subscriptions").assertIsDisplayed()
            if (id == "first") capture("main-import-archive-choice", dialog = true)
        }
        reviewFile("first")
        ui.onNodeWithTag("archive-subscriptions").performTouchInput { click(center) }
        waitFor { ui.onAllNodes(hasTestTag("archive-subscriptions") and isOn()).fetchSemanticsNodes().isNotEmpty() }
        settle()
        capture("main-import-archive-linked", dialog = true)
        ui.onNodeWithTag("archive-subscriptions").assertIsOn()
        val stale = ui.onNodeWithTag("archive-accept").fetchSemanticsNode()
            .config[SemanticsActions.OnClick].action!!
        ui.onNodeWithTag("archive-back").tap()
        assertTrue(home.state.value.profiles.isEmpty())
        reviewFile("second")
        ui.runOnIdle { stale() }
        settle()
        ui.onNodeWithTag("archive-subscriptions").assertIsOff()
        assertTrue(home.state.value.profiles.isEmpty())
        ui.onNodeWithTag("archive-accept").tap()
        waitFor { home.state.value.groups.size == 2 && hasTag("import_receipt") }
        settle()
        val added = home.state.value.groups.single { it.id != destination }
        assertEquals("Архив second", added.name)
        assertNull(added.subscriptionUrl)
        assertEquals("Сервер second", home.state.value.profiles.single().name)
        assertTrue(home.state.value.groups.single { it.id == destination }.profileIds.isEmpty())
        capture("main-import-archive-receipt")
    }

    @Test fun safRotationTwoCommitsAndShortcutKeepTheirActualFolderOwner() {
        val home = importFromFirstRun()
        val destination = home.state.value.groups.single().id
        val picker = picker("import_from_file")
        ui.activityRule.scenario.recreate()
        waitFor { hasTag("import_destination") && hasTag("import_concealed") }
        val file = Uri.parse("content://fixture/user-selected")
        val two = "trojan://not-a-real-password@127.0.0.1:3101#Первый\n" +
            "trojan://not-a-real-password@127.0.0.1:3102#Второй"
        shadowOf(ui.activity.contentResolver).registerInputStream(file, two.byteInputStream())
        deliver(picker, file)
        waitFor { isReady() && ui.onAllNodesWithText("Кассет · 2", substring = true).fetchSemanticsNodes().isNotEmpty() }
        settle()
        ui.onNodeWithTag("import_destination").assertTextContains("Лаборатория")
        ui.onNodeWithTag("import_name").assertDoesNotExist()
        ui.onAllNodesWithText("not-a-real-password", substring = true, useUnmergedTree = true).assertCountEquals(0)
        capture("main-import-review-320")
        val submit = ui.onNodeWithTag("import_submit").fetchSemanticsNode()
        ui.runOnIdle {
            val commit = submit.config[SemanticsActions.OnClick].action!!
            commit()
            commit()
        }
        waitFor { home.state.value.groups.singleOrNull()?.profileIds?.size == 2 && hasTag("import_input") }
        val saved = home.state.value
        assertEquals(listOf("Первый", "Второй"), saved.profiles.map { it.name })
        assertEquals(saved.profiles.map { it.id }, saved.groups.single().profileIds)
        assertEquals(destination, saved.settings.selectedFolderId)
        assertEquals(saved.profiles.first().id, saved.settings.activeProfileId)
        val active = saved.settings.activeProfileId
        settle()
        ui.onNodeWithTag("import_destination").assertTextContains("Лаборатория")
        ui.onNodeWithTag("import_input").performTextReplacement(sample)
        ui.onNodeWithTag("import_name").performTextReplacement("Запасной")
        waitFor { isReady() }
        settle()
        submitImportAtBottom("main-import-next-320")
        capture("main-import-committing-320")
        waitFor { home.state.value.groups.singleOrNull()?.profileIds?.size == 3 }
        waitFor { hasTag("import_routes") }
        settle()
        assertEquals(active, home.state.value.settings.activeProfileId)
        assertEquals("Запасной", home.state.value.profiles.last().name)
        capture("main-import-saved-320")
        ui.onNodeWithTag("import_routes").assertIsDisplayed().tap()
        waitFor {
            hasTag("routes_owner") &&
                ui.onAllNodesWithText(
                    "Лаборатория", substring = true,
                    useUnmergedTree = true
                ).fetchSemanticsNodes().isNotEmpty()
        }
        capture("main-import-owner-320")
    }

    @Test fun aDelayedFileCannotReplaceManualInputAndAnUnfinishedNameNeedsConfirmation() {
        val home = importFromFirstRun()
        ui.onNodeWithTag("import_reveal").performClick()
        settle()
        ui.onNodeWithTag("import_input").assertTextContains(sample)
        ui.onNodeWithTag("import_clear").performClick()
        settle()
        val file = Uri.parse("content://fixture/delayed")
        val entered = CountDownLatch(1)
        val finish = CountDownLatch(1)
        shadowOf(ui.activity.contentResolver).registerInputStream(
            file,
            object : ByteArrayInputStream(sample.toByteArray()) {
                override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                    entered.countDown()
                    finish.await(8, TimeUnit.SECONDS)
                    return super.read(bytes, offset, length)
                }
            }
        )
        try {
            deliver(picker("import_from_file"), file)
            waitFor { entered.count == 0L && hasTag("import_cancel_read") }
            ui.onNodeWithTag("import_input").performTextReplacement("{bad json}")
            settle()
        } finally {
            finish.countDown()
        }
        waitFor { hasTag("import_readout") && !hasTag("import_cancel_read") }
        ui.onNodeWithTag("import_submit").assertIsNotEnabled()
        ui.onNodeWithTag("import_input").assertTextContains("{bad json}")
        ui.onNodeWithTag("import_error").assertIsDisplayed()
        capture("main-import-invalid-320")
        deliver(picker("import_from_qr"), null)
        settle()
        ui.onNodeWithTag("import_input").assertTextContains("{bad json}")
        ui.onNodeWithTag("import_clear").performClick()
        settle()
        val clipboard = ui.activity.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("fixture", sample))
        settle()
        ui.onNodeWithTag("import_submit").assertIsNotEnabled()
        ui.onNodeWithTag("import_paste").performClick()
        waitFor { isReady() && hasTag("import_concealed") }
        assertTrue(home.state.value.profiles.isEmpty())
        ui.onNodeWithTag("import_clear").performClick()
        settle()
        ui.onNodeWithTag("import_name").performTextReplacement("Моя кассета")
        settle()
        back()
        ui.onNodeWithText("Импорт не завершён").assertIsDisplayed()
        val cancel = ui.onNodeWithText("Отмена").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        val discard = ui.onNodeWithText("Выйти без сохранения").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        ui.runOnIdle {
            cancel()
            discard()
        }
        settle()
        ui.onNodeWithTag("import_name").assertTextContains("Моя кассета")
        assertTrue(home.state.value.profiles.isEmpty())
    }

    @Test fun backAndStopBothInterruptTheDownloadWithoutClosingOrSavingTheImport() {
        val home = importFromFirstRun()
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            server.enqueue(
                MockResponse().setBody("PRIVATE!".repeat(128))
                    .throttleBody(8, 400, TimeUnit.MILLISECONDS)
            )
            server.enqueue(MockResponse().setBody("trojan://PRIVATE@127.0.0.1:3101#Первый"))
            val address = server.url("/sub/PRIVATE").toString()
            ui.onNodeWithTag("import_clear").performClick()
            settle()
            val clipboard = ui.activity.getSystemService(ClipboardManager::class.java)
            clipboard.setPrimaryClip(ClipData.newPlainText("fixture", address))
            ui.onNodeWithTag("import_paste").performClick()
            waitFor { isReady() && hasTag("import_concealed") }
            assertEquals(0, server.requestCount)
            repeat(2) { attempt ->
                ui.onNodeWithTag("import_submit").performScrollTo().assertIsDisplayed().tap()
                waitFor { server.requestCount == attempt + 1 }
                settle()
                val stop = ui.onNodeWithTag("import_cancel_download").assertIsDisplayed().assertIsEnabled()
                if (attempt == 0) {
                    ui.onNodeWithTag("import_progress").assertTextContains("Ожидаем ответ", substring = true)
                    capture("main-import-interrupt-320")
                    stop.tap()
                } else {
                    waitFor {
                        ui.onAllNodesWithText("из 1 КБ", substring = true).fetchSemanticsNodes().isNotEmpty()
                    }
                    ui.onNodeWithTag("import_progress").assertTextContains("Получено ", substring = true)
                    ui.onNodeWithText("PRIVATE", substring = true).assertDoesNotExist()
                    capture("main-import-progress-320")
                    back()
                }
                waitFor { isReady() && hasTag("import_concealed") }
                ui.onNodeWithTag("import_error").assertDoesNotExist()
                ui.onNodeWithText("PRIVATE", substring = true).assertDoesNotExist()
                assertTrue(home.state.value.profiles.isEmpty())
            }
            val download = ui.onNodeWithTag("import_submit").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
            ui.onNodeWithTag("import_submit").performScrollTo().tap()
            waitFor { isReady() && hasTag("import_discard_response") }
            ui.runOnIdle { download() }
            settle()
            assertTrue(isReady())
            ui.onNodeWithTag("import_discard_response").assertExists()
            ui.onNodeWithText("PRIVATE", substring = true).assertDoesNotExist()
            assertEquals(3, server.requestCount)
            assertTrue(home.state.value.profiles.isEmpty())
            assertEquals("Лаборатория", home.state.value.groups.single().name)
            val obsolete = ui.onNodeWithTag("import_submit").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
            ui.onNodeWithTag("import_discard_response").performScrollTo().tap()
            waitFor { isReady() && !hasTag("import_discard_response") }
            ui.runOnIdle { obsolete() }
            settle()
            assertTrue(isReady())
            assertEquals(3, server.requestCount)
            assertTrue(home.state.value.profiles.isEmpty())
        }
    }

    @Test fun leavingConcealedImportFromTheToolbarRequiresConsentAndRemovesOnlyThatDraft() {
        val home = importFromFirstRun()
        val settings = ui.onNodeWithTag("home_settings")
        settings.assertIsDisplayed().tap()
        ui.onNodeWithText("Импорт не завершён").assertIsDisplayed()
        ui.onNodeWithTag("workspace_stay").assertIsDisplayed().tap()
        ui.onNodeWithTag("import_concealed").assertExists()
        assertTrue(isReady())
        settings.tap()
        ui.onNodeWithTag("workspace_discard").assertIsDisplayed().tap()
        ui.onNodeWithText("Настройки").assertIsDisplayed()
        back()
        ui.onNodeWithTag("first_folder").assertExists()
        ui.onNodeWithTag("import_concealed").assertDoesNotExist()
        assertTrue(home.state.value.profiles.isEmpty())
        assertEquals("Лаборатория", home.state.value.groups.single().name)
    }

    /** Paused animation clock. Resolve the real scroll owner before injecting the touch. */
}
