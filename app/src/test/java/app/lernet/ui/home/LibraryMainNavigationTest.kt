package app.lernet.ui.home

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import app.lernet.LerNetApp
import app.lernet.MainActivity
import app.lernet.R
import app.lernet.config.policy.PolicyWorkspaceCodec
import app.lernet.config.repo.ProfileRemoval
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.ConnectionState
import app.lernet.log.AppLogStore
import app.lernet.review.recordFrame
import app.lernet.ui.importcfg.ArchiveStage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast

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

    private fun capture(name: String, dialog: Boolean = false) = ui.runOnIdle {
        val view = if (dialog) {
            requireNotNull(ShadowDialog.getLatestDialog()?.window).decorView
        } else {
            ui.activity.window.decorView
        }
        val pixels = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(pixels))
        recordFrame(name, view)
        dir.resolve("$name.png").outputStream().use { pixels.compress(Bitmap.CompressFormat.PNG, 100, it) }
        pixels.recycle()
    }

    /** A disappearing lazy-list layer can own a valid hit area while its label is entirely transparent. */
    private fun visibleInk(id: String, title: String): Int {
        val label = ui.onNode(hasText(title) and hasAnyAncestor(hasTestTag("library_profile_" + id)), useUnmergedTree = true)
        val bounds = label.assertIsDisplayed().fetchSemanticsNode().boundsInWindow
        return ui.runOnIdle {
            val view = ui.activity.window.decorView
            val pixels = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(pixels))
                var ink = 0
                for (y in bounds.top.toInt() until bounds.bottom.toInt()) {
                    for (x in bounds.left.toInt() until bounds.right.toInt()) {
                        if (Color.green(pixels.getPixel(x, y)) >= 164) ink++
                    }
                }
                ink
            } finally {
                pixels.recycle()
            }
        }
    }

    private fun waitFor(condition: () -> Boolean) = ui.waitUntil(15_000) {
        shadowOf(Looper.getMainLooper()).idle()
        ui.mainClock.advanceTimeBy(80)
        condition()
    }

    private fun settle() {
        ui.mainClock.advanceTimeBy(800)
        ui.waitForIdle()
    }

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

    private fun picker(tag: String): Int {
        ui.onNodeWithTag(tag).performClick()
        var pending: ShadowActivity.IntentForResult? = null
        waitFor {
            pending = shadowOf(ui.activity).nextStartedActivityForResult
            pending != null
        }
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, pending!!.intent.action)
        return pending.requestCode
    }

    private fun deliver(code: Int, uri: Uri?) = ui.runOnIdle {
        assertTrue(
            ui.activity.activityResultRegistry.dispatchResult(
                code,
                if (uri == null) Activity.RESULT_CANCELED else Activity.RESULT_OK,
                Intent().setData(uri)
            )
        )
    }

    private fun hasTag(tag: String) = ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun isReady() = ui.onAllNodes(hasTestTag("import_submit") and isEnabled()).fetchSemanticsNodes().isNotEmpty()

    private val sample = """{"type":"socks","tag":"Local","server":"127.0.0.1","server_port":2033}"""
    private fun importFromFirstRun(): HomeViewModel {
        ui.mainClock.autoAdvance = false
        val home = ui.runOnIdle { ViewModelProvider(ui.activity)[HomeViewModel::class.java] }
        waitFor { hasTag("first_folder") }
        ui.onNodeWithTag("first_folder").performClick()
        settle()
        ui.onNodeWithTag("library_rename_input").performTextReplacement("Лаборатория")
        ui.onNodeWithTag("library_rename_input").performImeAction()
        waitFor { home.state.value.groups.singleOrNull()?.name == "Лаборатория" }
        settle()
        assertTrue(home.state.value.profiles.isEmpty())
        ui.onNodeWithTag("import_input").performTextReplacement(sample)
        settle()
        ui.onNodeWithTag("first_review").performClick()
        waitFor { isReady() && hasTag("import_destination") }
        settle()
        ui.onNodeWithTag("import_destination").assertTextContains("Лаборатория")
        ui.onNodeWithTag("import_concealed").assertExists()
        ui.onNodeWithTag("import_input").assertDoesNotExist()
        return home
    }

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
    private fun SemanticsNodeInteraction.scrollForm(toBottom: Boolean = false) {
        val target = fetchSemanticsNode()
        var parent = target.parent
        val action = SemanticsActions.ScrollBy
        while (parent != null && !parent.config.contains(action)) parent = parent.parent
        val form = requireNotNull(parent)
        val amount = if (toBottom) 6000f else target.positionInRoot.y - form.boundsInRoot.center.y + target.size.height / 2f
        ui.runOnIdle { form.config[action].action!!.invoke(0f, amount) }
        settle()
    }

    private fun submitImportAtBottom(frame: String) {
        val button = ui.onNodeWithTag("import_submit")
        button.scrollForm(toBottom = true)
        capture(frame)
        button.assertIsDisplayed().assertIsEnabled().tap()
    }

    private fun savedFromFirstRun(): HomeViewModel {
        val home = importFromFirstRun()
        submitImportAtBottom("main-first-submit-320")
        waitFor { hasTag("import_routes") || hasTag("import_error") }
        settle()
        ui.onNodeWithTag("import_error").assertDoesNotExist()
        waitFor { home.state.value.activeProfile != null }
        capture("main-first-saved-320")
        back()
        waitFor { hasTag("vpn_section_home") }
        settle()
        return home
    }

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

    private fun chooseArchive(name: String, tag: String = "archive_export_choose"): Int {
        ui.onNodeWithTag(tag).performClick()
        var pending: ShadowActivity.IntentForResult? = null
        waitFor {
            pending = shadowOf(ui.activity).nextStartedActivityForResult
            pending != null
        }
        val request = requireNotNull(pending)
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.intent.action)
        assertEquals(name, request.intent.getStringExtra(Intent.EXTRA_TITLE))
        return request.requestCode
    }

    private fun savedArchive(code: Int, id: String): String {
        val output = Uri.parse("content://fixture/$id")
        val closed = AtomicBoolean()
        val bytes = object : ByteArrayOutputStream() {
            override fun close() {
                super.close()
                closed.set(true)
            }
        }
        shadowOf(ui.activity.contentResolver).registerOutputStream(output, bytes)
        deliver(code, output)
        waitFor { closed.get() }
        return bytes.toString("UTF-8")
    }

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

    private fun libraryWithSubscription(url: String): HomeViewModel {
        ui.mainClock.autoAdvance = false
        val home = ui.runOnIdle { ViewModelProvider(ui.activity)[HomeViewModel::class.java] }
        fun row(id: String, name: String, source: String?) = TransferProfile(
            id, name,
            if (source == null) "JSON_PASTE" else "SUBSCRIPTION",
            listOf(TransferOutbound("o$id", "Local", "socks", sample)), "o$id", subscriptionUrl = source
        )
        val file = Uri.parse("content://fixture/copy-from-subscription")
        val archive = TransferCodec.encode(
            TransferBundle(
                scope = "all",
                groups = listOf(TransferGroup("list", "Подписка", listOf("linked"), subscriptionUrl = url)),
                profiles = listOf(row("personal", "Путевая", null), row("linked", "Пример", url)), rules = emptyList(),
                selectedProfileId = "personal"
            )
        )
        shadowOf(ui.activity.contentResolver).registerInputStream(file, archive.byteInputStream())
        ui.runOnIdle { home.importTransfer(file) }
        waitFor { home.archive.value is ArchiveStage.Reviewing }
        settle()
        ui.onNodeWithTag("archive-subscriptions").performScrollTo().assertIsOff()
        settle()
        ui.onNodeWithTag("archive-subscriptions").assertIsDisplayed().performTouchInput { click(center) }
        waitFor { ui.onAllNodes(hasTestTag("archive-subscriptions") and isOn()).fetchSemanticsNodes().isNotEmpty() }
        settle()
        ui.onNodeWithTag("archive-subscriptions").assertIsOn()
        ui.onNodeWithTag("archive-accept").tap()
        waitFor { home.archive.value == null && home.state.value.profiles.size == 2 }
        settle()
        return home
    }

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
        ui.runOnIdle { home.importTransfer(incoming) }
        waitFor { home.archive.value is ArchiveStage.Reviewing }
        settle()
        ui.onNodeWithTag("archive-accept").tap()
        waitFor {
            home.archive.value == null &&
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
        ui.runOnIdle { home.importTransfer(incoming) }
        waitFor { home.archive.value is ArchiveStage.Reviewing }
        settle()
        ui.onNodeWithTag("archive-accept").tap()
        waitFor { home.archive.value == null && home.state.value.groups.singleOrNull()?.profileIds?.size == 2 }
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
        ui.runOnIdle { home.importTransfer(incoming) }
        waitFor { home.archive.value is ArchiveStage.Reviewing }
        settle()
        ui.onNodeWithTag("archive-accept").tap()
        waitFor { home.archive.value == null && home.state.value.groups.size == 2 }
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
        ui.runOnIdle { home.importTransfer(file) }
        waitFor { home.archive.value is ArchiveStage.Reviewing }
        settle()
        assertTrue(home.state.value.profiles.isEmpty())
        val dismissed = requireNotNull(home.archive.value) as ArchiveStage.Reviewing
        ui.onNodeWithTag("archive-back").tap()
        assertTrue(home.state.value.profiles.isEmpty())
        shadowOf(ui.activity.contentResolver).registerInputStream(file, archive.byteInputStream())
        ui.runOnIdle { home.importTransfer(file) }
        waitFor { home.archive.value is ArchiveStage.Reviewing }
        val next = requireNotNull(home.archive.value)
        ui.runOnIdle {
            home.dismissArchive(dismissed)
            home.acceptArchive(dismissed, subscriptions = false, replace = false)
        }
        assertTrue(home.archive.value === next)
        settle()
        ui.onNodeWithTag("archive-accept").tap()
        waitFor {
            val imported = home.state.value
            home.archive.value == null &&
                imported.activeProfile?.name == "Основной" &&
                imported.profiles.size == 2 &&
                imported.groups.size == groups.size &&
                imported.groups.any { it.name == "Студия" && it.profileIds.size == 2 }
        }
        // Room can publish the selected row while the archive is still committing.
        // The modal saving surface must be gone before the first physical press.
        settle()
        ui.onNodeWithText(ui.activity.getString(R.string.archive_saving)).assertDoesNotExist()
        val studio = home.state.value.groups.single { it.name == "Студия" }.id
        assertTrue(
            "fixture puts the mounted cassette well below the first viewport",
            home.state.value.groups.indexOfFirst { it.id == studio } > 24
        )
        val reserve = home.state.value.profiles.single { it.name == "Резерв" }.id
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
        val mainId = home.state.value.profiles.single { it.name == "Основной" }.id
        ui.runOnIdle { home.onIntent(HomeIntent.MoveProfile(mainId, null, 0)) }
        waitFor { home.libraryUndo.value != null && home.state.value.groups.none { mainId in it.profileIds } }
        val previous = requireNotNull(home.libraryUndo.value)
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
        waitFor { home.libraryUndo.value != null && home.state.value.profiles.none { it.id == mainId } }
        ui.runOnIdle { home.undo(previous) }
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
