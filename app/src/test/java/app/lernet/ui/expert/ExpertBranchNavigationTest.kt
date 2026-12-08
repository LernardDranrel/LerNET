package app.lernet.ui.expert

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import app.lernet.R
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.ExpertExitKey
import app.lernet.engine.policy.ExpertExitState
import app.lernet.engine.policy.ExitPhase
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.theme.LerNetTheme
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.routes.BranchSelection
import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpertBranchNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val intents = mutableListOf<ExpertIntent>()
    private val office = TransferProfile("office", "Москва · офис", "VLESS",
        listOf(TransferOutbound("main", "proxy", "vless", """{"type":"vless","server":"office.example","server_port":443}""")), "main")
    private val bundle = TransferBundle(scope = "all", groups = emptyList(), profiles = listOf(office), rules = emptyList())

    private fun node(id: String, title: String, parent: String? = null, order: Int = 0, domain: String = "*.corp.example") =
        PolicyNode(id, parentId = parent, sortIndex = order, title = title,
            conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf(domain)))))

    private fun openSchema(policy: NetworkPolicy, save: (NetworkPolicy, NetworkPolicy) -> Unit = { _, _ -> error("Unexpected write") }) {
        val runtime = mutableStateOf(ExpertRuntimeState(saved = policy))
        compose.setContent {
            LerNetTheme {
                ExpertScreen(
                    ExpertUiState(runtime.value, bundle), remember { SnackbarHostState() },
                    {}, intents::add, {}, {}, {}, false,
                    onSaveDraft = { base, next ->
                        save(base, next)
                        runtime.value = runtime.value.copy(draft = next)
                        null
                    },
                )
            }
        }
        compose.onNodeWithTag("expert_tab_schema").performClick()
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-mdpi")
    fun horizontalDragKeepsItsPositionWhenTheFingerLifts() {
        val tree = PolicyTree(PolicyScope.Device, listOf(node("media", "Медиа"), node("office", "Офис", order = 1)))
        openSchema(NetworkPolicy(device = tree))
        val board = compose.onNodeWithTag("expert-branch-map")
        val module = compose.onNodeWithTag("branch-map-node:media")
        val initial = module.fetchSemanticsNode().boundsInRoot.right
        board.performTouchInput {
            val start = Offset(width * .78f, height * .63f)
            down(start)
            repeat(5) { moveTo(start - Offset(22f * (it + 1), 0f)) }
        }
        val held = module.fetchSemanticsNode().boundsInRoot.right
        assertThat(initial - held).isGreaterThan(80f)
        board.performTouchInput { up() }
        assertThat(module.fetchSemanticsNode().boundsInRoot.right).isWithin(1f).of(held)
        compose.runOnIdle { assertThat(intents).isEmpty() }
    }

    @Test
    fun coldPanelCountsLibraryCassettesAndOpensThoseCassettesAfterTheChannelsWereViewed() {
        val library = bundle.copy(profiles = listOf(office, office.copy(id = "reserve", name = "Запас")))
        val cold = ExpertRuntimeState(saved = NetworkPolicy())
        val runtime = mutableStateOf(cold)
        val scale = mutableStateOf(100)
        compose.setContent {
            LerNetTheme { InstrumentAppearance(scale.value, true) {
                ExpertScreen(ExpertUiState(runtime.value, library), remember { SnackbarHostState() },
                    {}, intents::add, {}, {}, {}, false)
            } }
        }
        val tile = compose.onNodeWithTag("expert_tile_exits")
        tile.performScrollTo().assertTextContains("2 всего", substring = true)
        capture("expert-library-total")
        compose.onNodeWithText("Выходы готовы", substring = true).assertDoesNotExist()
        compose.runOnIdle {
            runtime.value = runtime.value.copy(phase = ExpertSessionPhase.RUNNING, desiredEnabled = true, exits = listOf(
                ExpertExitState(ExpertExitKey("office"), ExitPhase.READY),
                ExpertExitState(ExpertExitKey("reserve"), ExitPhase.SLEEPING),
                ExpertExitState(ExpertExitKey("office", "backup-channel"), ExitPhase.FAILED),
            ))
            scale.value = 150
        }
        tile.performScrollTo().assertTextContains("2 всего", substring = true)
            .assertTextContains("Выходы готовы · 1 из 3")
        capture("expert-library-readiness-150")
        compose.runOnIdle {
            scale.value = 100
            runtime.value = cold
        }
        tile.performTouchInput { click(center) }
        compose.onNodeWithText(office.name).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Запас").performScrollTo().assertIsDisplayed()
        val channels = compose.activity.getString(R.string.expert_channels_heading)
        compose.onNode(hasText(channels) and hasAnyAncestor(hasTestTag("expert_exits_segments")))
            .performScrollTo().performTouchInput { click(center) }
        compose.onNodeWithText(office.name).assertDoesNotExist()
        compose.onNodeWithTag("expert_tab_overview").performTouchInput { click(center) }
        tile.performScrollTo().performTouchInput { click(center) }
        compose.onNodeWithText(office.name).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun fallbackHasOneWholeLegendAtNormalAndLargeType() {
        val scale = mutableStateOf(100)
        val tree = PolicyTree(PolicyScope.Device, listOf(PolicyNode("else", otherwise = true, target = PolicyTarget.Block)))
        compose.setContent {
            LerNetTheme { InstrumentAppearance(scale.value, true) {
                ExpertScreen(ExpertUiState(ExpertRuntimeState(saved = NetworkPolicy(device = tree)), bundle),
                    remember { SnackbarHostState() }, {}, intents::add, {}, {}, {}, false)
            } }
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
            val geometry = "fontScale=$size% layout=${text.size} paragraph=${text.multiParagraph.width} lineRight=${text.getLineRight(0)} lineBottom=${text.getLineBottom(0)} " +
                "clippedX=${text.didOverflowWidth} clippedY=${text.didOverflowHeight} ellipsis=${text.isLineEllipsized(0)} " +
                "text=${printed.boundsInRoot} chip=${node.boundsInRoot}"
            capture("else-legend-$size")
            File("build/reports/ui/android-else-geometry-$size.txt").writeText(geometry)
            com.google.common.truth.Truth.assertWithMessage(geometry).that(text.getLineRight(0)).isAtMost(text.size.width + .5f)
            com.google.common.truth.Truth.assertWithMessage(geometry).that(text.getLineBottom(0)).isAtMost(text.size.height + .5f)
            com.google.common.truth.Truth.assertWithMessage(geometry).that(text.isLineEllipsized(0)).isFalse()
            val description = node.config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].joinToString()
            assertThat(description).contains(compose.activity.getString(R.string.expert_otherwise_hint))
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
            LerNetTheme { InstrumentAppearance(150, true) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                    BranchSelection(androidx.compose.ui.geometry.Rect(32f, 60f, 248f, 154f),
                        androidx.compose.ui.unit.IntSize(320, 700), "Филиалы", full, null, null,
                        { error("Full condition should open read-only") }, menu, { menu = it },
                        nearby = emptyList(), placement = emptyMap(), positioning = false,
                        setPositioning = { error("Position controls are unavailable in this fixture") }) { }
                }
            } }
        }
        compose.onNodeWithTag("branch-map-actions").performClick()
        compose.onNodeWithTag("branch-full-condition").assertIsDisplayed().performTouchInput { click(center) }
        compose.onNodeWithTag("branch-full-condition-text").assertTextEquals(full)
        capture("branch-full-condition-150", dialog = true)
        compose.onNodeWithText(compose.activity.getString(R.string.expert_close)).performTouchInput { click(center) }
        compose.onNodeWithTag("branch-full-condition-text").assertDoesNotExist()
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
        compose.onNodeWithTag("expert-branch-map").assertIsDisplayed()
        compose.onNodeWithTag("branch-list-open").performClick()
        compose.onNodeWithTag("branch-row:work").assertIsDisplayed().performClick()
        compose.onNodeWithTag("branch-row:access").assertIsDisplayed().performClick()
        compose.onNodeWithTag("branch-row:sso").assertIsDisplayed()
        compose.onNodeWithTag("branch-row:work").assertDoesNotExist()
        capture("branch-list")

        compose.onNodeWithTag("branch-map-open").performClick()
        compose.onNodeWithTag("branch-map-node:access").assertIsDisplayed()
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
        compose.runOnIdle {
            assertThat(changes).isEmpty()
            assertThat(intents).isEmpty()
        }
        capture("branch-map")
        val legend = compose.onNode(hasText("Список") and hasAnyAncestor(hasTestTag("branch-list-open")),
            useUnmergedTree = true).fetchSemanticsNode()
        val printed = mutableListOf<TextLayoutResult>()
        compose.runOnIdle { legend.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(printed) }
        val layout = printed.single()
        assertThat(layout.lineCount).isEqualTo(1)
        com.google.common.truth.Truth.assertWithMessage(
            "Список: face %s, line ends at %s", layout.size, layout.getLineRight(0)
        ).that(layout.getLineRight(0)).isAtMost(layout.size.width + .5f)
        assertThat(layout.isLineEllipsized(0)).isFalse()
        compose.onNodeWithText("Диагностика", useUnmergedTree = true).assertIsDisplayed()

        leaf.performClick()
        compose.onNodeWithTag("branch-map-edit").assertIsDisplayed().performClick()
        val name = compose.onNodeWithText(compose.activity.getString(R.string.expert_rule_title))
        name.assertIsDisplayed()
        capture("branch-editor", dialog = true)
        name.performTextReplacement("Вход в портал")
        compose.onNodeWithTag("expert_rule_save_draft").performClick()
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

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun globalSearchDistinguishesSameTitlesAndPathJumpsAcrossSixtyLevels() {
        val chain = (1..59).map { level ->
            node("level-$level", if (level == 59) "Доступ сотрудников" else "Уровень $level",
                if (level == 1) null else "level-${level - 1}")
        }
        val tree = PolicyTree(PolicyScope.Device, chain + listOf(
            node("employee", "Единый вход", "level-59"),
            node("partners", "Партнёры", order = 1),
            node("partner", "Единый вход", "partners"),
        ))
        openSchema(NetworkPolicy(device = tree))
        compose.onNodeWithTag("branch-workspace-menu").performClick()
        compose.onNodeWithTag("branch-search").performClick()
        val search = compose.onNodeWithTag("branch-search-field")
        search.performTextInput("Единый вход")
        compose.onNodeWithTag("branch-search-result:employee").assertTextContains("Доступ сотрудников", substring = true)
        compose.onNodeWithTag("branch-search-result:partner").assertTextContains("Партнёры", substring = true)
        capture("branch-search", dialog = true)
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

    private fun capture(name: String, dialog: Boolean = false) {
        val file = File("build/reports/ui/android-$name.png")
        file.parentFile?.mkdirs()
        compose.runOnIdle {
            val activity = compose.activity.window.decorView
            val view = if (dialog) WindowInspector.getGlobalWindowViews().last {
                it !== activity && it.visibility == View.VISIBLE && it.width > 0 && it.height > 0
            } else activity
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                bitmap.recycle()
            }
        }
    }
}
