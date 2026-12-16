package app.lernet.ui.routes

import android.app.Application
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import app.lernet.R
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RuleConditions
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class RouteChannelEditingTest : RouteWorkspaceFixture() {
    @Test fun anEmptyBoardIsImmediatelyUsableAndOnlyItsFirstExplicitSaveCreatesRules() = withNamedRoutes(empty = true) { vm, repo ->
        val initial = vm.state.value
        assertThat(initial.saved).isTrue()
        val fallback = initial.nodes.single()
        assertThat(fallback.action).isEqualTo("proxy")
        assertThat(runBlocking { repo.routes.nodes(initial.ownerId) }).isEmpty()
        vm.onIntent(RouteEditorIntent.PinNode(CanvasIds.rule(fallback.id), CanvasPoint(100f, 50f)))
        assertThat(vm.state.value.saved).isFalse()
        assertThat(runBlocking { repo.routes.nodes(initial.ownerId) }).isEmpty()
        vm.onIntent(RouteEditorIntent.Save)
        awaitDatabase { vm.state.value.saved && !vm.state.value.saving }
        assertThat(runBlocking { repo.routes.open(initial.ownerId) }.nodes).containsExactly(fallback)
    }

    @Test fun aligningOnlyClearsTheConfirmedPinsOfThisBoard() = withNamedRoutes { vm, _ ->
        vm.onIntent(RouteEditorIntent.PinNode(CanvasIds.rule("service"), CanvasPoint(100f, 50f)))
        val old = vm.state.value.layout.filterKeys { it.startsWith("pin:") }
        val owner = vm.state.value.ownerId
        vm.onIntent(RouteEditorIntent.PinNode(CanvasIds.pipe("Офис"), CanvasPoint.mounted(91f, 19f, 8f, 0f)))
        val current = vm.state.value
        vm.onIntent(RouteEditorIntent.ClearPins(owner, old))
        vm.onIntent(RouteEditorIntent.ClearPins("other", current.layout.filterKeys { it.startsWith("pin:") }))
        assertThat(vm.state.value).isEqualTo(current)
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme { RouteEditorScreen(state, vm::onIntent, {}) }
        }
        fun tap(name: String) {
            rule.onNodeWithTag(name).assertIsDisplayed().performClick()
            rule.waitForIdle()
        }
        fun offer() {
            tap("branch-workspace-menu")
            rule.onNodeWithText("Масштаб и положение").performClick()
            tap("branch-map-arrange")
            rule.onNodeWithTag("board_align_count").assertTextContains("Закреплено вручную · 2")
        }
        offer()
        captureDialog("android-routes-align")
        tap("board_align_cancel")
        assertThat(vm.state.value.layout.filterKeys { it in old }).isEqualTo(old)
        offer()
        tap("board_align_confirm")
        assertThat(vm.state.value.layout.keys.filter { it.startsWith("pin:") }).isEmpty()
        assertThat(vm.state.value.nodes).isEqualTo(current.nodes)
        assertThat(vm.state.value.saved).isFalse()
    }

    @Test fun cancellingAnIncompleteChildRestoresTheEntireNamedTerminalAndItsPin() = withNamedRoutes { vm, _ ->
        vm.onIntent(RouteEditorIntent.PinNode(CanvasIds.rule("service"), CanvasPoint(100f, 50f)))
        val unchanged = vm.state.value
        vm.onIntent(RouteEditorIntent.AddChild("service"))
        val id = checkNotNull(vm.state.value.editingId)
        val interim = vm.state.value.nodes
        assertThat(interim.single { it.id == "service" }.pipeName).isEmpty()
        assertThat(interim.single { it.parentId == "service" && it.isElseRule() }.pipeName).isEqualTo("Офис")
        vm.onIntent(RouteEditorIntent.DoneEditor)
        assertThat(vm.state.value.editingId).isEqualTo(id)
        assertThat(vm.state.value.fieldErrors).isNotEmpty()
        vm.onIntent(RouteEditorIntent.CloseEditor)
        assertThat(vm.state.value.editingId).isNull()
        assertThat(vm.state.value.nodes).isEqualTo(unchanged.nodes)
        assertThat(vm.state.value.layout).isEqualTo(unchanged.layout)
        assertThat(vm.state.value.saved).isEqualTo(unchanged.saved)
    }

    @Test fun reparentingKeepsTheDestinationFallbackAndPickingTheSameParentKeepsOrder() = withNamedRoutes { vm, _ ->
        val original = vm.state.value
        vm.onIntent(RouteEditorIntent.Reparent("service", null))
        assertThat(vm.state.value).isEqualTo(original)
        vm.onIntent(RouteEditorIntent.Reparent("service", "other"))
        val nested = vm.state.value.nodes
        assertThat(nested.single { it.parentId == "other" && it.isElseRule() }.action).isEqualTo("direct")
        assertThat(nested.single { it.parentId == "other" && !it.isElseRule() }.pipeName).isEqualTo("Офис")
        vm.onIntent(RouteEditorIntent.Reparent("other", "service"))
        assertThat(vm.state.value.nodes).isEqualTo(nested)
    }

    @Test fun anEmptyNamedChannelCannotSilentlyBecomeTheDefaultOnDone() = withNamedRoutes { vm, _ ->
        vm.onIntent(RouteEditorIntent.Edit("other"))
        vm.onIntent(RouteEditorIntent.RequestOutcome("other", OutcomeChoice.NAMED))
        vm.onIntent(RouteEditorIntent.DoneEditor)
        assertThat(vm.state.value.editingId).isEqualTo("other")
        assertThat(vm.state.value.fieldErrors).isNotEmpty()
    }

    @Test fun aDuplicateOfAForkKeepsEachChildAndElseWithIndependentIds() = withNamedRoutes { vm, _ ->
        vm.onIntent(RouteEditorIntent.Reparent("service", "other"))
        val base = vm.state.value.nodes
        vm.onIntent(RouteEditorIntent.Duplicate("other"))
        val copy = checkNotNull(vm.state.value.editingId)
        val branch = vm.state.value.nodes.filter { it.parentId == copy }
        assertThat(branch.map { it.id }).containsNoneIn(base.map { it.id })
        assertThat(branch.map { it.pipeName }).containsExactly("Офис", "")
        assertThat(branch.single { it.isElseRule() }.action).isEqualTo("direct")
    }

    @Test
    @Config(qualifiers = "w320dp-h650dp-mdpi")
    fun aChannelCanBeEditedOneSpaceAtATimeNestedAndCancelledOnANarrowPhone() = withNamedRoutes { vm, repo ->
        val original = vm.state.value
        vm.onIntent(RouteEditorIntent.Edit("service"))
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme {
                InstrumentAppearance(125, true) {
                    RouteEditorScreen(state, vm::onIntent, { error("A sheet leaked its Back event") })
                }
            }
        }
        fun tag(name: String) = rule.onNodeWithTag(name)
        fun tap(name: String) = tag(name).performScrollTo().assertIsDisplayed().performClick()
        fun value() = vm.state.value.nodes.single { it.id == "service" }
        tag("route_channel_name").performScrollTo().performTextReplacement("")
        tag("route_done").performClick()
        tag("route_editor_error").assertTextContains("Назовите", substring = true)
        tag("route_channel_name").performScrollTo().performTextInput("Новый")
        tag("route_channel_name").performTextInput(" ")
        tag("route_channel_name").performTextInput("офис ")
        rule.runOnIdle { assertThat(value().pipeName).isEqualTo("Новый офис ") }
        captureDialog("android-channel-spaces-320")
        tap("route_channel_existing")
        tag("route_channel_option").assertTextContains("Офис").performClick()
        tag("route_channel_name").assertTextContains("Офис")
        tag("route_channel_name").performTextReplacement("Новый офис ")
        tap("route_child")
        tag("route_title").assertIsDisplayed()
        tag("route_done").performClick()
        tag("route_editor_error").assertIsDisplayed()
        captureDialog("android-rule-child-incomplete-320")
        tag("route_cancel").performClick()
        tag("route_undo_stay").performClick()
        tag("route_cancel").performClick()
        tag("route_undo_confirm").performClick()
        tag("route_title").assertTextContains("Работа")
        rule.runOnIdle {
            assertThat(vm.state.value.editingId).isEqualTo("service")
            assertThat(value().pipeName).isEqualTo("Новый офис ")
            assertThat(vm.state.value.nodes).hasSize(original.nodes.size)
        }
        tap("route_parent")
        tag("route_parent:service").assertDoesNotExist()
        tag("route_parent:other").assertIsDisplayed()
        tag("route_parent:more").assertIsDisplayed()
        captureDialog("android-rule-parent-duplicates-320")
        tag("route_parent_search").performTextReplacement("nonsense")
        rule.onNodeWithText("Нет подходящих правил").assertIsDisplayed()
        tag("route_parent_search").performTextReplacement("MORE.example")
        tag("route_parent:other").assertDoesNotExist()
        tag("route_parent:more").performClick()
        rule.runOnIdle { assertThat(value().parentId).isEqualTo("more") }
        tag("route_cancel").performClick()
        captureDialog("android-rule-rollback-320")
        tag("route_undo_confirm").performClick()
        tag("route_done").assertDoesNotExist()
        rule.runOnIdle {
            assertThat(vm.state.value.nodes).isEqualTo(original.nodes)
            assertThat(vm.state.value.saved).isTrue()
            vm.onIntent(RouteEditorIntent.Edit("service"))
        }
        tag("route_channel_name").performScrollTo().performTextReplacement("  Сервер офиса  ")
        tag("route_done").performClick()
        rule.runOnIdle {
            assertThat(value().pipeName).isEqualTo("Сервер офиса")
            vm.onIntent(RouteEditorIntent.Save)
        }
        awaitDatabase { vm.state.value.saved && !vm.state.value.saving }
        assertThat(runBlocking { repo.routes.nodes("main") }.single { it.id == "service" }.pipeName).isEqualTo("Сервер офиса")
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun anOtherwiseCaptionAndAChangedTerminalStayLocalUntilTheChoiceIsConfirmed() = withNamedRoutes { vm, _ ->
        val original = vm.state.value.nodes
        vm.onIntent(RouteEditorIntent.Edit("else"))
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme {
                InstrumentAppearance(125, true) {
                    RouteEditorScreen(state, vm::onIntent, { error("Editor lost its draft") })
                }
            }
        }
        fun tag(name: String) = rule.onNodeWithTag(name)
        fun tap(name: String) = tag(name).assertIsDisplayed().performTouchInput { click(center) }
        fun direct() = tag("route_outcome_direct").performScrollTo().assertIsDisplayed().performClick()
        tag("route_title").performScrollTo().performTextReplacement("Остальной трафик")
        captureDialog("android-route-otherwise-caption")
        tap("route_done")
        rule.runOnIdle {
            assertThat(vm.state.value.nodes.single { it.id == "else" }.title).isEqualTo("Остальной трафик")
            vm.onIntent(RouteEditorIntent.Edit("service"))
        }
        direct()
        tag("route_loss_stay").assertIsDisplayed()
        captureDialog("android-route-disconnect-channel")
        tap("route_loss_stay")
        rule.runOnIdle { assertThat(vm.state.value.nodes.single { it.id == "service" }.pipeName).isEqualTo("Офис") }
        direct()
        tap("route_loss_accept")
        rule.runOnIdle {
            val source = vm.state.value.nodes.single { it.id == "service" }
            assertThat(source.pipeName).isEmpty()
            assertThat(source.action).isEqualTo("direct")
            vm.onIntent(RouteEditorIntent.CancelEditor)
            assertThat(vm.state.value.nodes.single { it.id == "service" }).isEqualTo(original.single { it.id == "service" })
        }
        tag("branch-list-open").performClick()
        tag("branch-workspace-menu").performClick()
        rule.onNodeWithText(rule.activity.getString(R.string.canvas_help)).performScrollTo().performClick()
        captureDialog("android-route-list-guide")
        rule.onNodeWithText(rule.activity.getString(R.string.expert_node_accept)).assertIsDisplayed().performClick()
        tag("branch-row:service").assertExists()
    }

    @Test
    @Config(qualifiers = "w568dp-h320dp-land-xhdpi")
    fun aChangedForkCanStayTogetherOffTheBoardWithItsFallbackAfterSaving() = withNamedRoutes { vm, repo ->
        vm.onIntent(RouteEditorIntent.Reparent("other", "service"))
        vm.onIntent(RouteEditorIntent.Reparent("more", "other"))
        val point = CanvasPoint(335f, 145f)
        vm.onIntent(RouteEditorIntent.PinNode(CanvasIds.rule("more"), point))
        val before = vm.state.value
        val nested = descendants(before.nodes, "service")
        assertThat(nested).hasSize(4)
        vm.onIntent(RouteEditorIntent.Edit("service"))
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme {
                InstrumentAppearance(125, true) {
                    RouteEditorScreen(state, vm::onIntent, {})
                }
            }
        }
        fun tag(name: String) = rule.onNodeWithTag(name)
        rule.onNodeWithText(rule.activity.getString(R.string.route_branch_terminal)).performScrollTo().performClick()
        tag("route_outcome_direct").performScrollTo().performClick()
        val keep = tag("route_keep_branch")
        keep.performScrollTo().assertIsOn()
        captureDialog("android-route-existing-fork-landscape")
        keep.performClick().assertIsOff()
        tag("route_loss_stay").assertIsDisplayed().performTouchInput { click(center) }
        rule.runOnIdle { assertThat(vm.state.value.nodes).isEqualTo(before.nodes) }
        tag("route_outcome_direct").performScrollTo().performClick()
        keep.assertIsOn()
        tag("route_loss_accept").assertIsDisplayed().performTouchInput { click(center) }
        tag("route_done").assertIsDisplayed().performClick()
        val spare = RouteFolders.orphans(vm.state.value.nodes).single()
        val tree = vm.state.value.nodes
        assertThat(spare.title).isEqualTo("Работа")
        assertThat(tree.single { it.id == "service" }.action).isEqualTo("direct")
        assertThat(descendants(tree, spare.id)).isEqualTo(nested)
        assertThat(tree.single { it.parentId == spare.id && it.isElseRule() }.pipeName).isEqualTo("Офис")
        assertThat(tree.single { it.parentId == "other" && it.isElseRule() }.action).isEqualTo("direct")
        assertThat(vm.state.value.layout[CanvasIds.pin(CanvasIds.rule("more"))]).isEqualTo(point)
        rule.runOnIdle { vm.onIntent(RouteEditorIntent.Save) }
        awaitDatabase { !vm.state.value.saving }
        assertThat(vm.state.value.fieldErrors).isEmpty()
        val persisted = runBlocking { repo.routes.nodes("main") }
        assertThat(descendants(persisted, spare.id)).isEqualTo(nested)
        assertThat(RouteFolders.attached(persisted).map { it.id }).containsExactly("service", "else")
    }

    @Test fun changingAForkAndReturningFromTheChildAreOneUndoableEdit() = withNamedRoutes { vm, _ ->
        val original = vm.state.value
        vm.onIntent(RouteEditorIntent.Edit("service"))
        vm.onIntent(RouteEditorIntent.AddChild("service"))
        val child = vm.state.value.nodes.single { it.id == vm.state.value.editingId }
        val conditions = RuleConditions(
            blocks = listOf(
                ConditionBlock(ConditionKind.DOMAIN, listOf("private.example")),
            )
        )
        vm.onIntent(RouteEditorIntent.Update(child.withConditions(conditions)))
        vm.onIntent(RouteEditorIntent.DoneEditor)
        assertThat(vm.state.value.editingId).isEqualTo("service")
        assertThat(vm.state.value.namingNodeId).isNull()
        vm.onIntent(RouteEditorIntent.DoneEditor)
        assertThat(vm.state.value.editingId).isNull()
        val branch = vm.state.value
        assertThat(branch.nodes.single { it.parentId == "service" && it.isElseRule() }.pipeName).isEqualTo("Офис")
        vm.onIntent(RouteEditorIntent.Edit("service"))
        vm.onIntent(RouteEditorIntent.RequestOutcome("service", OutcomeChoice.DIRECT))
        assertThat(vm.state.value.pendingOutcome).isNotNull()
        vm.onIntent(requireNotNull(vm.state.value.question).accept())
        assertThat(vm.state.value.nodes).hasSize(original.nodes.size)
        vm.onIntent(RouteEditorIntent.CancelEditor)
        assertThat(vm.state.value).isEqualTo(branch)
        vm.onIntent(RouteEditorIntent.Duplicate("service"))
        vm.onIntent(RouteEditorIntent.CancelEditor)
        assertThat(vm.state.value).isEqualTo(branch)
        vm.onIntent(RouteEditorIntent.RequestDelete("service"))
        vm.onIntent(requireNotNull(vm.state.value.question).dismiss())
        assertThat(vm.state.value).isEqualTo(branch)
    }

    @Test fun movingAnOrphanIntoItsOwnChildIsRejectedWithoutAnyLoop() = withNamedRoutes { vm, _ ->
        vm.onIntent(RouteEditorIntent.Reparent("service", "other"))
        vm.onIntent(RouteEditorIntent.Detach("other"))
        val detached = vm.state.value
        assertThat(detached.nodes.first { it.id == "other" }.parentId).isEqualTo(RouteFolders.ORPHAN)
        vm.onIntent(RouteEditorIntent.PlaceOrphan("other", "service"))
        assertThat(vm.state.value.nodes).isEqualTo(detached.nodes)
        assertThat(vm.state.value.fieldErrors).isNotEmpty()
        vm.onIntent(RouteEditorIntent.PlaceOrphan("other", null))
        assertThat(vm.state.value.nodes.first { it.id == "other" }.parentId).isNull()
        assertThat(vm.state.value.nodes.first { it.id == "service" }.parentId).isEqualTo("other")
    }

    @Test
    fun aLockedMemberOpensOnlyItsActualFolderAndCannotChangeThePersonalRules() = withNamedRoutes(true) { vm, repo ->
        assertThat(vm.state.value.routesLocked).isTrue()
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme { RouteEditorScreen(state, vm::onIntent, {}) }
        }
        rule.onNodeWithText("Архив", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("routes_save").assertDoesNotExist()
        rule.onNodeWithText(rule.activity.getString(R.string.routes_open_group)).performScrollTo().performClick()
        assertThat(runBlocking { withTimeout(1_000) { vm.events.first() } }).isEqualTo(RouteEditorEvent.OpenOwner("grp_vault"))
        assertThat(runBlocking { repo.routes.ownerForProfile("main") }.first).isEqualTo("grp_vault")
    }

    @Test fun brokenFallbackCanReturnWithoutLosingItsReplacementOrAnyChild() = withNamedRoutes { vm, _ ->
        vm.onIntent(RouteEditorIntent.Reparent("more", "else"))
        val before = vm.state.value.nodes
        val edge = SchemaEdge(SchemaEdgeKind.TREE, CanvasIds.ROOT, CanvasIds.rule("else"))
        vm.onIntent(RouteEditorIntent.RequestBreakEdge(edge))
        assertThat(vm.state.value.confirmEdge).isEqualTo(edge)
        vm.onIntent(requireNotNull(vm.state.value.question).accept())
        val detached = vm.state.value.nodes
        val replacement = detached.single { it.isElseRule() && it.parentId == null }
        assertThat(replacement.id).isNotEqualTo("else")
        assertThat(RouteFolders.attached(detached).none { it.id == "more" }).isTrue()
        vm.onIntent(RouteEditorIntent.PlaceOrphan("else", null, displaced = "missing"))
        assertThat(vm.state.value.nodes).isEqualTo(detached)
        vm.onIntent(RouteEditorIntent.PlaceOrphan("else", null, displaced = replacement.id))
        val after = vm.state.value.nodes
        assertThat(RouteFolders.attached(after)).containsExactlyElementsIn(before)
        assertThat(RouteFolders.orphans(after).single().id).isEqualTo(replacement.id)
        assertThat(after.single { it.id == "more" }.parentId).isEqualTo("else")
    }

    @Test fun aWireCannotSilentlyOverrideARejectionOrAttachAPipeToAFork() = withNamedRoutes { vm, _ ->
        fun join(id: String) = vm.onIntent(RouteEditorIntent.Join(CanvasLink(CanvasIds.rule(id), CanvasIds.pipe("Офис"))))
        val before = vm.state.value
        join("more")
        assertThat(vm.state.value.pendingWire?.before?.action).isEqualTo("block")
        vm.onIntent(requireNotNull(vm.state.value.question).dismiss())
        assertThat(vm.state.value).isEqualTo(before)
        join("other")
        val review = requireNotNull(vm.state.value.question)
        vm.onIntent(RouteEditorIntent.Toggle("other"))
        assertThat(vm.state.value.nodes).isEqualTo(before.nodes)
        vm.onIntent(review.dismiss())
        vm.onIntent(RouteEditorIntent.Toggle("other"))
        val changed = vm.state.value
        vm.onIntent(review.accept())
        assertThat(vm.state.value).isEqualTo(changed)
        assertThat(vm.state.value.nodes.single { it.id == "other" }.action).isEqualTo("direct")
        vm.onIntent(RouteEditorIntent.Reparent("service", "other"))
        val nested = vm.state.value.nodes
        join("other")
        assertThat(vm.state.value.pendingWire).isNull()
        assertThat(vm.state.value.nodes).isEqualTo(nested)
        assertThat(vm.state.value.fieldErrors).isNotEmpty()
        vm.onIntent(RouteEditorIntent.Join(CanvasLink(CanvasIds.rule("other"), CanvasIds.rule("more"))))
        assertThat(vm.state.value.nodes.first { it.id == "more" }.parentId).isEqualTo("other")
        val current = vm.state.value.nodes
        vm.onIntent(RouteEditorIntent.Join(CanvasLink(CanvasIds.rule("more"), CanvasIds.rule("other"))))
        assertThat(vm.state.value.cycleRejected).isTrue()
        assertThat(vm.state.value.nodes).isEqualTo(current)
    }
}
