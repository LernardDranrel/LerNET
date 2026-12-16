package app.lernet.ui.routes

import android.app.Application
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import app.lernet.R
import app.lernet.routing.BoardShift
import app.lernet.routing.RouteStep
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.wireDropTarget
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class RouteWireInteractionTest : RouteWorkspaceFixture() {
    @Test
    @Config(qualifiers = "w1080dp-h808dp-land-mdpi")
    fun aChannelCardCanBeMovedAndWiredByTouchOrByKeyboardWithoutChangingOtherRules() = withNamedRoutes { vm, repo ->
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme { RouteEditorScreen(state, vm::onIntent, {}) }
        }

        val channel = "branch-map-channel:Офис"
        val board = "expert-branch-map"
        tap("branch-map-fit")
        tap(channel)
        tag("channel_source:service").assertIsDisplayed()
        tap("channel_move")
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.pcb_move_right)).performClick()
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.pcb_position_close)).performClick()
        assertThat(vm.state.value.layout["pin:pipe:Офис"]?.shift).isEqualTo(BoardShift(8f, 0f))
        tap("branch-map-node:other")
        checkKeyboardTarget(vm)
        checkTouchDrag(vm, board, channel)
        tap("wire_place")
        tap("pcb-end-wire")
        tag("pcb-wire-source").assertDoesNotExist()
        assertThat(channelSources(vm.state.value.nodes, "Офис").map { it.id }).containsExactly("service", "other")
        tap("routes_save")
        awaitDatabase { !vm.state.value.saving }
        assertThat(vm.state.value.saved).isTrue()
        val persisted = runBlocking { repo.routes.open("main") }
        assertThat(CanvasGraph.decode(persisted.layout)["pin:pipe:Офис"]?.shift).isEqualTo(BoardShift(8f, 0f))
        assertThat(persisted.nodes.first { it.id == "more" }.action).isEqualTo("block")
        assertThat(persisted.nodes.first { it.id == "other" }.pipeName).isEqualTo("Офис")
    }

    @Test
    @Config(qualifiers = "w1080dp-h808dp-land-mdpi")
    fun aTapOnSharedCopperAsksWhichWireAndRemovingAChannelCanBeUndoneSeparately() = withNamedRoutes { vm, repo ->
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme { RouteEditorScreen(state, vm::onIntent, {}) }
        }
        fun bounds(name: String) = tag(name).fetchSemanticsNode().boundsInRoot
        val board = "expert-branch-map"
        val channel = "branch-map-channel:Офис"
        fun tapBoard(x: Float, y: Float) {
            val point = Offset(x, y) - bounds(board).topLeft
            tag(board).performTouchInput { click(point) }
            rule.waitForIdle()
        }
        val original = vm.state.value.nodes
        tap("branch-map-fit")
        tap("branch-map-node:service")
        tap("branch-workspace-menu")
        rule.onNodeWithText("Масштаб и положение").performClick()
        tap("pcb-wire-mode")
        tapBoard(bounds("branch-map-node:service").right + 10f, bounds("branch-map-root").bottom + 6f)
        tag("channel_source:branch:other").assertIsDisplayed()
        tag("channel_source:branch:more").assertIsDisplayed()
        tag("channel_source:branch:service").assertDoesNotExist()
        assertThat(vm.state.value.selectedEdge).isNull()
        captureDialog("android-wire-shared")
        tap("channel_source:branch:more")
        tag("wire_selected_path").assertTextContains("more.example", substring = true)
        val old = requireNotNull(vm.state.value.selectedEdge)
        tap("branch-map-node:other")
        tag("wire_selected_path").assertDoesNotExist()
        rule.runOnIdle { vm.onIntent(RouteEditorIntent.RequestBreakEdge(old, requireSelection = true)) }
        assertThat(vm.state.value.nodes).isEqualTo(original)
        val socket = bounds(channel)
        tapBoard(socket.center.x, socket.top - 4f)
        tag("wire_selected_path").assertTextContains("private.example", substring = true)
        tag("pcb-wire-source").assertDoesNotExist()
        capture("wire-selected", R.string.back)
        tag("pcb-edge-break").assertIsDisplayed().performTouchInput { click() }
        rule.waitForIdle()
        tag("edge_explanation").assertTextContains("private.example", substring = true).assertTextContains("Офис", substring = true)
        tap("edge_stay")
        tap("wire_unselect")
        assertThat(vm.state.value.nodes).isEqualTo(original)
        tap("wire_inputs")
        tap("wire_existing")
        tag("channel_source_query").performTextReplacement("Офис")
        tap("channel_source:pipe:service")
        tap("wire_selected_break")
        tap("edge_confirm")
        assertThat(vm.state.value.nodes.single { it.id == "service" }.pipeName).isEmpty()
        assertThat(vm.state.value.extraPipes).contains("Офис")
        tap("pcb-end-wire")
        tap(channel)
        tap("channel_unused_delete")
        tag(channel).assertDoesNotExist()
        fun undo() = rule.runOnIdle { vm.onIntent(RouteEditorIntent.History(RouteStep.UNDO)) }
        undo()
        tag(channel).assertExists()
        assertThat(vm.state.value.nodes.single { it.id == "service" }.pipeName).isEmpty()
        undo()
        assertThat(vm.state.value.nodes).isEqualTo(original)
        assertThat(runBlocking { repo.routes.nodes("main") }.single { it.id == "service" }.pipeName).isEqualTo("Офис")
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-mdpi")
    fun aShortPhoneShowsTheReplacementBeforeAnyFallbackIsDetached() = withNamedRoutes { vm, _ ->
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme { InstrumentAppearance(125, true) { RouteEditorScreen(state, vm::onIntent, {}) } }
        }
        tap("branch-workspace-menu")
        rule.onNodeWithText("Масштаб и положение").performScrollTo().performClick()
        tap("pcb-wire-mode")
        tap("wire_inputs")
        tap("wire_existing")
        tag("channel_source_query").performTextReplacement("Иначе")
        tap("channel_source:branch:else")
        tag("wire_selected_path").assertTextContains("Иначе", substring = true)
        tap("wire_selected_break")
        tag("edge_explanation").assertTextContains("Весь трафик", substring = true)
            .assertTextContains(rule.activity.getString(R.string.action_proxy), substring = true)
        captureDialog("android-wire-else-320")
        tap("edge_stay")
        assertThat(vm.state.value.saved).isTrue()
    }

    @Test fun anExistingTerminalCanAcceptARuleWithoutDroppingItsChannelAndPins() = withNamedRoutes { vm, _ ->
        val pin = CanvasPoint.mounted(91f, 19f, 8f, 0f)
        vm.onIntent(RouteEditorIntent.PinNode(CanvasIds.pipe("Офис"), pin))
        vm.onIntent(RouteEditorIntent.Join(CanvasLink(CanvasIds.rule("service"), CanvasIds.rule("other"))))
        val after = vm.state.value
        val stored = after.nodes.single { it.parentId == "service" && it.isElseRule() }
        assertThat(stored.pipeName).isEqualTo("Офис")
        assertThat(channelSources(after.nodes, "Офис").single()).isEqualTo(stored)
        assertThat(after.nodes.single { it.id == "service" }.pipeName).isEmpty()
        assertThat(after.nodes.single { it.id == "other" }.parentId).isEqualTo("service")
        assertThat(after.layout.getValue("pin:pipe:Офис")).isEqualTo(pin)
    }

    @Test fun aDragEndsOnTheNearestActualPlateAndAmbiguityCancelsIt() {
        val targets = mapOf(
            "left" to Rect(0f, 0f, 20f, 20f),
            "right" to Rect(26f, 0f, 46f, 20f),
        )
        fun drop(x: Float) = wireDropTarget(targets, Offset(x, 10f), 9f)
        assertThat(drop(19f)).isEqualTo("left")
        assertThat(drop(23f)).isNull()
        assertThat(drop(24f)).isEqualTo("right")
        assertThat(drop(27f)).isEqualTo("right")
        assertThat(drop(65f)).isNull()
    }

    private fun checkKeyboardTarget(vm: RouteEditorViewModel) {
        tap("branch-workspace-menu")
        rule.onNodeWithText("Масштаб и положение").performClick()
        tap("pcb-wire-mode")
        tap("pcb-wire-source")
        tag("pcb-wire-target:rule:else").assertDoesNotExist()
        val target = "pcb-wire-target:pipe:Офис"
        tag(target).assertContentDescriptionContains("Офис", substring = true)
        capture("wire-pads", R.string.back)
        tap(target)
        assertThat(vm.state.value.pendingWire?.before?.id).isEqualTo("other")
        tap("wire_stay")
        tap("wire_inputs")
        tag("wire_inputs_title").assertTextContains("Выход · other.example", substring = true)
        captureDialog("android-wire-keyboard")
        tap("channel_source:pipe:Офис")
        assertThat(vm.state.value.pendingWire?.before?.id).isEqualTo("other")
        tap("wire_stay")
    }

    private fun checkTouchDrag(vm: RouteEditorViewModel, board: String, channel: String) {
        fun spot(name: String) = tag(name).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
        val target = "pcb-wire-target:pipe:Офис"
        val screen = tag(board).fetchSemanticsNode().boundsInRoot
        val from = spot("pcb-wire-source") - screen.topLeft
        val face = tag(channel).fetchSemanticsNode().boundsInRoot
        val end = Offset(face.left + 2f, face.center.y) - screen.topLeft
        fun startDrag() {
            tag(board).performTouchInput {
                val start = from + Offset(13f, -3f)
                down(start)
                moveTo((start + end) / 2f, 85)
            }
        }
        startDrag()
        capture("wire-dragging", R.string.back)
        tag("pcb-wire-moving").assertExists()
        assertThat(vm.state.value.pendingWire).isNull()
        tag(board).performTouchInput { cancel() }
        rule.waitForIdle()
        assertThat(vm.state.value.pendingWire).isNull()
        tag(target).assertDoesNotExist()
        tag("pcb-wire-moving").assertDoesNotExist()
        assertThat(vm.state.value.nodes.single { it.id == "other" }.pipeName).isNotEqualTo("Офис")
        startDrag()
        tag(board).performTouchInput { moveTo(end, 120) }
        capture("wire-over-channel", R.string.back)
        tag("pcb-wire-preview:pipe:Офис").assertContentDescriptionContains("Офис", substring = true)
        assertThat(vm.state.value.pendingWire).isNull()
        tag(board).performTouchInput {
            up()
        }
        rule.waitForIdle()
        tag("pcb-wire-preview:pipe:Офис").assertDoesNotExist()
        assertThat(vm.state.value.pendingWire?.before?.id).isEqualTo("other")
    }

    private fun tag(name: String) = rule.onNodeWithTag(name)
    private fun tap(name: String) {
        tag(name).assertIsDisplayed().performClick()
        rule.waitForIdle()
    }
}
