package app.lernet.ui.expert

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.lernet.config.model.CountryFallback
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.MemberOrder
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostObservation
import app.lernet.engine.boost.BoostOutcome
import app.lernet.engine.boost.BoostRuntime
import app.lernet.ui.controls.FolderConnectionDialog
import app.lernet.ui.controls.PatchBayDialog
import app.lernet.ui.theme.LerNetTheme
import java.io.File
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h720dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeviceDialogRenderTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun folderSettingsSurviveOpeningTheCountryList() {
        val members = listOf("a" to "Амстердам", "b" to "Роттердам", "c" to "Хельсинки")
        val policy = FolderConnection(order = MemberOrder.STABILITY, country = CountryFallback.PREFER_PREVIOUS,
            countries = mapOf("a" to "NL", "b" to "NL", "c" to "FI"))
        var saved: FolderConnection? = null
        rule.setContent {
            LerNetTheme {
                Surface(Modifier.fillMaxSize()) {
                    FolderConnectionDialog("Работа", members, policy, true, close = {}) { _, draft -> saved = draft }
                }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText("Стабильность", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        capture("android-folder-policy")
        val label = layouts.single()
        assertEquals(false, label.isLineEllipsized(0))
        assertEquals(label.layoutInput.text.length, label.getLineEnd(0, visibleEnd = true))
        rule.onNodeWithText("Страны выходов · 3").performClick()
        rule.onNodeWithText("Роттердам · NL").assertIsDisplayed()
        capture("android-folder-countries")
        rule.onNodeWithText("Назад").performClick()
        rule.onNodeWithText("Сохранить").performClick()
        assertEquals(policy, saved)
    }

    @Test
    @Config(qualifiers = "w320dp-h760dp-xhdpi")
    fun boostSavesWithNoSitesAndShowsAutomaticallyDetectedDomains() {
        val members = listOf("primary" to "Франкфурт", "reserve" to "Амстердам")
        val runtime = BoostRuntime(CoroutineScope(EmptyCoroutineContext))
        var saved by mutableStateOf(FolderConnection())
        var visible by mutableStateOf(true)
        rule.setContent {
            LerNetTheme {
                Surface(Modifier.fillMaxSize()) {
                    if (visible) FolderConnectionDialog("Работа", members, saved, false, "work", runtime,
                        openBoost = true, close = { visible = false }) { _, draft ->
                        saved = draft
                        visible = false
                    }
                }
            }
        }
        rule.onNodeWithTag("folder-boost-toggle").performClick()
        rule.onNodeWithText("Смена выходного IP").assertIsDisplayed()
        rule.onNodeWithText("Включить Boost").performClick()
        rule.onNodeWithText("Домены определяются автоматически").assertIsDisplayed()
        capture("android-boost-auto-320")
        rule.onNodeWithTag("folder-boost-save").performClick()
        rule.runOnIdle {
            check(saved.boost.enabled && saved.boost.discoversDomains && saved.boost.services.isEmpty())
            val domain = "video.example"
            runtime.journal.record(BoostObservation("work", "auto-video", "https://$domain/", "reserve",
                BoostNetwork.identify("wifi", "Тестовая Wi-Fi"), System.currentTimeMillis(), BoostOutcome.REPLY,
                delayMs = 42, automaticDomain = domain))
            visible = true
        }
        rule.onNodeWithTag("folder-boost-statistics").performClick()
        rule.onNodeWithText("video.example").assertIsDisplayed()
        rule.onNodeWithText("42 мс").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h760dp-xhdpi")
    fun boostConsentServiceAndNetworkReportFitTheNarrowDialog() {
        val members = listOf("frankfurt" to "Франкфурт", "reserve" to "Амстердам")
        val runtime = BoostRuntime(CoroutineScope(EmptyCoroutineContext))
        var saved by mutableStateOf(FolderConnection())
        var visible by mutableStateOf(true)
        rule.setContent {
            LerNetTheme {
                Surface(Modifier.fillMaxSize()) {
                    if (visible) FolderConnectionDialog("Медиа", members, saved, false, "media", runtime,
                        openBoost = true, close = { visible = false }) { _, draft ->
                        saved = draft
                        visible = false
                    }
                }
            }
        }
        rule.onNodeWithTag("folder-boost-toggle").performClick()
        rule.onNodeWithText("Смена выходного IP").assertIsDisplayed()
        rule.onNodeWithText("Отмена").performClick()
        rule.onNodeWithText("Сначала та же страна").assertDoesNotExist()
        rule.onNodeWithTag("folder-boost-toggle").performClick()
        rule.onNodeWithText("Включить Boost").performClick()
        rule.onNodeWithTag("folder-boost-add").performClick()
        rule.onNodeWithTag("boost-service-name").performTextInput("Видео")
        rule.onNodeWithTag("boost-service-domains").performTextInput("video.example")
        rule.onNodeWithText("Готово").performClick()
        rule.onNodeWithText("Видео").assertIsDisplayed()
        capture("android-boost-narrow")
        rule.onNodeWithTag("folder-boost-save").performClick()
        rule.runOnIdle {
            check(saved.boost.enabled)
            val service = saved.boost.services.single()
            val now = System.currentTimeMillis()
            runtime.journal.record(BoostObservation("media", service.id, service.probeUrl, "frankfurt",
                BoostNetwork.identify("wifi", "Тестовая Wi-Fi"), now, BoostOutcome.REPLY, delayMs = 42))
            runtime.journal.record(BoostObservation("media", service.id, service.probeUrl, "reserve",
                BoostNetwork.identify("mobile", "Мобильная сеть"), now, BoostOutcome.TIMEOUT))
            visible = true
        }
        rule.onNodeWithTag("folder-boost-statistics").performClick()
        rule.onNodeWithText("Все сети").performClick()
        rule.onNodeWithText("Тестовая Wi-Fi").performClick()
        listOf("Конфиг", "Ответы", "Сбои", "Отклик").forEach { heading ->
            val layouts = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText(heading, useUnmergedTree = true)
                .assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertEquals(1, layout.lineCount)
            assertEquals(false, layout.isLineEllipsized(0))
            assertEquals(heading.length, layout.getLineEnd(0, visibleEnd = true))
        }
        rule.onNodeWithText("42 мс").assertIsDisplayed()
        rule.onNodeWithText("Нет замеров").assertIsDisplayed()
        capture("android-boost-report-320")
    }

    @Test fun patchPanelKeepsAScrollableViewportAndConnectsAFilteredPort() {
        val names = listOf("Рабочий VPN", "Напрямую", "Блокировка", "Папка «Работа»", "Канал «Офис»", "Внешний прокси") +
            (7..180).map { "Резерв $it" }
        val choices = names.mapIndexed { index, name -> index to name }
        var chosen: Int? = null
        rule.setContent {
            LerNetTheme {
                Surface(Modifier.fillMaxSize()) {
                    PatchBayDialog("Выбор выхода", choices, 0, { true }, {}, { chosen = it })
                }
            }
        }
        rule.onNodeWithText("Рабочий VPN").assertIsSelected()
        capture("android-patch-panel")
        rule.onNode(hasSetTextAction()).performTextInput("180")
        rule.onNodeWithText("Резерв 180").performClick()
        assertEquals(179, chosen)
    }

    private fun capture(name: String) {
        rule.waitForIdle()
        rule.runOnUiThread {
            val view = requireNotNull(ShadowDialog.getLatestDialog().window).decorView
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            val destination = File("build/reports/ui/$name.png")
            destination.parentFile?.mkdirs()
            destination.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
        }
    }
}
