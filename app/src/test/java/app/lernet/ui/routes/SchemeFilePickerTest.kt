package app.lernet.ui.routes

import android.app.Application
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import app.lernet.config.transfer.RouteScheme
import app.lernet.config.transfer.TransferRule
import app.lernet.ui.controls.RouteSchemeDialog
import app.lernet.ui.theme.LerNetTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class SchemeFilePickerTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun saveCancelAndReopenTheSameDocumentThroughTheEditor() {
        val target = File(ui.activity.cacheDir, "route-roundtrip.json")
        val source = RouteScheme.vpn("Работа", listOf(TransferRule("one", "old", sortIndex = 0, action = "DIRECT")), emptyMap())
        var result: RouteScheme? = null
        val registry = object : ActivityResultRegistry() {
            var cancelOpen = true
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                val uri = if (contract is ActivityResultContracts.OpenDocument && cancelOpen) {
                    cancelOpen = false
                    null
                } else Uri.fromFile(target)
                dispatchResult(requestCode, uri)
            }
        }
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        ui.setContent { LerNetTheme { CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
            RouteSchemeDialog("folder", "Офис", emptyList(), false, { source }, { result = it }, {}) { rememberSchemeFiles(it) }
        } } }
        ui.onNodeWithTag("scheme-export").performClick()
        ui.waitUntil(10_000) { target.exists() && runCatching { RouteScheme.decode(target.readText()) == source }.getOrDefault(false) }
        ui.onNodeWithText("Файл схемы сохранён").assertExists()
        ui.onNodeWithTag("scheme-import").performClick()
        assertNull(result)
        ui.onNodeWithTag("scheme-import").performClick()
        ui.waitUntil(10_000) { runCatching { ui.onNodeWithText("В черновик").assertExists() }.isSuccess }
        assertNull(result)
        ui.onNodeWithText("В черновик").performClick()
        ui.runOnIdle { assertEquals(source, result) }
    }
}
