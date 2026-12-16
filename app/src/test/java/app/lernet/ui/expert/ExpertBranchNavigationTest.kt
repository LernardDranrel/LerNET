package app.lernet.ui.expert

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntSize
import app.lernet.R
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RouteTree
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.DetachedBranches
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.PolicyReviewKey
import app.lernet.ui.controls.RouteParent
import app.lernet.ui.routes.BranchSelection
import app.lernet.ui.routes.SelectedBranch
import app.lernet.ui.routes.SelectionActions
import app.lernet.ui.routes.SelectionFrame
import app.lernet.ui.routes.SelectionMenus
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth
import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpertBranchNavigationTest : ExpertNavigationFixture() {
    @Test
    fun fallbackHasOneWholeLegendAtNormalAndLargeType() {
        val scale = mutableStateOf(100)
        val tree = PolicyTree(PolicyScope.Device, listOf(PolicyNode("else", otherwise = true, target = PolicyTarget.Block)))
        compose.setContent {
            LerNetTheme {
                InstrumentAppearance(scale.value, true) {
                    ExpertScreen(
                        ExpertUiState(ExpertRuntimeState(saved = NetworkPolicy(device = tree)), bundle),
                        remember { SnackbarHostState() },
                        navigation = ExpertNavigation(onVpn = {}),
                        session = ExpertSessionActions(
                            onIntent = intents::add,
                            onStart = {},
                            onExport = {},
                            onAndroidSettings = {},
                            permissionDenied = false,
                        ),
                    )
                }
            }
        }
        compose.onNodeWithTag("expert_tab_schema").performClick()
        for (size in listOf(100, 150)) {
            compose.runOnIdle { scale.value = size }
            compose.onNodeWithTag("branch-map-fit").performClick()
            val printed = compose.onNode(hasText("БЛОК") and hasAnyAncestor(hasTestTag("branch-map-node:else")), useUnmergedTree = true)
                .assertIsDisplayed().assertTextEquals("БЛОК").fetchSemanticsNode()
            val layout = mutableListOf<TextLayoutResult>()
            compose.runOnIdle { printed.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layout) }
            val node = compose.onNodeWithTag("branch-map-node:else").fetchSemanticsNode()
            val text = layout.single()
            val geometry = "fontScale=$size% layout=${text.size} paragraph=${text.multiParagraph.width} " +
                "lineRight=${text.getLineRight(0)} lineBottom=${text.getLineBottom(0)} " +
                "clippedX=${text.didOverflowWidth} clippedY=${text.didOverflowHeight} ellipsis=${text.isLineEllipsized(0)} " +
                "text=${printed.boundsInRoot} chip=${node.boundsInRoot}"
            capture("else-legend-$size")
            File("build/reports/ui/android-else-geometry-$size.txt").writeText(geometry)
            Truth.assertWithMessage(geometry).that(text.getLineRight(0)).isAtMost(text.size.width + .5f)
            Truth.assertWithMessage(geometry).that(text.getLineBottom(0)).isAtMost(text.size.height + .5f)
            Truth.assertWithMessage(geometry).that(text.isLineEllipsized(0)).isFalse()
            val description = node.config[SemanticsProperties.ContentDescription].joinToString()
            assertThat(description).contains(compose.activity.getString(R.string.expert_otherwise_hint))
            for ((owner, expected) in listOf("branch-map-root" to "Весь трафик", "board-outlet:0" to "Блокировка")) {
                val label = compose.onNode(
                    hasText(expected) and hasAnyAncestor(hasTestTag(owner)),
                    useUnmergedTree = true
                ).assertIsDisplayed().fetchSemanticsNode()
                val measured = mutableListOf<TextLayoutResult>()
                compose.runOnIdle { label.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(measured) }
                val face = measured.single()
                assertThat(face.isLineEllipsized(face.lineCount - 1)).isFalse()
                assertThat(face.getLineEnd(face.lineCount - 1)).isEqualTo(expected.length)
                assertThat(face.getLineBottom(face.lineCount - 1)).isAtMost(face.size.height + 1f)
            }
            val card = node.boundsInRoot
            assertThat(printed.boundsInRoot.bottom).isAtMost(card.bottom + 1f)
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h700dp-mdpi")
    fun contextualMenuOpensTheWholeConditionWithoutEnteringEditMode() {
        val full = (1..18).joinToString(" ИЛИ ") { "branch-$it.office.example" }
        var menu by mutableStateOf(false)
        compose.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    Box(Modifier.fillMaxSize()) {
                        BranchSelection(
                            SelectionFrame(
                                Rect(32f, 60f, 248f, 154f),
                                viewport = IntSize(320, 700),
                                nearby = emptyList(),
                                placement = emptyMap(),
                            ),
                            SelectedBranch("Филиалы", condition = full),
                            actions = SelectionActions(
                                onOpenBranch = null,
                                onAdd = null,
                                onEdit = { error("Full condition should open read-only") },
                            ),
                            menus = SelectionMenus(
                                menuOpen = menu,
                                setMenuOpen = { menu = it },
                                positioning = false,
                                setPositioning = { error("Position controls are unavailable in this fixture") },
                            ),
                        ) { }
                    }
                }
            }
        }
        compose.onNodeWithTag("branch-map-actions").performClick()
        compose.onNodeWithTag("branch-full-condition").assertIsDisplayed().performTouchInput { click(center) }
        compose.onNodeWithTag("branch-full-condition-text").assertTextEquals(full)
        capture("branch-full-condition-150", dialog = true)
        compose.onNodeWithText(compose.activity.getString(R.string.expert_close)).performTouchInput { click(center) }
        compose.onNodeWithTag("branch-full-condition-text").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun aLongPressCanOpenANestedBranchWithoutChangingItsRules() {
        val tree = PolicyTree(
            PolicyScope.Device,
            listOf(
                node("office", "Офис"),
                node("files", "Документы", "office", domain = "docs.example.org"),
                PolicyNode("other", parentId = "office", sortIndex = 1, otherwise = true, target = PolicyTarget.Direct)
            )
        )
        openSchema(NetworkPolicy(device = tree))
        compose.onNodeWithTag("branch-map-fit").performClick()
        compose.onNodeWithTag("branch-map-node:office").assertIsDisplayed().performTouchInput { longClick(center) }
        compose.onNodeWithTag("branch-map-branch").assertIsDisplayed().performClick()
        compose.onNodeWithTag("branch-list-open").performClick()
        compose.onNodeWithTag("branch-row:files").assertIsDisplayed()
        capture("branch-open-from-plate")
        compose.onNodeWithTag("branch-list-back").performClick()
        compose.onNodeWithTag("branch-row:office").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aSmallerDetachedListNeverHidesAnActiveQueryOrRetainsAnObsoleteConfirmation() {
        fun part(index: Int) = RouteParent(
            "n$index", RouteTree.ORPHAN, index,
            "Маршрут $index", false,
            RuleConditions(
                blocks = listOf(
                    ConditionBlock(ConditionKind.DOMAIN, listOf("private-$index.example"))
                )
            )
        )
        val all = (1..9).map(::part)
        var rows by mutableStateOf(all)
        compose.setContent {
            LerNetTheme {
                InstrumentAppearance(125, true) {
                    DetachedBranches(
                        rows, null, { "Запрет" },
                        { _, _, _ -> error("Unconfirmed placement") }, { error("No edit") }, { error("No deletion") }, {}
                    )
                }
            }
        }
        val filter = compose.onNodeWithTag("detached_find")
        filter.performTextReplacement("PRIVATE-8")
        compose.onNodeWithTag("detached:n8").assertIsDisplayed().performClick()
        compose.onNodeWithTag("detached_place").assertIsDisplayed()
        capture("detached-filter-return", dialog = true)
        compose.runOnIdle { rows = all.take(4) }
        compose.onNodeWithTag("detached_place").assertDoesNotExist()
        filter.assertIsDisplayed().performTextReplacement("")
        compose.onNodeWithTag("detached:n1").assertIsDisplayed()
        compose.runOnIdle { rows = all }
        compose.onNodeWithTag("detached_place").assertDoesNotExist()
        capture("detached-filter-restored", dialog = true)
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aLongChangeReviewFiltersByTitleAndCanRecoverAnEmptyResult() {
        val original = NetworkPolicy()
        val tree = PolicyTree(
            PolicyScope.Device,
            (1..18).map {
                node("m$it", if (it == 18) "Внешний архив" else "Маршрут $it", order = it)
                    .copy(target = if (it == 18) PolicyTarget.Direct else PolicyTarget.Block)
            }
        )
        val draft = original.copy(device = tree)
        compose.setContent {
            LerNetTheme {
                InstrumentAppearance(135, true) {
                    PolicyReviewKey(null, original, draft, emptyMap(), emptyMap())
                }
            }
        }
        compose.onNodeWithTag("expert_review_changes").performClick()
        val list = compose.onNodeWithTag("expert_review_list")
        compose.waitUntil(7_000) {
            compose.onAllNodes(hasText("Сохранение обновит схему", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        list.performScrollToNode(hasSetTextAction())
        val search = compose.onNode(hasSetTextAction())
        search.performTextReplacement("АРХИВ")
        list.performScrollToNode(hasText("Внешний архив", substring = true))
        compose.onNodeWithText("Внешний архив", substring = true).assertIsDisplayed()
        capture("policy-review-found", dialog = true)
        list.performScrollToNode(hasSetTextAction())
        search.performTextReplacement("тут-ничего-нет")
        val reset = "Совпадений нет · сбросить"
        list.performScrollToNode(hasText(reset))
        compose.onNodeWithText(reset).performClick()
        list.performScrollToNode(hasTestTag("review_change_0"))
        compose.onNodeWithTag("review_change_0").assertExists()
        compose.onNodeWithTag("expert_review_close").assertIsDisplayed().performClick()
    }

    @Test
    fun selectZoomFitEditAndReturnKeepsTheSameBranchWithoutPublishingTheDraft() {
        val tree = PolicyTree(
            PolicyScope.Device,
            listOf(
                node("work", "Работа"), node("access", "Доступ сотрудников", "work", domain = "*.portal.corp.example"),
                node("sso", "Единый вход", "access", domain = "login.portal.corp.example")
                    .copy(target = PolicyTarget.Profile("office")),
                node("cert", "Проверка сертификатов сотрудников и подрядчиков", "access", 1, "ca.portal.corp.example")
                    .copy(target = PolicyTarget.Profile("office")),
                PolicyNode("else", parentId = "access", sortIndex = 2, otherwise = true, target = PolicyTarget.Block),
            ),
            positions = mapOf("sso" to PolicyCanvasPoint(650f, -240f)),
        )
        val policy = NetworkPolicy(device = tree)
        val changes = mutableListOf<NetworkPolicy>()
        openSchema(policy) { base, next ->
            assertThat(base).isEqualTo(policy)
            changes += next
        }
        openNestedMap()
        val leaf = compose.onNodeWithTag("branch-map-node:sso")
        zoomAndFit()
        compose.runOnIdle {
            assertThat(changes).isEmpty()
            assertThat(intents).isEmpty()
        }
        capture("branch-map")
        assertListLabelFits()

        leaf.performClick()
        compose.onNodeWithTag("branch-map-edit").assertIsDisplayed().performClick()
        val name = compose.onNodeWithText(compose.activity.getString(R.string.expert_rule_title))
        name.assertIsDisplayed()
        capture("branch-editor", dialog = true)
        name.performTextReplacement("Вход в портал")
        compose.onNodeWithTag("expert_rule_save_draft").performClick()
        // Validation runs on a worker. Wait for the acknowledged form to leave the screen.
        compose.waitUntil(7_000) {
            compose.onAllNodesWithTag("expert_rule_save_draft").fetchSemanticsNodes().isEmpty()
        }
        leaf.assertIsDisplayed().assertTextContains("Вход в портал")
        compose.onNodeWithTag("branch-list-open").performClick()
        compose.onNodeWithTag("branch-row:sso").assertIsDisplayed().assertTextContains("Вход в портал")
        compose.runOnIdle {
            val changedTree = changes.single().device
            assertThat(changedTree.nodes.single { it.id == "sso" }.parentId).isEqualTo("access")
            assertThat(changedTree.nodes.single { it.id == "cert" }).isEqualTo(tree.nodes.single { it.id == "cert" })
            assertThat(changedTree.positions).isEqualTo(tree.positions)
            assertThat(intents).isEmpty()
        }
    }

    private fun openNestedMap() {
        compose.onNodeWithTag("expert-branch-map").assertIsDisplayed()
        compose.onNodeWithTag("branch-list-open").performClick()
        compose.onNodeWithTag("branch-row:work").assertIsDisplayed().performClick()
        compose.onNodeWithTag("branch-row:access").assertIsDisplayed().performClick()
        compose.onNodeWithTag("branch-row:sso").assertIsDisplayed()
        compose.onNodeWithTag("branch-row:work").assertDoesNotExist()
        capture("branch-list")

        compose.onNodeWithTag("branch-map-open").performClick()
        compose.onNodeWithTag("branch-map-node:access").assertIsDisplayed()
    }

    private fun zoomAndFit() {
        val leaf = compose.onNodeWithTag("branch-map-node:sso")
        compose.onNodeWithTag("branch-map-fit").performClick()
        leaf.assertIsDisplayed().performTouchInput { longClick(center) }
        compose.onNodeWithTag("branch-full-condition").assertIsDisplayed().performClick()
        compose.onNodeWithTag("branch-full-condition-text").assertTextContains("login.portal.corp.example", substring = true)
        compose.onNodeWithText(compose.activity.getString(R.string.expert_close)).performClick()
        compose.onNodeWithTag("branch-map-root").assertIsDisplayed()
        val small = leaf.fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("branch-workspace-menu").performClick()
        compose.onNodeWithText("Масштаб и положение").performClick()
        compose.onNodeWithTag("branch-map-zoom-in").performClick()
        assertThat(leaf.fetchSemanticsNode().boundsInRoot.width).isGreaterThan(small.width)
        compose.onNodeWithTag("branch-map-fit").performClick()
        assertThat(leaf.fetchSemanticsNode().boundsInRoot.width).isWithin(2f).of(small.width)
        val board = compose.onNodeWithTag("expert-branch-map")
        val anchor = leaf.fetchSemanticsNode().boundsInRoot.center - board.fetchSemanticsNode().boundsInRoot.topLeft
        board.performTouchInput {
            val spacing = width * 0.08f
            down(0, anchor - Offset(spacing, 0f))
            down(1, anchor + Offset(spacing, 0f))
            for (step in 1..6) {
                val spread = Offset(spacing * (1f + step * 0.12f), 0f)
                moveTo(0, anchor - spread)
                moveTo(1, anchor + spread)
            }
            up(1)
            up(0)
        }
        assertThat(leaf.fetchSemanticsNode().boundsInRoot.width).isGreaterThan(small.width + 2f)
        compose.onNodeWithTag("branch-map-fit").performClick()
        compose.onNodeWithTag("branch-map-node:else").assertIsDisplayed()
    }

    private fun assertListLabelFits() {
        val legend = compose.onNode(
            hasText("Список") and hasAnyAncestor(hasTestTag("branch-list-open")),
            useUnmergedTree = true
        ).fetchSemanticsNode()
        val printed = mutableListOf<TextLayoutResult>()
        compose.runOnIdle { legend.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(printed) }
        val layout = printed.single()
        assertThat(layout.lineCount).isEqualTo(1)
        Truth.assertWithMessage(
            "Список: face %s, line ends at %s", layout.size, layout.getLineRight(0)
        ).that(layout.getLineRight(0)).isAtMost(layout.size.width + .5f)
        assertThat(layout.isLineEllipsized(0)).isFalse()
        compose.onNodeWithText("Диагностика", useUnmergedTree = true).assertIsDisplayed()
    }
}
