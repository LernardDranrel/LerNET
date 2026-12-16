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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.ViewModelProvider
import app.lernet.config.transfer.RouteScheme
import app.lernet.config.transfer.SchemeIssue
import app.lernet.config.transfer.TransferRule
import app.lernet.ui.controls.RouteSchemeDialog
import app.lernet.ui.controls.SchemeTarget
import app.lernet.ui.theme.LerNetTheme
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class SchemeFilePickerTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private fun waitFor(label: String) {
        ui.waitUntil(10_000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun anInterruptedExportCannotEmptyTheDestinationAndTheTicketIsSingleUse() {
        val existing = File(ui.activity.cacheDir, "keep-existing.json").apply { writeText("original") }
        val model = ViewModelProvider(ui.activity)[PendingSchemeExport::class.java]
        val doc = RouteScheme.vpn("Работа", emptyList(), emptyMap())
        var request = -1
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?
            ) {
                request = requestCode
            }
        }
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        val restore = StateRestorationTester(ui)
        restore.setContent {
            LerNetTheme {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    RouteSchemeDialog(
                        SchemeTarget("folder", title = "Офис", sources = emptyList(), expert = false),
                        { doc },
                        { fail() },
                        {},
                    ) { rememberSchemeFiles(it) }
                }
            }
        }
        ui.onNodeWithTag("scheme-export").performClick()
        ui.waitUntil(10_000) { request >= 0 }
        restore.emulateSavedInstanceStateRestore()
        ui.onNodeWithTag("scheme-import").assertIsNotEnabled()
        val replacement = model.stage(byteArrayOf(123))
        ui.runOnIdle { assertTrue(registry.dispatchResult(request, Uri.fromFile(existing))) }
        waitFor("Схема не записана. Откройте её заново и повторите выгрузку.")
        assertEquals("original", existing.readText())
        assertArrayEquals(byteArrayOf(123), model.take(replacement))
        assertNull(model.take(replacement))
        assertFalse(ui.activity.cacheDir.listFiles().orEmpty().any { it.name.matches(Regex("route-[0-9]+.json")) })
    }

    @Test fun malformedFilesAreSafeAndThePreviewGuardsAnInterveningDraftEdit() {
        val broken = Uri.parse("content://fixture/fake-secret-path.json")
        Shadows.shadowOf(ui.activity.contentResolver).registerInputStream(
            broken, """{"title":"fake-secret-content"""".byteInputStream()
        )
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?
            ) {
                dispatchResult(requestCode, broken)
            }
        }
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        val initial = RouteScheme.vpn("Офис", listOf(TransferRule("f", "prev", sortIndex = 0, action = "DIRECT")), emptyMap())
        val copy = RouteScheme.vpn("Пустая", emptyList(), emptyMap())
        var current by mutableStateOf(initial)
        var imported: RouteScheme? = null
        ui.setContent {
            LerNetTheme {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    RouteSchemeDialog(
                        SchemeTarget(
                            "office",
                            title = "Офис",
                            sources = listOf("home" to "Дом"),
                            expert = false,
                        ),
                        { if (it == "home") copy else current },
                        { imported = it },
                        {},
                    ) { rememberSchemeFiles(it) }
                }
            }
        }
        ui.onNodeWithTag("scheme-import").performClick()
        waitFor(SchemeIssue.MALFORMED.label)
        ui.onNodeWithText("fake-secret", substring = true).assertDoesNotExist()
        ui.onNodeWithTag("scheme-copy").performClick()
        ui.onNodeWithTag("scheme_search").performTextReplacement("то, чего нет")
        ui.onNodeWithText("Совпадений нет").assertIsDisplayed()
        ui.onNodeWithTag("scheme_search").performTextReplacement(" дом ")
        ui.onNodeWithText("Дом").performClick()
        waitFor("В черновик")
        ui.onAllNodesWithText("1 → 0").onFirst().assertExists()
        ui.onNodeWithTag("scheme_cancel").performClick()
        ui.onNodeWithText("Дом").performClick()
        waitFor("В черновик")
        ui.runOnIdle { current = initial.copy(title = "После изменения") }
        ui.onNodeWithTag("scheme_apply").performClick()
        waitFor(SchemeIssue.CHANGED.label)
        assertNull(imported)
        ui.onNodeWithTag("scheme_back").performClick()
        ui.onNodeWithTag("scheme-import").assertIsEnabled()
    }

    @Test fun saveCancelAndReopenTheSameDocumentThroughTheEditor() {
        val target = Uri.parse("content://fixture/route-roundtrip.json")
        val bytes = ByteArrayOutputStream()
        val files = Shadows.shadowOf(ui.activity.contentResolver)
        files.registerOutputStream(target, bytes)
        val source = RouteScheme.vpn("Работа", listOf(TransferRule("one", "old", sortIndex = 0, action = "DIRECT")), emptyMap())
        var result: RouteScheme? = null
        val registry = object : ActivityResultRegistry() {
            var cancelOpen = true
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?
            ) {
                val uri = if (contract is ActivityResultContracts.OpenDocument && cancelOpen) {
                    cancelOpen = false
                    null
                } else {
                    target
                }
                dispatchResult(requestCode, uri)
            }
        }
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        ui.setContent {
            LerNetTheme {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                    RouteSchemeDialog(
                        SchemeTarget("folder", title = "Офис", sources = emptyList(), expert = false),
                        { source },
                        { result = it },
                        {},
                    ) { rememberSchemeFiles(it) }
                }
            }
        }
        ui.onNodeWithTag("scheme-export").performClick()
        ui.waitUntil(10_000) { runCatching { RouteScheme.decode(bytes.toString("UTF-8")) == source }.getOrDefault(false) }
        files.registerInputStream(target, bytes.toByteArray().inputStream())
        waitFor("Файл схемы сохранён")
        ui.onNodeWithTag("scheme-import").performClick()
        assertNull(result)
        ui.onNodeWithTag("scheme-import").performClick()
        ui.waitUntil(10_000) { runCatching { ui.onNodeWithText("В черновик").assertExists() }.isSuccess }
        assertNull(result)
        ui.onNodeWithText("В черновик").performClick()
        ui.waitUntil(10_000) { result == source }
        ui.runOnIdle { assertEquals(source, result) }
    }
}
