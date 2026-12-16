package app.lernet.ui.expert

import android.app.Application
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.routes.BoardPixelsPerUnit
import app.lernet.ui.routes.RuleBranchIndex
import app.lernet.ui.routes.RuleBranchSearch
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpertSearchNavigationTest : ExpertNavigationFixture() {
    @Test
    fun aPreviousSearchRowCannotOpenAnotherRuleAfterChangingOrClosingTheSearch() {
        val employee = node("employee", "Единый вход", domain = "employees.example")
        val partner = node("partner", "Единый вход", domain = "partners.example")
        val index = RuleBranchIndex(listOf(employee, partner))
        val selected = mutableListOf<String>()
        var dismissals = 0
        compose.setContent {
            LerNetTheme { RuleBranchSearch(index, "Весь трафик", { selected += it.id }) { dismissals++ } }
        }
        fun tap(id: String) = compose.onNodeWithTag("branch-search-result:$id")
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        val search = compose.onNodeWithTag("branch-search-field")
        search.performTextReplacement("Единый вход")
        val old = tap("employee")
        val change = search.fetchSemanticsNode().config[SemanticsActions.SetText].action!!
        compose.runOnIdle {
            assertThat(change(AnnotatedString("partners."))).isTrue()
            old()
            assertThat(selected).isEmpty()
        }
        val pick = tap("partner")
        val close = compose.onNodeWithTag("branch-search-cancel").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        compose.runOnIdle {
            old()
            pick()
            pick()
            close()
            assertThat(selected).containsExactly("partner")
            assertThat(dismissals).isEqualTo(0)
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun globalSearchDistinguishesSameTitlesAndPathJumpsAcrossSixtyLevels() {
        val chain = (1..59).map { level ->
            node(
                "level-$level", if (level == 59) "Доступ сотрудников" else "Уровень $level",
                if (level == 1) null else "level-${level - 1}"
            )
        }
        val tree = PolicyTree(
            PolicyScope.Device,
            chain + listOf(
                node("employee", "Единый вход", "level-59"),
                node("partners", "Партнёры", order = 1),
                node("partner", "Единый вход", "partners", domain = "login.partners.example"),
            )
        )
        openSchema(NetworkPolicy(device = tree))
        compose.onNodeWithTag("branch-workspace-menu").performClick()
        compose.onNodeWithTag("branch-search").performClick()
        val search = compose.onNodeWithTag("branch-search-field")
        search.performTextInput("Единый вход")
        compose.onNodeWithTag("branch-search-result:employee").assertTextContains("Доступ сотрудников", substring = true)
        compose.onNodeWithTag("branch-search-result:partner").assertTextContains("Партнёры", substring = true)
        capture("branch-search", dialog = true)
        search.performTextReplacement("PARTNERS.example")
        compose.onNodeWithTag("branch-search-result:employee").assertDoesNotExist()
        compose.onNodeWithTag("branch-search-result:partner").assertTextContains("login.partners.example")
        capture("branch-search-condition", dialog = true)
        search.performTextReplacement("Доступ сотрудников")
        compose.onNodeWithTag("branch-search-result:level-59").performClick()
        compose.onNodeWithTag("branch-row:employee").assertIsDisplayed()
        compose.onNodeWithTag("branch-workspace-menu").performClick()
        compose.onNodeWithTag("branch-path").performClick()
        compose.onNodeWithTag("branch-ancestor:level-59").assertIsDisplayed()
        capture("branch-deep-path", dialog = true)
        compose.onNodeWithTag("branch-ancestors").performScrollToNode(hasTestTag("branch-ancestor:level-28"))
        compose.onNodeWithTag("branch-ancestor:level-28").performClick()
        compose.onNodeWithTag("branch-row:level-29").assertIsDisplayed()
        compose.runOnIdle { assertThat(intents).isEmpty() }
    }

    @Test
    fun aRuleIdMatchingABranchHeaderKeyCannotReplaceTheActualRuleOrBreakNavigation() {
        val rules = listOf(
            node("cash", "Счета"), node("lane:cash", "Касса", order = 1),
            node("lane:cash:", "Ещё одна касса", order = 2)
        )
        openSchema(NetworkPolicy(device = PolicyTree(PolicyScope.Device, rules)))
        compose.onNodeWithTag("pcb-locate").performClick()
        compose.onNodeWithTag("pcb-find").performTextReplacement("Ещё одна")
        compose.onNodeWithTag("pcb-locate:rule:lane:cash:").performClick()
        compose.onNodeWithTag("branch-map-node:lane:cash:").assertIsDisplayed()
        compose.runOnIdle { assertThat(intents).isEmpty() }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun aTallLcdHasTheSameTwentyEightConditionsOnTheBoardAndAtReadingScale() {
        val blocks = (1..28).map { ConditionBlock(ConditionKind.DOMAIN, listOf("service-$it.example")) }
        val record = node("large", "Работа").copy(conditions = RuleConditions(blocks = blocks))
        openSchema(NetworkPolicy(device = PolicyTree(PolicyScope.Device, listOf(record))))
        val board = compose.onNodeWithTag("expert-branch-map")
        fun scale() = board.fetchSemanticsNode().config[BoardPixelsPerUnit]
        val panel = "branch-map-node:large"
        fun row(i: Int) = compose.onNode(hasText("service-$i.example") and hasAnyAncestor(hasTestTag(panel)), useUnmergedTree = true)
        val opening = scale()
        row(1).assertIsDisplayed()
        capture("pcb-long-top")
        val height = board.fetchSemanticsNode().boundsInRoot.height
        repeat(3) {
            board.performTouchInput {
                down(Offset(center.x, height * .74f))
                repeat(6) { step -> moveTo(Offset(center.x, height * (.74f - (step + 1) * .1f))) }
                up()
            }
        }
        assertThat(scale()).isWithin(.01f).of(opening)
        row(28).assertIsDisplayed()
        capture("pcb-long-end")
        compose.onNodeWithTag("branch-map-fit").performClick()
        assertThat(scale()).isLessThan(opening)
        for (i in 1..28) row(i).assertIsDisplayed()
        val printed = compose.onNodeWithTag(panel).fetchSemanticsNode().boundsInRoot
        assertThat(printed.width / scale()).isWithin(1.5f).of(308f)
        assertThat(row(28).fetchSemanticsNode().boundsInRoot.bottom).isAtMost(printed.bottom)
        capture("pcb-long-whole")
        compose.onNodeWithTag("pcb-locate").performClick()
        compose.onNodeWithTag("pcb-find").performTextReplacement("SERVICE-28.example")
        compose.onNodeWithTag("pcb-locate:rule:large").performClick()
        row(28).assertIsDisplayed()
        val viewport = board.fetchSemanticsNode().boundsInRoot
        val found = row(28).fetchSemanticsNode().boundsInRoot.center.y
        capture("pcb-long-found")
        assertThat(found).isWithin(60f).of(viewport.center.y)
        assertThat(scale()).isAtLeast(.84f)
        row(28).performTouchInput { click(center) }
        compose.onNodeWithTag("branch-map-edit").assertIsDisplayed()
        compose.runOnIdle { assertThat(intents).isEmpty() }
    }

    @Test
    fun aLongImportCanJumpFromTheWholeBoardStraightToItsLastAddress() {
        val values = (1..5200).map { "site-$it.department.office.example" }
        val conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, values)))
        val record = node("large", "Работа").copy(conditions = conditions)
        openSchema(NetworkPolicy(device = PolicyTree(PolicyScope.Device, listOf(record))))
        val board = compose.onNodeWithTag("expert-branch-map")
        compose.onNodeWithTag("branch-map-fit").performClick()
        assertThat(board.fetchSemanticsNode().config[BoardPixelsPerUnit]).isLessThan(.02f)
        compose.onNodeWithTag("pcb-locate").performClick()
        compose.onNodeWithTag("pcb-find").performTextReplacement(values.last())
        val result = compose.onNodeWithTag("pcb-locate:rule:large")
        result.assertTextContains(values.last(), substring = true)
        result.performTouchInput { click(center) }
        val viewport = board.fetchSemanticsNode().boundsInRoot
        val part = compose.onNodeWithTag("branch-map-node:large").assertIsDisplayed()
        val end = part.fetchSemanticsNode().boundsInRoot.bottom
        capture("pcb-giant-found")
        assertThat(end).isGreaterThan(viewport.top + viewport.height * .25f)
        assertThat(end).isLessThan(viewport.bottom - 40f)
        assertThat(board.fetchSemanticsNode().config[BoardPixelsPerUnit]).isGreaterThan(1.7f)
        compose.onNodeWithTag("branch-map-edit").assertIsDisplayed()
        compose.onNodeWithTag("branch-map-actions").performClick()
        compose.onNodeWithTag("branch-full-condition").performClick()
        val filter = compose.onNodeWithTag("condition-filter")
        filter.performTextReplacement("SITE-5200.")
        compose.onNodeWithTag("condition-filter-count").assertTextEquals("1 из 5200")
        compose.onNodeWithTag("condition-entry-0-5199").assertTextEquals(values.last()).assertIsDisplayed()
        capture("pcb-conditions-found", dialog = true)
        compose.onNodeWithTag("condition-directory-close").performClick()
        compose.onNodeWithTag("branch-map-actions").performClick()
        compose.onNodeWithTag("branch-full-condition").performClick()
        compose.onNodeWithTag("condition-entry-0-0").assertTextEquals(values.first()).assertIsDisplayed()
        compose.onNodeWithTag("condition-directory-close").performClick()
        compose.onNodeWithTag("branch-map-edit").assertIsDisplayed()
        compose.runOnIdle { assertThat(intents).isEmpty() }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun aLongBranchOpensAtReadingScaleAndASmallDisplayCanLocateEvenTheLastCondition() {
        val leaf = "mail-36"
        val chain = (1..36).map { level ->
            node(
                "mail-$level", if (level in setOf(6, 36)) "Шлюз кассы" else "Узел $level",
                if (level == 1) null else "mail-${level - 1}", domain = "p$level.example"
            )
        }
        openSchema(NetworkPolicy(device = PolicyTree(PolicyScope.Device, chain)))
        val board = compose.onNodeWithTag("expert-branch-map")
        fun scale() = board.fetchSemanticsNode().config[BoardPixelsPerUnit]
        assertThat(scale()).isAtLeast(.72f)
        capture("long-board-entry")
        compose.onNodeWithTag("branch-map-fit").performClick()
        val far = scale()
        assertThat(far).isLessThan(.20f)
        compose.onNodeWithTag("pcb-locate").assertIsDisplayed().performTouchInput { click(center) }
        val search = compose.onNodeWithTag("pcb-find")
        search.performTextReplacement("никаких совпадений")
        compose.onNodeWithText("На этой плате совпадений нет").assertIsDisplayed()
        search.performTextReplacement("Шлюз кассы")
        compose.onNodeWithTag("pcb-locate:rule:mail-6").assertIsDisplayed()
        compose.onNodeWithTag("pcb-locate:rule:$leaf").assertIsDisplayed()
        compose.onNodeWithTag("pcb-locate:rule:mail-7").assertDoesNotExist()
        capture("long-board-search", dialog = true)
        compose.onNodeWithTag("pcb-locate-back").performClick()
        assertThat(scale()).isEqualTo(far)
        compose.onNodeWithTag("pcb-locate").performClick()
        search.performTextReplacement("P36.example")
        val key = compose.onNodeWithTag("pcb-locate:rule:$leaf")
        key.assertTextContains("p36.example", substring = true)
        key.performTouchInput { click(center) }
        val hit = compose.onNodeWithTag("branch-map-node:$leaf").assertIsDisplayed()
        assertThat(scale()).isAtLeast(.92f)
        assertThat(hit.fetchSemanticsNode().boundsInRoot.width).isGreaterThan(180f)
        compose.onNodeWithTag("branch-map-edit").assertIsDisplayed()
        capture("long-board-found")
        compose.onNodeWithTag("pcb-locate").performClick()
        search.performTextReplacement("p36.example")
        compose.onNodeWithTag("pcb-locate-fit:$leaf").performClick()
        assertThat(scale()).isLessThan(.20f)
        compose.runOnIdle { assertThat(intents).isEmpty() }
    }
}
