package app.lernet.ui.routes

import android.app.Application
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.lernet.R
import app.lernet.routing.RouteElse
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
class RouteConfirmationTest : RouteWorkspaceFixture() {
    @Test fun missingOtherwiseCanBeRepairedWithoutRewritingTheOtherRulesOrSaving() = withNamedRoutes { vm, _ ->
        val original = vm.state.value
        val body = original.nodes.filterNot { it.isElseRule() }
        var state by mutableStateOf(
            original.copy(
                nodes = body,
                fieldErrors = listOf("root: ${RouteElse.MISSING}")
            )
        )
        rule.setContent {
            LerNetTheme {
                RouteEditorScreen(state, { intent ->
                    if (intent == RouteEditorIntent.RepairElse) state = state.repairElse { "fallback" }
                }, {})
            }
        }
        val repair = rule.onNodeWithText(rule.activity.getString(R.string.else_repair))
        repair.performScrollTo().assertIsDisplayed()
        capture("routes-repair-otherwise", R.string.back)
        repair.performClick()
        rule.waitForIdle()
        assertThat(state.fieldErrors).isEmpty()
        assertThat(state.saved).isFalse()
        assertThat(state.nodes.filterNot { it.isElseRule() }).isEqualTo(body)
        assertThat(state.nodes.single { it.isElseRule() }.id).isEqualTo("fallback")
        assertThat(state.nodes.single { it.isElseRule() }.sortIndex).isEqualTo(body.size)
        assertThat(vm.state.value).isEqualTo(original)
        repair.assertDoesNotExist()
        rule.runOnIdle { state = state.copy(fieldErrors = listOf(RouteElse.EXTRA)) }
        rule.onNodeWithText(rule.activity.getString(R.string.else_err_extra)).assertIsDisplayed()
        repair.assertDoesNotExist()
    }

    @Test fun anOldConfirmationCannotDeleteAnotherRuleOrApproveAnotherWire() = withNamedRoutes { vm, _ ->
        fun editAndDelete(id: String) {
            vm.onIntent(RouteEditorIntent.Edit(id))
            vm.onIntent(RouteEditorIntent.RequestDelete(id))
            assertThat(vm.state.value.confirmDeleteId).isEqualTo(id)
        }
        editAndDelete("service")
        val previousDelete = requireNotNull(vm.state.value.question).accept()
        val previousDismiss = requireNotNull(vm.state.value.question).dismiss()
        vm.onIntent(previousDismiss)
        vm.onIntent(RouteEditorIntent.CancelEditor)
        editAndDelete("other")
        val latestDelete = vm.state.value
        vm.onIntent(previousDelete)
        vm.onIntent(previousDismiss)
        assertThat(vm.state.value).isEqualTo(latestDelete)
        vm.onIntent(requireNotNull(vm.state.value.question).dismiss())
        vm.onIntent(RouteEditorIntent.CancelEditor)

        fun review(id: String) {
            vm.onIntent(RouteEditorIntent.Join(CanvasLink(CanvasIds.rule(id), CanvasIds.pipe("Офис"))))
            assertThat(vm.state.value.pendingWire?.before?.id).isEqualTo(id)
        }
        review("more")
        val previousWire = requireNotNull(vm.state.value.question).accept()
        vm.onIntent(requireNotNull(vm.state.value.question).dismiss())
        review("other")
        val latestWire = vm.state.value
        vm.onIntent(previousWire)
        vm.onIntent(RouteEditorIntent.Edit("more"))
        assertThat(vm.state.value).isEqualTo(latestWire)
        vm.onIntent(requireNotNull(vm.state.value.question).accept())
        assertThat(vm.state.value.nodes.single { it.id == "other" }.pipeName).isEqualTo("Офис")
        assertThat(vm.state.value.nodes.single { it.id == "more" }.action).isEqualTo("block")
    }

    @Test fun reopeningTheSameWireDoesNotReuseItsPreviousAnswer() = withNamedRoutes { vm, _ ->
        val join = RouteEditorIntent.Join(CanvasLink(CanvasIds.rule("other"), CanvasIds.pipe("Офис")))
        vm.onIntent(join)
        val old = requireNotNull(vm.state.value.question).accept()
        vm.onIntent(requireNotNull(vm.state.value.question).dismiss())
        vm.onIntent(join)
        val reopened = vm.state.value
        assertThat(reopened.pendingWire).isNotNull()
        vm.onIntent(old)
        assertThat(vm.state.value).isEqualTo(reopened)
    }

    @Test fun aRepairForAnAlreadyValidBoardIsInert() = withNamedRoutes { vm, _ ->
        val initial = vm.state.value
        assertThat(initial.saved).isTrue()
        vm.onIntent(RouteEditorIntent.RepairElse)
        assertThat(vm.state.value).isEqualTo(initial)
    }

    @Test fun aSecondTapBehindAQuestionCannotChangeItsTargetOrTheNextAnswer() = withNamedRoutes { vm, _ ->
        vm.onIntent(RouteEditorIntent.Edit("service"))
        vm.onIntent(RouteEditorIntent.RequestOutcome("service", OutcomeChoice.DIRECT))
        val asked = vm.state.value
        assertThat(asked.pendingOutcome).isNotNull()
        vm.onIntent(RouteEditorIntent.Toggle("other"))
        vm.onIntent(RouteEditorIntent.RequestOutcome("more", OutcomeChoice.AUTO))
        assertThat(vm.state.value).isEqualTo(asked)
        vm.onIntent(requireNotNull(vm.state.value.question).dismiss())
        vm.onIntent(RouteEditorIntent.CancelEditor)
        vm.onIntent(RouteEditorIntent.Edit("service"))
        vm.onIntent(RouteEditorIntent.RequestDelete("service"))
        val deleting = vm.state.value
        assertThat(deleting.confirmDeleteId).isEqualTo("service")
        vm.onIntent(RouteEditorIntent.RequestDelete("other"))
        vm.onIntent(RouteEditorIntent.Duplicate("more"))
        assertThat(vm.state.value).isEqualTo(deleting)
        vm.onIntent(requireNotNull(vm.state.value.question).accept())
        assertThat(vm.state.value.nodes.map { it.id }).containsExactly("other", "more", "else")
    }

    @Test fun channelChangesRequireDeliberateConfirmationAndTheSourceOpensItsRule() = withNamedRoutes { vm, repo ->
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme { RouteEditorScreen(state, vm::onIntent, {}) }
        }

        fun intent(action: RouteEditorIntent) = rule.runOnIdle { vm.onIntent(action) }
        val link = CanvasLink(CanvasIds.rule("other"), CanvasIds.pipe("Офис"))
        val edge = SchemaEdge(SchemaEdgeKind.PIPE, link.fromId, link.toId)
        tag("branch-workspace-menu").performClick()
        rule.onNodeWithText(rule.activity.getString(R.string.canvas_help)).performClick()
        rule.onNodeWithText(rule.activity.getString(R.string.done)).performScrollTo().performClick()
        tag("branch-list-open").performClick()
        intent(RouteEditorIntent.Join(link))
        tag("wire_stay").performClick()
        assertThat(vm.state.value.saved).isTrue()
        intent(RouteEditorIntent.Join(link))
        tag("wire_confirmation").assertTextContains("Выход · other.example", substring = true)
        captureDialog("android-channel-join-confirm")
        tag("wire_place").performClick()
        rule.runOnIdle {
            assertThat(vm.state.value.nodes.single { it.id == "other" }.action).isEqualTo("proxy")
            assertThat(CanvasGraph.namedPipeLinks(vm.state.value.nodes)).contains(link)
        }
        tag("branch-options:service").performScrollTo().performClick()
        tag("branch-channel").performScrollTo().performClick()
        tag("channel_source:other").assertIsDisplayed()
        captureDialog("android-channel-two-sources")
        tag("channel_source:other").performClick()
        tag("route_title").assertTextContains("Выход")
        tag("route_done").performClick()
        intent(RouteEditorIntent.RequestBreakEdge(edge))
        tag("edge_stay").performClick()
        assertThat(CanvasGraph.namedPipeLinks(vm.state.value.nodes)).contains(link)
        intent(RouteEditorIntent.RequestBreakEdge(edge))
        captureDialog("android-channel-unlink")
        tag("edge_confirm").performClick()
        assertThat(CanvasGraph.namedPipeLinks(vm.state.value.nodes)).doesNotContain(link)
        moveDetachedService(vm)
        intent(RouteEditorIntent.RequestBreakEdge(SchemaEdge(SchemaEdgeKind.TREE, CanvasIds.ROOT, CanvasIds.rule("else"))))
        replaceFallback(vm)
        tag("routes_save").performClick()
        awaitDatabase { !vm.state.value.saving }
        assertThat(vm.state.value.fieldErrors).isEmpty()
        assertThat(vm.state.value.saved).isTrue()
        val persisted = runBlocking { repo.routes.nodes("main") }
        assertThat(persisted.single { it.id == "service" }.parentId).isEqualTo("more")
        assertThat(persisted.single { it.id == "other" }.pipeName).isEmpty()
        assertThat(persisted.single { it.id == "other" }.action).isEqualTo("proxy")
    }

    private fun moveDetachedService(vm: RouteEditorViewModel) {
        tag("branch-options:service").performScrollTo().performClick()
        tag("route_detach").performScrollTo().performClick()
        tag("branch-row:service").assertDoesNotExist()
        tag("detached_open").performClick()
        tag("detached:service").assertIsDisplayed()
        captureDialog("android-detached-list")
        tag("detached:service").performClick()
        tag("detached_place").assertIsDisplayed()
        val placement = rule.runOnUiThread { requireNotNull(ShadowDialog.getLatestDialog()) }
        tag("route_parent").performScrollTo().performClick()
        tag("route_parent:more").performClick()
        rule.onNodeWithTag("route_parent_detail", useUnmergedTree = true).assertTextContains("more.example", substring = true)
        captureDialog("android-detached-review", placement)
        tag("detached_place").performClick()
        rule.runOnIdle {
            assertThat(vm.state.value.nodes.single { it.id == "service" }.parentId).isEqualTo("more")
            assertThat(vm.state.value.nodes.single { it.parentId == "more" && it.isElseRule() }.action).isEqualTo("block")
        }
        tag("detached_open").assertDoesNotExist()
    }

    private fun replaceFallback(vm: RouteEditorViewModel) {
        tag("edge_confirm").performClick()
        tag("detached_open").performClick()
        tag("detached:else").performClick()
        tag("detached_detail").assertTextContains("Прежнее", substring = true)
        captureDialog("android-detached-replace-else")
        tag("detached_place").performClick()
        val spare = RouteFolders.orphans(vm.state.value.nodes).single()
        assertThat(spare.id).isNotEqualTo("else")
        tag("detached_open").performClick()
        tag("detached:" + spare.id).performClick()
        tag("detached_delete").performScrollTo().performClick()
        tag("route_delete_confirm").performClick()
        tag("detached_open").assertDoesNotExist()
    }

    private fun tag(name: String) = rule.onNodeWithTag(name)
}
