package app.lernet.ui.routes

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import app.lernet.R
import app.lernet.config.transfer.TransferRule
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RouteStep
import app.lernet.routing.RouteSteps
import app.lernet.routing.RuleConditions
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.expert.AppModeTabs
import app.lernet.ui.nav.LocalWorkspaceSpace
import app.lernet.ui.nav.WorkspaceSpace
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class RouteEditorWorkspaceTest : RouteWorkspaceFixture() {
    @Test fun installedAppSearchKeepsTheSameViewportWhenNothingMatches() {
        rule.setContent {
            var selected by remember { mutableStateOf(emptyList<String>()) }
            LerNetTheme { AppSelectionField(selected) { selected = it } }
        }
        rule.onNodeWithText(rule.activity.getString(R.string.rule_pick_app)).performClick()
        val id = rule.activity.packageName
        rule.waitUntil(6000) { rule.onAllNodesWithText(id).fetchSemanticsNodes().isNotEmpty() }
        val done = rule.onNodeWithText(rule.activity.getString(R.string.done))
        val original = done.fetchSemanticsNode().boundsInWindow
        rule.onNode(hasSetTextAction()).performTextReplacement("no.such.package.fixture")
        rule.onNodeWithText(rule.activity.getString(R.string.search_profiles_empty)).assertIsDisplayed()
        assertThat(done.fetchSemanticsNode().boundsInWindow).isEqualTo(original)
        rule.onNode(hasSetTextAction()).performTextClearance()
        rule.onNodeWithText(id).assertIsDisplayed()
        assertThat(done.fetchSemanticsNode().boundsInWindow).isEqualTo(original)
    }

    @Test
    @Config(qualifiers = "w720dp-h320dp-land-mdpi")
    fun onAShortBoardTheSaveKeyBelongsToTheHeaderAndTheBackKeyNeverDiscardsSilently() {
        val sent = mutableListOf<RouteEditorIntent>()
        var back = 0
        rule.setContent {
            LerNetTheme {
                CompositionLocalProvider(LocalWorkspaceSpace provides WorkspaceSpace(short = true)) {
                    RouteEditorScreen(
                        RouteEditorUiState("standalone", "Схема для командировки", loading = false),
                        { sent.add(it) }, { back++ }
                    )
                }
            }
        }
        val save = rule.onNodeWithTag("routes_save").assertIsDisplayed()
        val menu = rule.onNodeWithTag("branch-workspace-menu").assertIsDisplayed()
        assertThat(save.fetchSemanticsNode().boundsInRoot.center.y)
            .isWithin(3f).of(menu.fetchSemanticsNode().boundsInRoot.center.y)
        capture("routes-landscape-dirty-720", R.string.back)
        rule.onNodeWithTag("pcb-first-rule").assertIsDisplayed().performClick()
        assertThat(sent.last()).isEqualTo(RouteEditorIntent.AddChild(null))
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.back)).performClick()
        rule.onNodeWithTag("routes_stay").performClick()
        assertThat(back).isEqualTo(0)
        save.performClick()
        assertThat(sent.last()).isEqualTo(RouteEditorIntent.Save)
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.back)).performClick()
        rule.onNodeWithTag("routes_discard").performClick()
        assertThat(back).isEqualTo(1)
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aWholeNestedEditIsOneStepAndUndoNeverCommitsToStorage() = withNamedRoutes { vm, repo ->
        val original = vm.state.value
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    RouteEditorScreen(state, vm::onIntent, {})
                }
            }
        }
        fun tap(name: String) = rule.onNodeWithTag(name).assertIsDisplayed().assertIsEnabled().performTouchInput { click(center) }
        fun command(intent: RouteEditorIntent) = rule.runOnIdle { vm.onIntent(intent) }
        command(RouteEditorIntent.Edit("service"))
        command(RouteEditorIntent.AddChild("service"))
        val child = vm.state.value.nodes.single { it.id == vm.state.value.editingId }
        val conditions = RuleConditions(
            blocks = listOf(
                ConditionBlock(ConditionKind.DOMAIN, listOf("private.example")),
            )
        )
        command(RouteEditorIntent.Update(child.withConditions(conditions)))
        command(RouteEditorIntent.Update(vm.state.value.nodes.single { it.id == child.id }.copy(title = "Работа")))
        command(RouteEditorIntent.DoneEditor)
        command(RouteEditorIntent.DoneEditor)
        val edited = vm.state.value
        assertThat(edited.steps).isEqualTo(RouteSteps(1, 0))
        capture("routes-history-edit-150", R.string.back)
        tap("branch-list-open")
        rule.onNodeWithTag("branch-row:service").performScrollTo().performClick()
        rule.onNodeWithTag("branch-row:" + child.id).assertExists()
        tap("branch-map-open")
        tap("routes_undo")
        rule.onNodeWithTag("branch-map-node:service").assertExists()
        assertThat(vm.state.value.nodes).isEqualTo(original.nodes)
        assertThat(vm.state.value.saved).isTrue()
        rule.onNodeWithTag("routes_save").assertDoesNotExist()
        rule.onNodeWithTag("routes_undo").assertIsNotEnabled()
        capture("routes-history-undo-150", R.string.back)
        command(RouteEditorIntent.Edit("other"))
        command(RouteEditorIntent.Update(original.nodes.single { it.id == "other" }.copy(title = "Отмена")))
        command(RouteEditorIntent.History(RouteStep.REDO))
        assertThat(vm.state.value.editingId).isEqualTo("other")
        command(RouteEditorIntent.CancelEditor)
        tap("routes_redo")
        assertThat(vm.state.value.nodes).isEqualTo(edited.nodes)
        assertThat(vm.state.value.saved).isFalse()
        assertThat(runBlocking { repo.routes.nodes("main") }.map { it.id }).containsExactlyElementsIn(original.nodes.map { it.id })
        val pin = CanvasPoint(128f, 90f)
        command(RouteEditorIntent.PinNode(CanvasIds.rule(child.id), pin))
        tap("routes_undo")
        assertThat(vm.state.value.layout).isEqualTo(edited.layout)
        command(RouteEditorIntent.Toggle("other"))
        assertThat(vm.state.value.steps.redo).isEqualTo(0)
        tap("routes_save")
        awaitDatabase { vm.state.value.saved && !vm.state.value.saving }
        assertThat(vm.state.value.steps.available).isFalse()
        val saved = runBlocking { repo.routes.nodes("main") }
        assertThat(saved.single { it.id == child.id }.parentId).isEqualTo("service")
        assertThat(saved.single { it.id == "other" }.enabled).isFalse()
    }

    @Test
    @Config(qualifiers = "w720dp-h320dp-land-mdpi")
    fun aShortBoardKeepsUndoAndRedoInTheMenuWithoutConsumingTheCanvas() = withNamedRoutes { vm, _ ->
        vm.onIntent(RouteEditorIntent.Toggle("other"))
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme {
                CompositionLocalProvider(LocalWorkspaceSpace provides WorkspaceSpace(short = true)) {
                    RouteEditorScreen(state, vm::onIntent, {})
                }
            }
        }
        fun tap(tag: String) = rule.onNodeWithTag(tag).assertIsDisplayed().assertIsEnabled().performClick()
        rule.onNodeWithTag("routes_undo").assertDoesNotExist()
        tap("branch-workspace-menu")
        tap("routes_undo")
        assertThat(vm.state.value.saved).isTrue()
        tap("branch-workspace-menu")
        tap("routes_redo")
        assertThat(vm.state.value.saved).isFalse()
        rule.onNodeWithTag("routes_save").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h720dp-mdpi")
    fun aTransferredProcessRuleKeepsItsWindowsPathAndCountryChoicesAfterSavingOnThePhone() {
        val transferred = TransferRule(
            "service", "main", sortIndex = 0, action = "proxy", title = "Работа", pipeName = "Офис",
            processes = listOf("Mail.exe"), geoip = listOf("de")
        )
        withNamedRoutes(transferred = transferred) { vm, repo ->
            rule.setContent {
                val state by vm.state.collectAsState()
                LerNetTheme { RouteEditorScreen(state, vm::onIntent, {}) }
            }
            rule.runOnIdle { vm.onIntent(RouteEditorIntent.Edit("service")) }
            fun tag(key: String) = rule.onNodeWithTag(key)
            fun tap(key: String) = tag(key).performScrollTo().assertIsEnabled().performClick()
            rule.onNodeWithText("На Android ветка не выполняется", substring = true).performScrollTo().assertIsDisplayed()
            val editor = requireNotNull(ShadowDialog.getLatestDialog())
            tap("pattern_add")
            val path = "C:\\Tools\\My client, 2.exe"
            tag("pattern_input").performTextReplacement(path)
            tag("pattern_apply").assertIsNotEnabled()
            tap("pattern_path_true")
            tag("pattern_apply").assertIsEnabled()
            captureDialog("android-windows-process-path")
            tag("pattern_apply").performClick()
            tap("country_open")
            tag("country_query").performTextReplacement("нидерланды")
            tag("country_item_nl").assertIsDisplayed().performClick()
            tag("country_apply").performClick()
            tap("rule_add_condition")
            tag("rule_add_PRIVATE").performClick()
            tap("country_!private")
            tag("country_!private").assertIsSelected()
            captureDialog("android-windows-rule-private", editor)
            tag("route_done").performClick()
            rule.waitForIdle()
            assertThat(vm.state.value.fieldErrors).isEmpty()
            assertThat(vm.state.value.editingId).isNull()
            tag("routes_save").performClick()
            awaitDatabase { vm.state.value.saved && !vm.state.value.saving }
            val restored = runBlocking { repo.routes.nodes("main") }.single { it.id == "service" }.shownConditions()
            fun block(kind: ConditionKind) = restored.blocks.single { it.kind == kind }
            assertThat(block(ConditionKind.PROCESS).values).containsExactly("Mail.exe", path).inOrder()
            assertThat(block(ConditionKind.PROCESS).processFiles).isTrue()
            assertThat(block(ConditionKind.GEOIP).values).containsExactly("de", "nl")
            assertThat(block(ConditionKind.PRIVATE).values).containsExactly("!private")
        }
    }

    @Test
    fun modeTabsNavigateOnlyAfterAnExplicitTap() {
        var vpnVisits = 0
        var expertVisits = 0
        rule.setContent {
            var expert by remember { mutableStateOf(false) }
            LerNetTheme {
                AppModeTabs(
                    expert,
                    onVpn = {
                        vpnVisits++
                        expert = false
                    },
                    onExpert = {
                        expertVisits++
                        expert = true
                    },
                )
            }
        }
        rule.runOnIdle {
            assertThat(vpnVisits).isEqualTo(0)
            assertThat(expertVisits).isEqualTo(0)
        }
        rule.onNodeWithText(rule.activity.getString(R.string.expert_tab_vpn)).assertIsSelected()
        rule.onNodeWithText(rule.activity.getString(R.string.expert_tab_expert)).assertIsDisplayed().performClick().assertIsSelected()
        rule.onNodeWithText(rule.activity.getString(R.string.expert_tab_expert)).assertIsSelected()
        rule.runOnIdle {
            assertThat(vpnVisits).isEqualTo(0)
            assertThat(expertVisits).isEqualTo(1)
        }
    }
}
