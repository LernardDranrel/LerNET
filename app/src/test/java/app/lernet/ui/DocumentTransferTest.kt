package app.lernet.ui

import android.app.Application
import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.app.ActivityOptionsCompat
import app.lernet.R
import app.lernet.log.PendingRecordingExport
import app.lernet.log.rememberRecordingExport
import app.lernet.ui.importcfg.ImportSources
import app.lernet.ui.importcfg.readLocalArchive
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class DocumentTransferTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val target = Uri.parse("content://documents.test/one")
    private val pending = PendingRecordingExport()
    private lateinit var send: (String) -> Unit
    private var launches = 0
    private var code = -1
    private var unavailable = false
    private val registry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            check(contract is ActivityResultContracts.CreateDocument)
            launches++
            if (unavailable) throw ActivityNotFoundException()
            code = requestCode
        }
    }
    private val owner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = registry
    }

    private fun host() = StateRestorationTester(ui).apply {
        setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                send = rememberRecordingExport(pending)
            }
        }
        ui.waitForIdle()
    }

    private fun finish(result: Uri?) = ui.runOnIdle { assertTrue(registry.dispatchResult(code, result)) }

    @Test fun onlyTheConfirmedSnapshotSurvivesRecreationAndOnlyOnePickerCanOwnIt() {
        val output = ByteArrayOutputStream()
        shadowOf(ui.activity.contentResolver).registerOutputStream(target, output)
        val restore = host()
        ui.runOnIdle {
            assertEquals(0, launches)
            send("Проверка 01")
            send("Проверка 02")
            assertEquals(1, launches)
        }
        restore.emulateSavedInstanceStateRestore()
        finish(target)
        ui.waitUntil(10_000) { output.size() > 0 }
        assertEquals("Проверка 01", output.toString("UTF-8"))
        assertEquals(1, launches)
    }

    @Test fun afterCancellationUnavailablePickerOrClearedRecordingNothingIsWritten() {
        val output = ByteArrayOutputStream()
        shadowOf(ui.activity.contentResolver).registerOutputStream(target, output)
        host()
        ui.runOnIdle {
            unavailable = true
            send("no picker")
        }
        assertEquals(ui.activity.getString(R.string.expert_picker_missing), ShadowToast.getTextOfLatestToast())
        ui.runOnIdle {
            unavailable = false
            send("cancel")
        }
        finish(null)
        ui.runOnIdle {
            send("cleared")
            pending.forget()
        }
        finish(target)
        assertEquals(ui.activity.getString(R.string.journal_recording_expired), ShadowToast.getTextOfLatestToast())
        assertEquals(0, output.size())
        assertEquals(3, launches)
        ui.runOnIdle { send("ok") }
        finish(target)
        ui.waitUntil(10_000) { output.size() > 0 }
        assertEquals("ok", output.toString("UTF-8"))
    }

    @Test fun importsAndFileTransfersRequireAPickedDocument() {
        assertTrue(target.isPickedDocument())
        for (invalid in listOf("content:///folder", "https://example.invalid/", "file:///test.json", "plain-text")) {
            val uri = Uri.parse(invalid)
            assertFalse(uri.isPickedDocument())
            assertEquals(ImportSources.Result.Unreadable, ImportSources.readText(ui.activity.contentResolver, uri))
            assertEquals(ImportSources.Result.Unreadable, ImportSources.readQr(ui.activity.contentResolver, uri))
            assertTrue(runCatching { runBlocking { ui.activity.readLocalArchive(uri) } }.exceptionOrNull() is IllegalArgumentException)
        }
        val model = PendingRecordingExport()
        val previous = model.stage("first")
        val current = model.stage("second")
        assertNull(model.take(previous))
        assertEquals("second", model.take(current))
        assertNull(model.take(current))
        assertNull(PendingRecordingExport().take(previous))
    }
}
