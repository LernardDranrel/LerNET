package app.lernet.ui.expert

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import app.lernet.config.model.CountryFallback
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.MemberOrder
import app.lernet.engine.boost.BoostIssue
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostObservation
import app.lernet.engine.boost.BoostOutcome
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.policy.VpnStatus
import app.lernet.ui.controls.BoostSession
import app.lernet.ui.controls.ChoiceSheet
import app.lernet.ui.controls.FolderConnectionDialog
import app.lernet.ui.controls.FolderPage
import app.lernet.ui.controls.FolderSession
import app.lernet.ui.controls.FolderSource
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.theme.LerNetTheme
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h720dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FolderSettingsDialogTest : DeviceDialogFixture() {
    @Test
    @Config(qualifiers = "w568dp-h184dp-land-mdpi")
    fun aShallowPickerCanReachEveryFilteredResultAndItsSearchField() {
        var selected: String? = null
        val rows = (1..180).map { "id$it" to "Площадка $it" }
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    ChoiceSheet("Какой выход использовать для этой сети", rows, {}, chosen = "id1") { selected = it }
                }
            }
        }
        rule.onNodeWithTag("choice_search").assertIsDisplayed().performTextReplacement("180")
        capture("android-choice-shallow-search-150")
        rule.onNodeWithTag("choice_list").performTouchInput { swipeUp() }
        val result = rule.onNodeWithTag("choice:id180").assertIsNotSelected().assertIsDisplayed().fetchSemanticsNode()
        capture("android-choice-shallow-result-150")
        check(result.boundsInRoot.height >= 38f) { "Result has only ${result.boundsInRoot.height} of ${result.size.height} px" }
        rule.onNodeWithTag("choice:id180").performTouchInput { click() }
        assertEquals("id180", selected)
    }

    @Test fun folderSettingsSurviveOpeningTheCountryList() {
        val members = listOf("a" to "Амстердам", "b" to "Роттердам", "c" to "Хельсинки")
        val policy = FolderConnection(
            order = MemberOrder.STABILITY, country = CountryFallback.PREFER_PREVIOUS,
            countries = mapOf("a" to "NL", "b" to "NL", "c" to "FI")
        )
        var saved: FolderConnection? = null
        rule.setContent {
            LerNetTheme {
                Surface(Modifier.fillMaxSize()) {
                    FolderConnectionDialog(
                        FolderSource("Работа", members = members, initial = policy, autoSwap = true),
                        close = {},
                    ) { _, draft -> saved = draft }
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
        rule.onNodeWithText("Роттердам · NL").performClick()
        rule.onNodeWithText("Страна выхода · Роттердам").assertIsDisplayed()
        rule.onNodeWithTag("choice:NL").assertIsSelected().assertIsDisplayed()
        capture("android-folder-country-current")
        val initial = searchOffset()
        rule.onNodeWithTag("choice_search").performTextReplacement("de")
        rule.onNodeWithTag("choice:DE").assertIsNotSelected().performClick()
        rule.onNodeWithText("Роттердам · DE").performClick()
        rule.onNodeWithTag("choice:DE").assertIsSelected()
        rule.onNodeWithTag("choice_search").performTextReplacement("Нидерланды")
        capture("android-folder-country-match")
        assertEquals(initial, searchOffset(), 1f)
        rule.onNodeWithTag("choice:NL").performClick()
        rule.onNodeWithText("Роттердам · NL").assertIsDisplayed()
        rule.onNodeWithText("Назад").performClick()
        rule.onNodeWithText("Сохранить").performClick()
        assertEquals(policy, saved)
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-mdpi")
    fun openingBoostShowsTheActualSessionAndReportBeforeAdvancedOptions() {
        val members = listOf("de" to "Германия", "nl" to "Нидерланды")
        val enabled = FolderConnection(boost = FolderBoost(enabled = true))
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    FolderConnectionDialog(
                        FolderSource("База", members = members, initial = enabled, autoSwap = true),
                        session = FolderSession(
                            folderId = "base",
                            boostSession = BoostSession("base", VpnStatus.ONLINE),
                        ),
                        initialPage = FolderPage.BOOST,
                        close = {},
                    ) { _, _ -> error("Opening the report must not edit the folder") }
                }
            }
        }
        capture("android-boost-first-look-150")
        rule.onNodeWithText("В этом сеансе Boost не запущен").assertIsDisplayed()
        rule.onNodeWithTag("folder-boost-statistics").assertIsDisplayed().performClick()
        rule.onNodeWithText("Статистика Boost").assertIsDisplayed()
        rule.onNodeWithText("В этом сеансе Boost не запущен").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w568dp-h280dp-land-mdpi")
    fun longFolderNamesInLandscapeLeaveBothActionsAndTheBodyReachable() {
        val label = "Архив домашних сетей и мастерских в разных городах ".repeat(5).trim()
        val members = listOf("de" to "Запад", "nl" to "Восток")
        val enabled = FolderConnection(boost = FolderBoost(enabled = true))
        var saved: FolderConnection? = null
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    FolderConnectionDialog(
                        FolderSource(label, members = members, initial = enabled, autoSwap = true),
                        session = FolderSession(
                            folderId = "workshop",
                            boostSession = BoostSession("workshop", VpnStatus.OFF),
                        ),
                        initialPage = FolderPage.BOOST,
                        close = {},
                    ) { _, connection -> saved = connection }
                }
            }
        }
        capture("android-boost-long-heading-150")
        val heading = rule.onNodeWithText("Boost · $label", useUnmergedTree = true)
        val layouts = mutableListOf<TextLayoutResult>()
        heading.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val visibleHeight = heading.fetchSemanticsNode().boundsInRoot.height
        assertEquals(layouts.single().getLineBottom(1), visibleHeight, 1f)
        rule.onNodeWithTag("folder-boost-toggle").assertIsDisplayed()
        rule.onNodeWithTag("folder-boost-save").assertIsDisplayed().assertHeightIsAtLeast(32.dp)
        rule.onNodeWithText("Назад").assertIsDisplayed()
        rule.onNodeWithTag("folder-boost-statistics").performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithText("Статистика Boost").assertIsDisplayed()
        rule.onNodeWithText("Назад").performClick()
        rule.onNodeWithTag("folder-boost-save").assertIsDisplayed().performClick()
        assertEquals(enabled, saved)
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
                    if (visible) {
                        FolderConnectionDialog(
                            FolderSource("Медиа", members = members, initial = saved, autoSwap = false),
                            session = FolderSession(folderId = "media", boostRuntime = runtime),
                            initialPage = FolderPage.BOOST,
                            close = { visible = false },
                        ) { _, draft ->
                            saved = draft
                            visible = false
                        }
                    }
                }
            }
        }
        enableVideoService()
        rule.runOnIdle {
            check(saved.boost.enabled)
            val service = saved.boost.services.single()
            val now = System.currentTimeMillis()
            runtime.journal.record(
                BoostObservation(
                    "media", service.id, service.probeUrl, "frankfurt",
                    BoostNetwork.identify("wifi", "Тестовая Wi-Fi"), now, BoostOutcome.REPLY, delayMs = 42
                )
            )
            runtime.journal.record(
                BoostObservation(
                    "media", service.id, service.probeUrl, "reserve",
                    BoostNetwork.identify("mobile", "Мобильная сеть"), now, BoostOutcome.ERROR,
                    issue = BoostIssue.CERTIFICATE
                )
            )
            visible = true
        }
        checkWifiBreakdown(runtime)
    }

    private fun enableVideoService() {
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
    }

    private fun checkWifiBreakdown(runtime: BoostRuntime) {
        rule.onNodeWithTag("folder-boost-statistics").performClick()
        rule.onNodeWithText("Сертификат не прошёл проверку", substring = true).performScrollTo().assertIsDisplayed()
        capture("android-boost-reason-320")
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
        rule.onNodeWithText("Сертификат не прошёл проверку", substring = true).assertDoesNotExist()
        rule.onNodeWithText("42 мс").assertIsDisplayed()
        rule.onNodeWithText("Нет замеров").assertIsDisplayed()
        capture("android-boost-report-320")
        rule.onNodeWithTag("boost-recent").performScrollTo().performClick()
        rule.onNodeWithText("Франкфурт · 42 мс", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("boost-clear").performScrollTo().performClick()
        rule.onNodeWithText("папки «Медиа»", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Назад").performClick()
        assertEquals(2, runtime.journal.observations.value.size)
    }
}
