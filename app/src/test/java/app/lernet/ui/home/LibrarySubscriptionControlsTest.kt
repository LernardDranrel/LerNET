package app.lernet.ui.home

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import app.lernet.config.subscription.RefreshReceipt
import app.lernet.config.subscription.SubscriptionBook
import java.nio.file.Files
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
class LibrarySubscriptionControlsTest : LibraryTouchFixture() {
    @Test fun aHeldChangeIsVisibleOnTheShelfAndReadingTheReceiptDoesNotFetchOrSelect() {
        val book = SubscriptionBook(Files.createTempDirectory("lernet-library-review").resolve("book.json"))
        val source = "https://provider.test/subscription/personal-secret"
        workshop(Shelf.SUBSCRIPTION, large = true, book = book)
        fun awaitTag(key: String, present: Boolean = true) {
            val until = System.nanoTime() + 10_000_000_000L
            fun found() = ui.onAllNodes(hasTestTag(key), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            while (found() != present && System.nanoTime() < until) settle()
            assertEquals(key, present, found())
        }
        val key = "subscription_notice_base"
        awaitTag(key, false)
        book.update(source) {
            it.withReceipt(RefreshReceipt(12, needsReview = true, reviewCounts = mapOf("TLS_DISABLED" to 1)))
        }
        awaitTag(key)
        settle()
        ui.onNodeWithTag(key).assertTextContains("Сверить изменения защиты").assertIsDisplayed()
        capture("android-subscription-notice-150")
        tap(key)
        awaitTag("subscription_review_pending")
        ui.onNodeWithTag("subscription_review_pending").assertTextContains("отключится TLS", substring = true)
        ui.onNodeWithText("personal-secret", substring = true).assertDoesNotExist()
        book.update(source) { it.withReceipt(RefreshReceipt(17, changed = 1)) }
        awaitTag("subscription_review_pending", false)
        control("subscription_close")
        awaitTag(key, false)
        assertTrue(selections.isEmpty())
    }

    @Test fun subscriptionActionsNeverOfferToEditAnOwnedCassetteOrAppendAnotherOne() {
        workshop(Shelf.SUBSCRIPTION)
        tap("library_folder_actions_base")
        ui.onNodeWithText("Добавить конфиг сюда").assertDoesNotExist()
        command("Сведения о подписке")
        ui.onNodeWithText("provider.test").assertExists()
        ui.onNodeWithText("personal-secret", substring = true).assertDoesNotExist()
        capture("android-folder-provider-320", dialog = true)
        control("subscription_close")
        tap("library_folder_actions_base")
        command("Обновить список")
        assertEquals(listOf("refresh"), selections)
        tap("library_expand_base")
        tap("library_manage_a")
        ui.onNodeWithText("Изменить конфиг").assertDoesNotExist()
        ui.onNodeWithText("Удалить конфиг").assertDoesNotExist()
        ui.onNodeWithText("Переместить").assertDoesNotExist()
        command("Скопировать себе")
        assertEquals(listOf("refresh", "copy/a"), selections)
        tap("library_manage_a")
        control("library_subscription_profile")
        assertEquals(listOf("refresh", "copy/a", "editor/a"), selections)
    }
}
