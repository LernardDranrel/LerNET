package app.lernet.ui.home

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import app.lernet.MainActivity
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.review.recordFrame
import app.lernet.ui.importcfg.ArchiveStage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowDialog

/** MainActivity with real state restoration and Android file pickers. Automatic app updates stay off. */
abstract class MainActivityFixture {
    protected val ui = createAndroidComposeRule<MainActivity>()

    @get:Rule val appRule: TestRule = RuleChain.outerRule(object : TestWatcher() {
        override fun starting(description: Description) {
            val context = ApplicationProvider.getApplicationContext<Context>()
            context.getSharedPreferences("client-updates", Context.MODE_PRIVATE).edit().putBoolean("automatic", false).commit()
        }
    }).around(ui)
    protected val dir = File("build/reports/ui/cassette-touch").apply { mkdirs() }

    protected fun capture(name: String, dialog: Boolean = false) = ui.runOnIdle {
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
    protected fun visibleInk(id: String, title: String): Int {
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

    protected fun waitFor(condition: () -> Boolean) = ui.waitUntil(15_000) {
        shadowOf(Looper.getMainLooper()).idle()
        ui.mainClock.advanceTimeBy(80)
        condition()
    }

    protected fun settle() {
        ui.mainClock.advanceTimeBy(800)
        ui.waitForIdle()
    }

    protected fun SemanticsNodeInteraction.tap() {
        performTouchInput { click(center) }
        settle()
    }

    protected fun inputClosed() {
        ui.onNodeWithTag("library_search").assertDoesNotExist()
        assertTrue(ui.onAllNodes(hasSetTextAction() and isFocused(), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertFalse(shadowOf(ui.activity.getSystemService(InputMethodManager::class.java)).isSoftInputVisible)
    }

    protected fun back() {
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    protected fun picker(tag: String): Int {
        ui.onNodeWithTag(tag).performClick()
        var pending: ShadowActivity.IntentForResult? = null
        waitFor {
            pending = shadowOf(ui.activity).nextStartedActivityForResult
            pending != null
        }
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, pending!!.intent.action)
        return pending.requestCode
    }

    protected fun deliver(code: Int, uri: Uri?) = ui.runOnIdle {
        assertTrue(
            ui.activity.activityResultRegistry.dispatchResult(
                code,
                if (uri == null) Activity.RESULT_CANCELED else Activity.RESULT_OK,
                Intent().setData(uri)
            )
        )
    }

    protected fun hasTag(tag: String) = ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    protected fun isReady() = ui.onAllNodes(hasTestTag("import_submit") and isEnabled()).fetchSemanticsNodes().isNotEmpty()

    protected val sample = """{"type":"socks","tag":"Local","server":"127.0.0.1","server_port":2033}"""
    protected fun importFromFirstRun(): HomeViewModel {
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

    protected fun SemanticsNodeInteraction.scrollForm(toBottom: Boolean = false) {
        val target = fetchSemanticsNode()
        var parent = target.parent
        val action = SemanticsActions.ScrollBy
        while (parent != null && !parent.config.contains(action)) parent = parent.parent
        val form = requireNotNull(parent)
        val amount = if (toBottom) 6000f else target.positionInRoot.y - form.boundsInRoot.center.y + target.size.height / 2f
        ui.runOnIdle { form.config[action].action!!.invoke(0f, amount) }
        settle()
    }

    protected fun submitImportAtBottom(frame: String) {
        val button = ui.onNodeWithTag("import_submit")
        button.scrollForm(toBottom = true)
        capture(frame)
        button.assertIsDisplayed().assertIsEnabled().tap()
    }

    protected fun savedFromFirstRun(): HomeViewModel {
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

    protected fun chooseArchive(name: String, tag: String = "archive_export_choose"): Int {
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

    protected fun savedArchive(code: Int, id: String): String {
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

    protected fun libraryWithSubscription(url: String): HomeViewModel {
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
        ui.runOnIdle { home.archives.importTransfer(file) }
        waitFor { home.archives.stage.value is ArchiveStage.Reviewing }
        settle()
        ui.onNodeWithTag("archive-subscriptions").performScrollTo().assertIsOff()
        settle()
        ui.onNodeWithTag("archive-subscriptions").assertIsDisplayed().performTouchInput { click(center) }
        waitFor { ui.onAllNodes(hasTestTag("archive-subscriptions") and isOn()).fetchSemanticsNodes().isNotEmpty() }
        settle()
        ui.onNodeWithTag("archive-subscriptions").assertIsOn()
        ui.onNodeWithTag("archive-accept").tap()
        waitFor { home.archives.stage.value == null && home.state.value.profiles.size == 2 }
        settle()
        return home
    }
}
