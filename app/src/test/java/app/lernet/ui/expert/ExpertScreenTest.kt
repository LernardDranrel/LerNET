package app.lernet.ui.expert

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.policy.ExternalExitKind
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.routing.BoardShift
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.DestinationRedirect
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpertScreenTest : ExpertScreenFixture() {
    @Test fun onlyOpaqueHandlesLeaveTheViewModelAndAnotherProcessCannotRecoverThem() {
        val phrase = "private-policy-fixture"
        val policy = NetworkPolicy(
            device = PolicyTree(
                PolicyScope.Device,
                List(2_000) {
                    PolicyNode("$phrase-$it")
                }
            )
        )
        var memory = ExpertFormMemory()
        var registry = SaveableStateRegistry(null) { it is String }
        val mounted = mutableStateOf(true)
        lateinit var draft: MutableState<NetworkPolicy?>
        lateinit var destination: MutableState<String>
        rule.setContent {
            if (mounted.value) {
                CompositionLocalProvider(
                    LocalSaveableStateRegistry provides registry
                ) {
                    draft = memory.rememberField<NetworkPolicy?>("owner") { null }
                    destination = memory.rememberField { "" }
                }
            }
        }
        fun rotate(newProcess: Boolean = false) {
            rule.runOnIdle {
                val saved = registry.performSave()
                assertThat(saved.values.flatten()).hasSize(2)
                assertThat(saved.toString().length).isLessThan(256)
                assertThat(saved.toString()).doesNotContain(phrase)
                if (newProcess) memory = ExpertFormMemory()
                registry = SaveableStateRegistry(saved) { it is String }
                mounted.value = false
            }
            rule.runOnIdle {
                mounted.value = true
            }
        }
        rule.runOnIdle {
            draft.value = policy
            destination.value = phrase
        }
        rotate()
        rule.runOnIdle {
            assertThat(draft.value).isSameInstanceAs(policy)
            assertThat(destination.value).isEqualTo(phrase)
        }
        rotate(newProcess = true)
        rule.runOnIdle {
            assertThat(draft.value).isNull()
            assertThat(destination.value).isEmpty()
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h360dp-xxhdpi")
    fun compactSchemaKeepsItsRootVisibleInSmallRemainingViewport() {
        rule.setContent {
            FixtureTheme {
                Box(Modifier.fillMaxWidth().height(360.dp)) {
                    ExpertSchema(
                        ExpertUiState(ExpertRuntimeState(saved = NetworkPolicy()), bundle), {}, Modifier.height(360.dp)
                    )
                }
            }
        }
        rule.onNodeWithTag("expert-branch-map").assertIsDisplayed()
        rule.onNodeWithTag("branch-map-fit").assertIsDisplayed().performClick()
        rule.onNodeWithTag("branch-map-root").assertIsDisplayed()
        rule.onNodeWithTag("branch-list-open").assertIsDisplayed()
        capture("android-expert-schema-compact.png")
        rule.onNodeWithTag("branch-workspace-menu").assertIsDisplayed().performClick()
        rule.onNodeWithTag("branch-search").assertIsDisplayed()
        capture("android-expert-schema-options.png", dialog = true)
    }

    @Test
    fun browsingExpertDoesNotEnableTrafficAndStartupCanBeCancelled() {
        var starts = 0
        val commands = mutableListOf<ExpertIntent>()
        val runtime = ExpertRuntimeState(saved = NetworkPolicy(), phase = ExpertSessionPhase.STARTING)
        rule.setContent {
            FixtureTheme {
                ExpertScreen(
                    ExpertUiState(runtime, bundle),
                    remember { SnackbarHostState() },
                    navigation = ExpertNavigation(onVpn = {}),
                    session = ExpertSessionActions(
                        onIntent = commands::add,
                        onStart = { starts++ },
                        onExport = {},
                        onAndroidSettings = {},
                        permissionDenied = false,
                    ),
                )
            }
        }
        // v2 texts: plain words instead of "TUN".
        rule.onAllNodesWithText("Включаем…").onFirst().assertExists()
        capture("android-expert-overview.png")
        rule.onNodeWithText("Отменить запуск").performScrollTo().performClick()
        rule.runOnIdle {
            assertThat(starts).isEqualTo(0)
            assertThat(commands).containsExactly(ExpertIntent.Stop)
        }
    }

    @Test
    fun pultOpensTheSelectedDeviceRuleWithoutStartingTheNetwork() {
        val node = PolicyNode(
            "office", title = "Внутренние сайты",
            conditions = RuleConditions(
                blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("office.example")))
            )
        )
        val policy = NetworkPolicy().let { it.copy(device = it.device.copy(nodes = listOf(node))) }
        val runtime = ExpertRuntimeState(saved = policy)
        val commands = mutableListOf<ExpertIntent>()
        rule.setContent {
            FixtureTheme {
                ExpertScreen(
                    ExpertUiState(runtime, bundle),
                    remember { SnackbarHostState() },
                    navigation = ExpertNavigation(onVpn = {}),
                    session = ExpertSessionActions(
                        onIntent = commands::add,
                        onStart = { error("Просмотр не запускает сеанс") },
                        onExport = {},
                        onAndroidSettings = {},
                        permissionDenied = false,
                    ),
                )
            }
        }
        rule.onNodeWithTag("pult_rule_office").performScrollTo()
        capture("android-pult-device-rules.png")
        rule.onNodeWithTag("pult_rule_office").performClick()
        rule.onNodeWithTag("expert_rule_save_draft").assertExists()
        rule.onAllNodesWithText("Внутренние сайты", substring = true).onFirst().assertExists()
        rule.runOnIdle { assertThat(commands).isEmpty() }
    }

    @Test
    fun ruleCanBeCommittedWithVisibleCheckWithoutKeyboardDone() {
        var committed: PolicyNode? = null
        // Since the «ИНАЧЕ» model a new rule needs a condition (an empty one is the otherwise branch).
        val node = PolicyNode(
            "new-rule",
            conditions = RuleConditions(
                blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("example.com")))
            )
        )
        rule.setContent {
            FixtureTheme {
                ExpertRuleEditor(
                    node,
                    PolicyScope.Device,
                    bundle,
                    NetworkPolicy(),
                    { next, _ ->
                        committed = next
                        null
                    },
                    {}
                )
            }
        }
        rule.onNodeWithTag("expert_rule_save_draft").assertIsDisplayed().performClick()
        rule.waitUntil(5_000) { committed != null }
        rule.runOnIdle { assertThat(committed?.id).isEqualTo("new-rule") }
        capture("android-expert-rule-editor.png", dialog = true)
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aPortOnlyRedirectIsExplicitAndCanBeRemovedFromOtherwise() {
        val answered = mutableListOf<PolicyNode>()
        val node = PolicyNode("tail", otherwise = true)
        val policy = NetworkPolicy(device = PolicyTree(PolicyScope.Device, listOf(node)))
        rule.setContent {
            FixtureTheme {
                ExpertRuleEditor(node, PolicyScope.Device, bundle, policy, { next, _ ->
                    answered += next
                    null
                }, {})
            }
        }
        val toggle = rule.onNodeWithTag("redirect_enabled")
        val save = rule.onNodeWithTag("expert_rule_save_draft")
        toggle.performScrollTo().performClick().assertIsOn()
        save.assertIsDisplayed().performClick()
        rule.onAllNodesWithText("Укажите адрес или порт назначения.").onFirst().assertExists()
        val field = rule.onNodeWithContentDescription("Новый порт")
        field.performScrollTo().performTextReplacement("443")
        field.performTextReplacement("100000")
        save.performClick()
        rule.runOnIdle { assertThat(answered).isEmpty() }
        field.performTextReplacement("8443")
        rule.onNodeWithTag("redirect_reset").performScrollTo()
        capture("android-expert-redirect-port.png", dialog = true)
        save.performClick()
        rule.waitUntil(5_000) { answered.isNotEmpty() }
        rule.runOnIdle {
            assertThat(answered.single().redirect).isEqualTo(DestinationRedirect(port = 8443))
        }
        rule.onNodeWithTag("redirect_reset").performScrollTo().performClick()
        save.performClick()
        rule.waitUntil(5_000) { answered.size == 2 }
        rule.runOnIdle {
            assertThat(answered.last().redirect).isNull()
            assertThat(answered).hasSize(2)
        }
    }

    @Test fun changesInTheExpertWorkspaceCanBeSearchedAndInspectedWithoutApplyingAnything() {
        val profile = ExternalExitProfiles.build(ExternalExitRequest(ExternalExitKind.SOCKS5, "Север", "127.0.0.1", 1080))
        val nodes = (1..9).map { number ->
            PolicyNode(
                "test-$number", sortIndex = number - 1, title = "Работа $number",
                conditions = host("test-$number.example"), target = PolicyTarget.Direct
            )
        }
        val model = ExpertRuntimeState(
            saved = NetworkPolicy(),
            draft = NetworkPolicy(device = PolicyTree(PolicyScope.Device, nodes, PolicyTarget.Block))
        )
        val library = bundle.copy(profiles = listOf(profile))
        val actions = mutableListOf<ExpertIntent>()
        rule.setContent { FixtureTheme { ExpertSchema(ExpertUiState(model, library), actions::add, Modifier.height(510.dp)) } }
        fun tap(tag: String) = rule.onNodeWithTag(tag).assertIsDisplayed().performClick()
        tap("expert_schema_changes")
        capture("android-expert-draft-actions.png", true)
        rule.onNodeWithTag("expert_review_changes").performScrollTo().performClick()
        rule.waitUntil(10_000) {
            rule.onAllNodesWithTag("expert_review_search").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("expert_review_search").performScrollTo().performTextReplacement("Работа 9")
        rule.onNodeWithTag("review_change_0").assertTextContains("Работа 9", substring = true)
        rule.onNodeWithTag("review_change_1").assertDoesNotExist()
        capture("android-expert-review-search.png", true)
        tap("expert_review_close")
        rule.onNodeWithText(rule.activity.getString(R.string.expert_node_accept)).performClick()
        tap("branch-workspace-menu")
        rule.onNodeWithTag("branch-transfer").performScrollTo().performClick()
        rule.onNodeWithTag("scheme-copy").performScrollTo().assertIsEnabled().performClick()
        rule.onNodeWithTag("scheme_search").performTextReplacement("Север")
        rule.onNode(
            hasText("Север", substring = true) and hasClickAction() and
                !hasSetTextAction()
        ).assertIsDisplayed()
        capture("android-expert-scheme-source.png", true)
        tap("scheme_back")
        tap("scheme_back")
        rule.runOnIdle { assertThat(actions).isEmpty() }
    }

    @Test fun anAlignmentConfirmationCannotDiscardAnotherManualPlacement() {
        val key = PolicyCanvasKeys.node("work")
        val node = PolicyNode(
            "work", title = "Работа",
            conditions = RuleConditions(
                blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("work.example")))
            )
        )
        val tree = mutableStateOf(
            PolicyTree(
                PolicyScope.Device, listOf(node),
                positions = mapOf(key to PolicyCanvasPoint(100f, 180f))
            )
        )
        val commands = mutableListOf<ExpertIntent>()
        rule.setContent {
            FixtureTheme {
                ExpertSchema(
                    ExpertUiState(ExpertRuntimeState(saved = NetworkPolicy(device = tree.value)), bundle),
                    { commands += it }, Modifier.height(460.dp)
                )
            }
        }
        fun tap(name: String) = rule.onNodeWithTag(name).assertIsDisplayed().performClick()
        fun offer() {
            tap("branch-workspace-menu")
            rule.onNodeWithText("Масштаб и положение").performClick()
            tap("branch-map-arrange")
            rule.onNodeWithTag("board_align_count").assertTextContains("Закреплено вручную · 1")
        }
        offer()
        rule.runOnIdle { tree.value = tree.value.copy(positions = mapOf(key to PolicyCanvasPoint(115f, 180f))) }
        rule.onNodeWithTag("board_align_changed").assertIsDisplayed()
        rule.onNodeWithTag("board_align_confirm").assertIsNotEnabled()
        tap("board_align_cancel")
        rule.runOnIdle { assertThat(commands).isEmpty() }
        offer()
        tap("board_align_confirm")
        rule.runOnIdle { assertThat(commands).containsExactly(ExpertIntent.UpdateLayout(PolicyScope.Device, clear = true)) }
    }

    @Test
    @Config(qualifiers = "w390dp-h460dp-xxhdpi")
    fun heldSwipeKeepsThePartInPlaceAndOnlyTheArrowCommitsItsPosition() {
        // A last rule without conditions is shown as the legacy «ИНАЧЕ» branch, so the fixture needs a condition.
        val node = PolicyNode(
            "drag", title = "Мой сайт",
            conditions = RuleConditions(
                blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("example.com")))
            )
        )
        val tree = PolicyTree(
            PolicyScope.Device, listOf(node),
            positions = mapOf(
                PolicyCanvasKeys.node(node.id) to PolicyCanvasPoint(100f, 180f)
            )
        )
        val commands = mutableListOf<ExpertIntent>()
        rule.setContent {
            FixtureTheme {
                ExpertSchema(
                    ExpertUiState(ExpertRuntimeState(saved = NetworkPolicy(device = tree)), bundle),
                    { commands += it }, Modifier.height(460.dp),
                )
            }
        }
        val component = rule.onNodeWithTag("branch-map-node:" + node.id)
        component.performTouchInput {
            down(center)
            advanceEventTime(700)
            moveBy(Offset(60f, 30f))
            moveBy(Offset(60f, 30f))
            up()
        }
        rule.runOnIdle { assertThat(commands).isEmpty() }
        component.performClick()
        rule.onNodeWithTag("branch-map-actions").performClick()
        rule.onNodeWithTag("pcb-position-open").performClick()
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.pcb_move_left)).performClick()
        rule.runOnIdle {
            assertThat(commands).containsExactly(
                ExpertIntent.UpdateLayout(
                    PolicyScope.Device,
                    mapOf(PolicyCanvasKeys.node(node.id) to PolicyCanvasPoint(92f, 180f, BoardShift(56f, 37f))),
                )
            )
        }
        capture("android-expert-graph.png")
    }

    @Test
    fun failedExpertOffersExplicitStopToClearDesiredSessionBeforeRecovery() {
        val commands = mutableListOf<ExpertIntent>()
        var starts = 0
        rule.setContent {
            FixtureTheme {
                ExpertScreen(
                    ExpertUiState(ExpertRuntimeState(saved = NetworkPolicy(), phase = ExpertSessionPhase.FAILED), bundle),
                    remember { SnackbarHostState() },
                    navigation = ExpertNavigation(onVpn = {}),
                    session = ExpertSessionActions(
                        onIntent = commands::add,
                        onStart = { starts++ },
                        onExport = {},
                        onAndroidSettings = {},
                        permissionDenied = false,
                    ),
                )
            }
        }
        rule.onNodeWithText("Остановить").performScrollTo().performClick()
        rule.runOnIdle {
            assertThat(commands).containsExactly(ExpertIntent.Stop)
            assertThat(starts).isEqualTo(0)
        }
    }
}
