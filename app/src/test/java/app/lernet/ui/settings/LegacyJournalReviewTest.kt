package app.lernet.ui.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.lernet.log.LegacyCopy
import app.lernet.log.LegacyJournalCopies
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h720dp-xxhdpi")
class LegacyJournalReviewTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun button() = rule.onNodeWithTag("legacy-action").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!

    private val first = LegacyCopy(1, "session-ring.log.txt", 540, 1000)
    private val second = LegacyCopy(2, "last-crumb.txt", 320, 2000)
    private val removed = CopyOnWriteArrayList<LegacyCopy>()

    private fun openCopies() {
        val source = object : LegacyJournalCopies {
            override fun list() = listOf(first, second).filter { it !in removed }
            override fun remove(selection: Set<LegacyCopy>): Int {
                removed.addAll(selection)
                return selection.size
            }
        }
        rule.setContent { LerNetTheme { LegacyJournalReview(source) {} } }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("journal-copy-1").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun twoTapsBeforeReviewCannotDeleteAnUnseenSelection() {
        openCopies()
        rule.onNodeWithTag("journal-select-all").performClick()
        val review = button()
        rule.runOnIdle {
            review()
            review()
        }
        rule.onNodeWithText("Удалить выбранные файлы?").assertIsDisplayed()
        rule.runOnIdle { review() }
        val cancel = rule.onNodeWithText("К списку").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        val discard = button()
        rule.runOnIdle {
            cancel()
            discard()
        }
        rule.onNodeWithTag("journal-copy-2").performScrollTo().performClick()
        rule.onNodeWithTag("legacy-action").performClick()
        rule.onNodeWithText("Удалить выбранные файлы?").assertIsDisplayed()
        rule.onNodeWithText(second.name).assertDoesNotExist()
        rule.runOnIdle { discard() }
        rule.waitForIdle()
        assertThat(removed).isEmpty()
        val remove = button()
        rule.runOnIdle {
            remove()
            remove()
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Удалено 1 из 1", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertThat(removed).containsExactly(first)
    }

    @Test fun noPreselectionCancellationAndExactConfirmation() {
        openCopies()
        rule.onNodeWithTag("legacy-action").assertDoesNotExist()
        rule.onNodeWithTag("journal-select-all").performClick()
        rule.onNodeWithTag("legacy-action").performClick()
        rule.onNodeWithText("К списку").performClick()
        assertThat(removed).isEmpty()
        rule.onNodeWithTag("journal-copy-2").performScrollTo().performClick()
        rule.onNodeWithTag("legacy-action").performClick()
        rule.onNodeWithText("Удалить выбранные файлы?").assertIsDisplayed()
        rule.onNodeWithText(second.name).assertDoesNotExist()
        rule.onNodeWithTag("legacy-action").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Удалено 1 из 1", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertThat(removed).containsExactly(first)
    }
}
