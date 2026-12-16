package app.lernet.ui.home

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import app.lernet.engine.boost.BoostRuntime
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.theme.LerNetTheme
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w320dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryFolderControlsTest : LibraryTouchFixture() {
    @Test fun equalCassetteNamesKeepTheirNumbersDuringSearchAndRenameGetsTheActualName() {
        workshop(Shelf.DUPLICATES, large = true)
        ui.onNodeWithTag("library_profile_b").assertTextContains("Выход · №2")
        ui.onNodeWithTag("library_profile_c").assertTextContains("выход · №3")
        ui.onNodeWithTag("library_profile_d").assertTextContains("Выход · №1")
        capture("android-library-equal-names-150")
        tap("library_search_toggle")
        ui.onNodeWithTag("library_search").performTextReplacement("№3")
        settle()
        ui.onNodeWithTag("library_profile_b").assertDoesNotExist()
        ui.onNodeWithTag("library_profile_c").assertTextContains("выход · №3")
        capture("android-library-equal-search-150")
        tap("library_manage_c")
        command("Переименовать")
        val editor = ui.onNodeWithTag("library_rename_input").fetchSemanticsNode()
        assertEquals("выход", editor.config[SemanticsProperties.EditableText].text)
        capture("android-library-equal-rename-150", dialog = true)
        assertTrue(selections.isEmpty())
    }

    @Test fun theAppScaleSurvivesASeparateDialogWindow() {
        var outside = 0f
        var inside = 0f
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    val parent = LocalDensity.current.fontScale
                    SideEffect { outside = parent }
                    InstrumentDialog({}, confirmButton = { Text("Закрыть") }, text = {
                        val scale = LocalDensity.current.fontScale
                        SideEffect { inside = scale }
                        Text("Размер надписей")
                    })
                }
            }
        }
        ui.waitForIdle()
        assertTrue(outside >= 1.5f)
        assertEquals(outside, inside, .001f)
    }

    @Test fun theAutomaticFolderKeepsItsCountAndMemberReadableWithLargeTypeAt320dp() {
        workshop(Shelf.AUTO, large = true)
        tap("library_expand_base")
        capture("android-shelf-320-150")
        ui.onNodeWithText("1 конфиг", useUnmergedTree = true).assertIsDisplayed()
        ui.onNodeWithText("АВТО", useUnmergedTree = true).assertIsDisplayed()
        val lines = mutableListOf<TextLayoutResult>()
        ui.onNodeWithText("Нидерланды", useUnmergedTree = true).assertIsDisplayed().performSemanticsAction(
            SemanticsActions.GetTextLayoutResult
        ) { it(lines) }
        val label = lines.single()
        // The layout box uses whole pixels. Verify every visible character and the actual line bounds.
        assertEquals(1, label.lineCount)
        assertEquals("Нидерланды".length, label.getLineEnd(0, visibleEnd = true))
        assertFalse(label.didOverflowHeight || label.isLineEllipsized(0))
        assertTrue(label.getLineRight(0) - label.getLineLeft(0) <= label.size.width + 1f)
        tap("library_manage_a")
        ui.onNodeWithTag("library_move_profile").assertIsDisplayed()
        assertTrue(selections.isEmpty())
    }

    @Test fun emptyFolderOffersAnImmediateImportIntoThatFolderWithoutCheckingANonexistentExit() {
        workshop(Shelf.EMPTY, large = true)
        tap("library_folder_actions_base")
        ui.onNodeWithTag("library_folder_probe").assertDoesNotExist()
        ui.onNodeWithText("Добавьте первый конфиг в папку.").assertIsDisplayed()
        capture("android-folder-empty-150", dialog = true)
        command("Добавить конфиг сюда")
        ui.onNodeWithTag("library_folder_panel").assertDoesNotExist()
        assertEquals(listOf("add/base"), selections)
        assertTrue(checked.isEmpty())
    }

    @Test fun openingAnEmptySubscriptionExplainsItsSourceWithoutStartingADownload() {
        workshop(Shelf.EMPTY_SUBSCRIPTION, large = true)
        tap("library_expand_base")
        ui.onNodeWithTag("library_empty_place_base").assertIsDisplayed()
        ui.onNodeWithText("Добавить кассету").assertDoesNotExist()
        ui.onNodeWithTag("empty_action").assertTextContains("Открыть подписку")
        capture("android-empty-subscription-150")
        control("empty_action")
        ui.onNodeWithText("provider.test").assertExists()
        ui.onNodeWithText("personal-secret", substring = true).assertDoesNotExist()
        control("subscription_close")
        tap("library_expand_base")
        ui.onNodeWithTag("library_empty_place_base").assertDoesNotExist()
        assertTrue(selections.isEmpty())
        assertTrue(checked.isEmpty())
    }

    @Test fun anEmptyFolderIsSearchableByItsDisplayNumberEvenIfTheResultContainsNoCassettes() {
        workshop(Shelf.REPORT, large = true)
        tap("library_search_toggle")
        ui.onNodeWithTag("library_search").performTextReplacement("База · №2")
        settle()
        ui.waitUntil(5_000) {
            ui.onAllNodesWithText("Сверяем выходы…").fetchSemanticsNodes().isEmpty()
        }
        settle()
        ui.onNodeWithTag("library_empty_filter").assertDoesNotExist()
        ui.onNodeWithTag("library_found").assertTextContains("Папок · 1")
        ui.onNodeWithTag("library_folder_actions_second").assertIsDisplayed()
        ui.onNodeWithTag("library_folder_actions_base").assertDoesNotExist()
        capture("android-library-empty-match-150")
        ui.onNodeWithTag("library_empty_place_second").assertIsDisplayed()
        ui.onNodeWithTag("empty_action").performScrollTo().performClick()
        settle()
        assertEquals(listOf("add/second"), selections)
        assertTrue(checked.isEmpty())
    }

    @Test fun shelfResultsExplainTransportBeforeShowingOnlyUnansweredCassettes() {
        workshop(large = true)
        tap("library_check_summary")
        ui.onNodeWithText("Сервер · 1/1", substring = true).assertExists()
        ui.onNodeWithText("Полный путь · 0/1", substring = true).assertExists()
        ui.onNodeWithText("Без замера · 1", substring = true).assertExists()
        ui.onNodeWithTag("library_overview_boost").assertDoesNotExist()
        capture("android-library-checks-150", dialog = true)
        control("library_overview_failed")
        ui.onNodeWithTag("library_found").assertTextContains("Без ответа · 1")
        ui.onNodeWithTag("library_profile_a").assertIsDisplayed()
        ui.onNodeWithTag("library_profile_b").assertDoesNotExist()
        ui.onNodeWithTag("library_profile_c").assertDoesNotExist()
        assertTrue(checked.isEmpty())
        assertTrue(selections.isEmpty())
        tap("library_filter_reset")
        ui.onNodeWithTag("library_found").assertDoesNotExist()
        ui.onNodeWithTag("library_search").assertIsDisplayed()
    }

    @Test fun shelfChecksHaveAnIndependentLinkToAnUnambiguousBoostFolder() {
        workshop(Shelf.REPORT)
        tap("library_check_summary")
        ui.onNodeWithTag("library_overview_boost").assertTextContains("Статистика Boost · База · №1")
        capture("android-library-boost-link", dialog = true)
        control("library_overview_boost")
        ui.onNodeWithText("Статистика Boost").assertIsDisplayed()
        ui.onNodeWithText("Папка · База · №1").assertIsDisplayed()
        capture("android-library-boost-direct", dialog = true)
        control("boost_report_settings")
        ui.onNodeWithText("Boost · База · №1").assertIsDisplayed()
        ui.onNodeWithTag("folder-boost-statistics").assertExists()
        assertTrue(checked.isEmpty())
        assertTrue(selections.isEmpty())
    }

    @Test fun anOfflineFolderChecksTheSavedExitBeforeCreditingThePreviousServer() {
        val runtime = BoostRuntime(CoroutineScope(EmptyCoroutineContext), now = { 2_000_000L })
        workshop(Shelf.REPORT, runtime = runtime)
        tap("library_check_summary")
        control("library_overview_boost")
        val past = "Основной · прежняя версия 1"
        repeat(15) {
            if (ui.onAllNodesWithText(past, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) settle()
        }
        ui.onNodeWithText(past, useUnmergedTree = true).assertExists()
        ui.onNodeWithText("3 / 5", useUnmergedTree = true).assertExists()
        ui.onNodeWithTag("boost_report_comparison").assertDoesNotExist()
        ui.onNodeWithText("5 / 5", useUnmergedTree = true).assertExists()
        capture("android-boost-replaced-offline", dialog = true)
        assertTrue(selections.isEmpty())
        assertTrue(checked.isEmpty())
    }

    @Test fun folderCountsUseTheMeasuredPathAndEachFolderKeyKeepsItsOwnScope() {
        workshop(large = true)
        ui.onNodeWithText("Проверено 2 из 3 · с ответом 1").assertExists()
        ui.onNodeWithText("С ответом 0 из 1").assertExists()
        tap("library_folder_actions_base")
        capture("android-folder-actions-150", dialog = true)
        ui.onNodeWithText("Полный путь · 0/1").assertExists()
        control("library_folder_probe")
        assertEquals(listOf(listOf("a")), checked)
        control("library_folder_swap")
        assertEquals(listOf("auto/base/true"), selections)
        ui.onNodeWithTag("library_folder_swap").assertIsOn()
        capture("android-folder-swap-150", dialog = true)
        command("Правила папки")
        assertEquals(listOf("auto/base/true", "rules/base"), selections)
        tap("library_folder_actions_base")
        command("Экспортировать папку")
        tap("library_folder_actions_base")
        command("Добавить конфиг сюда")
        tap("library_folder_actions_base")
        command("Переименовать")
        val name = ui.onNodeWithTag("library_rename_input")
        name.performTextReplacement("Пере\u0007нос")
        settle()
        ui.onNodeWithText("Сохранить").assertIsNotEnabled()
        name.performImeAction()
        settle()
        capture("android-folder-name-invalid-150", dialog = true)
        name.performTextReplacement("  Для дома  ")
        name.performImeAction()
        settle()
        assertEquals(listOf("export/base", "add/base", "folder/base/Для дома"), selections.takeLast(3))
        tap("library_folder_actions_base")
        control("library_folder_delete")
        capture("android-folder-delete-150", dialog = true)
        command("Отмена")
        assertEquals(5, selections.size)
        tap("library_folder_actions_base")
        control("library_folder_delete")
        control("library_confirm_delete")
        assertEquals("delete/base", selections.last())
    }
}
