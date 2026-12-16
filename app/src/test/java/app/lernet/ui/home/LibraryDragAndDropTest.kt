package app.lernet.ui.home

import android.app.Application
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w320dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryDragAndDropTest : LibraryTouchFixture() {
    private fun shelfPoint(id: String): Offset {
        val row = ui.onNodeWithTag(id, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        return Offset(row.left + row.width * .26f, row.center.y)
    }

    private fun holdShelfItem(id: String) {
        val point = shelfPoint(id)
        ui.onRoot().performTouchInput { down(point) }
        ui.mainClock.advanceTimeBy(720)
        ui.waitForIdle()
        ui.onRoot().performTouchInput { advanceEventTime(720) }
        ui.onNodeWithText("Вставить в пульт").assertIsDisplayed()
    }

    private fun hover(point: Offset) {
        ui.onRoot().performTouchInput { moveTo(point, 66L) }
        ui.mainClock.advanceTimeBy(160)
        ui.waitForIdle()
    }

    private fun release() {
        ui.onRoot().performTouchInput { up() }
        settle()
    }

    private fun dockPoint() = ui.onNodeWithText("Вставить в пульт").fetchSemanticsNode().boundsInRoot.center

    @Test fun draggingACassetteCanMoveItOrMountItButCannotMountItsReplacement() {
        workshop()
        holdShelfItem("library_profile_c")
        hover(shelfPoint("library_folder_base"))
        capture("android-library-drag-group-320")
        assertTrue(selections.isEmpty())
        release()
        assertEquals(listOf("move/c/base"), selections)

        holdShelfItem("library_profile_b")
        hover(dockPoint())
        capture("android-library-drag-dock-320")
        ui.runOnIdle { replacement = true }
        settle()
        release()
        assertEquals(listOf("move/c/base"), selections)
        holdShelfItem("library_profile_b")
        hover(dockPoint())
        release()
        assertEquals(listOf("move/c/base", "select/b"), selections)
    }

    @Test fun aSubscriptionCanBeMountedButHoveringAnotherCassetteCannotSuggestAPosition() {
        workshop(Shelf.SUBSCRIPTION)
        tap("library_expand_base")
        holdShelfItem("library_profile_a")
        hover(shelfPoint("library_profile_b"))
        ui.onNodeWithText("Перетащите к пульту вверху").assertIsDisplayed()
        release()
        assertTrue(selections.isEmpty())
        holdShelfItem("library_profile_a")
        hover(dockPoint())
        release()
        assertEquals(listOf("select/a"), selections)
    }

    @Test fun anImportedCassetteCanBeDraggedWithoutReopeningTheLibrary() {
        workshop()
        holdShelfItem("library_profile_c")
        ui.onRoot().performTouchInput { cancel() }
        settle()
        assertTrue(selections.isEmpty())
        ui.runOnIdle { arrived = true }
        settle()
        holdShelfItem("library_profile_new")
        hover(dockPoint())
        release()
        assertEquals(listOf("select/new"), selections)
    }

    @Test fun movingBeforeARootCassetteIsNotTheSameAsMovingToTheTopAndBackCancelsPlacement() {
        workshop()
        tap("library_expand_base")
        fun choose() {
            tap("library_manage_a")
            control("library_move_profile")
            control("library_choose_position")
        }
        choose()
        ui.onNodeWithTag("library_cancel_position").assertExists()
        back()
        ui.onNodeWithTag("library_cancel_position").assertDoesNotExist()
        ui.onNodeWithTag("library_drawer").assertIsDisplayed()
        assertTrue(selections.isEmpty())
        choose()
        capture("android-library-place-320")
        control("library_profile_c")
        assertEquals(listOf("place/a/c"), selections)
        ui.onNodeWithTag("library_cancel_position").assertDoesNotExist()
        tap("library_manage_a")
        command("Переименовать")
        ui.onNodeWithTag("library_rename_input").performTextReplacement("  Дом  ")
        command("Сохранить")
        assertEquals("name/a/Дом", selections.last())
    }

    @Test fun theConfirmationCannotFollowAReplacementWithTheSameId() {
        workshop(large = true)
        tap("library_manage_b")
        command("Удалить конфиг")
        capture("android-cassette-delete-150", dialog = true)
        ui.onNodeWithTag("library_confirm_delete").assertIsEnabled()
        ui.runOnIdle { replacement = true }
        settle()
        ui.onNodeWithTag("library_confirm_delete").assertDoesNotExist()
        assertTrue(selections.isEmpty())
        tap("library_manage_b")
        command("Удалить конфиг")
        command("Отмена")
        assertTrue(selections.isEmpty())
        tap("library_manage_b")
        command("Удалить конфиг")
        control("library_confirm_delete")
        assertEquals(listOf("remove/b"), selections)
    }

    @Test fun aHiddenOrVanishedTargetCannotBeCommittedAndSearchCanReachFolderTwoHundred() {
        workshop(Shelf.MANY, large = true)
        tap("library_expand_base")
        tap("library_manage_a")
        control("library_move_profile")
        val search = ui.onNodeWithTag("library_destination_search")
        search.performTextReplacement("№ 199")
        search.performImeAction()
        settle()
        control("destination_folder_office199")
        ui.onNodeWithTag("destination_folder_office199").assertIsSelected()
        ui.onNodeWithText("Переместить").assertIsEnabled()
        search.performTextReplacement("№ 201")
        settle()
        ui.onNodeWithText("Переместить").assertIsNotEnabled()
        ui.onNodeWithText("Совпадений нет").assertIsDisplayed()
        capture("android-move-empty-150", dialog = true)
        search.performTextReplacement("офис № 200")
        search.performImeAction()
        settle()
        ui.onNodeWithText("Переместить").assertIsNotEnabled()
        control("destination_folder_office200")
        capture("android-move-selected-150", dialog = true)
        command("Переместить")
        assertEquals(listOf("move/a/office200"), selections)
    }
}
