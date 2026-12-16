package app.lernet.ui.expert

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.lernet.R
import app.lernet.config.transfer.TransferGroup
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.UnavailableFallback
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpertWiringNavigationTest : ExpertNavigationFixture() {
    @Test
    @Config(qualifiers = "w360dp-h720dp-mdpi")
    fun testAPacketFromTheBoardThroughASelectedNetworkCountryAndChannelThenClearItsResult() {
        val scope = PolicyScope.Device
        val network = ConnectionNetworkSelector("wifi", ssid = "Офис")
        val rule = node("work", "Офис").copy(
            conditions = RuleConditions(
                blocks = listOf(
                    ConditionBlock(ConditionKind.CONNECTION_NETWORK, connection = network),
                    ConditionBlock(ConditionKind.GEOIP, listOf("de")),
                )
            ),
            target = PolicyTarget.Channel("out")
        )
        val tree = PolicyTree(scope, listOf(rule), defaultTarget = PolicyTarget.Block)
        openSchema(
            NetworkPolicy(
                device = tree,
                channels = listOf(
                    PolicyChannel("out", "Сотрудники", scope, PolicyTarget.Profile("office"))
                )
            )
        )
        fun launch() {
            compose.onNodeWithTag("branch-workspace-menu").performClick()
            compose.onNodeWithTag("pcb-probe-open").performClick()
        }
        launch()
        compose.onNodeWithTag("pcb-probe-destination").performTextReplacement("login.example:443")
        compose.onNodeWithTag("pcb-probe-options").performClick()
        compose.onNodeWithTag("pcb-probe-network").performScrollTo().performClick()
        compose.onNode(hasText("Wi-Fi · Офис") and hasAnyAncestor(hasTestTag("choice_list"))).performClick()
        compose.onNodeWithTag("pcb-probe-country").performScrollTo().performClick()
        compose.onNodeWithTag("choice_search").performTextReplacement("DE")
        compose.onNodeWithTag("choice:DE").assertTextContains("Германия · DE").performClick()
        compose.onNodeWithTag("pcb-probe-country").assertTextContains("Страна назначения · Германия · DE").performClick()
        compose.onNodeWithTag("choice:DE").assertIsSelected().assertIsDisplayed().performClick()
        compose.onNodeWithTag("pcb-probe-network").performScrollTo().performClick()
        compose.onNodeWithTag("choice:0").assertIsSelected().assertTextContains("Офис", substring = true).performClick()
        capture("board-packet-properties", dialog = true)
        compose.onNodeWithTag("pcb-probe-run").performClick()
        compose.waitUntil(8_000) { compose.onAllNodesWithTag("pcb-probe-readout").fetchSemanticsNodes().isNotEmpty() }
        val led = compose.onNodeWithTag("pcb-probe-readout").assertIsDisplayed()
        led.assertTextContains("Сотрудники", substring = true).assertTextContains("Москва · офис", substring = true)
        capture("board-packet-route")
        led.performClick()
        compose.onNodeWithTag("route_decision_summary").assertTextContains("login.example:443", substring = true)
            .assertTextContains("Канал «Сотрудники» → Кассета «Москва · офис»", substring = true)
        capture("board-packet-decision", dialog = true)
        compose.onNodeWithTag("route_decision_close").performClick()
        launch()
        compose.onNodeWithTag("pcb-series-clear").performScrollTo().performClick()
        compose.onNodeWithTag("pcb-probe-destination").assertTextContains("")
        compose.onNodeWithText("Отмена").performClick()
        led.assertDoesNotExist()
        compose.runOnIdle { assertThat(intents).isEmpty() }
    }

    @Test
    @Config(qualifiers = "w320dp-h670dp-mdpi")
    fun aChannelCanLeadIntoTheNextSchemeAndBackToTheExactNestedRuleWithoutAnEdit() {
        val scope = PolicyScope.Profile(office.id)
        val parent = node("group", "Работа")
        val branch = node("call", "Переговоры", parent.id).copy(target = PolicyTarget.Channel("line"))
        val channel = PolicyChannel(
            "line", "Офис", PolicyScope.Device, PolicyTarget.Profile(office.id, routeScope = scope)
        )
        openSchema(
            NetworkPolicy(
                device = PolicyTree(PolicyScope.Device, listOf(parent, branch)),
                trees = listOf(PolicyTree(scope, listOf(node("files", "Обмен файлами")), defaultTarget = PolicyTarget.CurrentExit)),
                channels = listOf(channel)
            )
        )
        fun tap(tag: String) = compose.onNodeWithTag(tag).assertIsDisplayed().performClick()
        tap("branch-list-open")
        tap("branch-row:group")
        fun visit() {
            tap("branch-options:call")
            compose.onNodeWithTag("branch-channel").assertIsDisplayed()
            compose.onNodeWithTag("branch-scheme-open").performScrollTo().performClick()
            compose.onNodeWithTag("expert_schema_scope").assertTextContains(office.name, substring = true)
            compose.onNodeWithTag("branch-row:files").assertIsDisplayed()
            compose.onNodeWithTag("branch-row:call").assertDoesNotExist()
        }
        visit()
        capture("expert-scheme-child-320")
        tap("branch-scheme-back")
        compose.onNodeWithTag("branch-row:call").assertIsSelected().assertIsDisplayed()
        capture("expert-scheme-parent-320")
        visit()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("branch-row:call").assertIsSelected().assertIsDisplayed()
        tap("branch-list-back")
        compose.onNodeWithTag("branch-row:group").assertIsDisplayed()
        compose.onNodeWithTag("branch-scheme-back").assertDoesNotExist()
        // The identical nested rule can also be opened from an expanded root list.
        visit()
        tap("branch-scheme-back")
        compose.onNodeWithTag("branch-list-back").assertDoesNotExist()
        compose.onNodeWithTag("branch-row:group").assertIsDisplayed()
        compose.onNodeWithTag("branch-row:call").assertIsDisplayed().assertIsSelected()
        compose.runOnIdle { assertThat(intents).isEmpty() }
    }

    @Test
    @Config(qualifiers = "w360dp-h720dp-mdpi")
    fun aBranchRemovalNamesTheWholeSubtreeAndCannotBeReusedWhileSavingOrAfterReplacement() {
        val scope = PolicyScope.Device
        val root = node("work", "Работа и доступ к закупкам")
        val branches = listOf(
            root, node("erp", "Учёт", root.id), node("doc", "Накладные", "erp"),
            node("other", "Оставить", order = 1)
        )
        val policy = NetworkPolicy(device = PolicyTree(scope, branches))
        val current = mutableStateOf(ExpertRuntimeState(saved = policy))
        val release = CompletableDeferred<Unit>()
        var attempts = 0
        compose.setContent {
            LerNetTheme {
                InstrumentAppearance(125, true) {
                    ExpertSchema(
                        ExpertUiState(current.value, bundle), intents::add, Modifier.fillMaxSize(),
                        onSaveDraft = { before, after ->
                            assertThat(before).isEqualTo(policy)
                            assertThat(after.device.nodes.map { it.id }).containsExactly("other")
                            attempts++
                            if (attempts == 1) throw IOException("never shown to the user")
                            release.await()
                            current.value = current.value.copy(draft = after)
                            null
                        }
                    )
                }
            }
        }
        compose.onNodeWithTag("branch-list-open").performClick()
        fun remove() {
            compose.onNodeWithTag("branch-options:work").performClick()
            compose.onNodeWithTag("expert_delete_branch").performScrollTo().performClick()
            compose.onNodeWithTag("expert_delete_name").assertTextEquals(root.title)
        }
        remove()
        compose.onNodeWithText(compose.activity.getString(R.string.expert_delete_children, 2)).assertIsDisplayed()
        capture("expert-branch-delete", dialog = true)
        compose.runOnIdle {
            current.value = current.value.copy(
                draft = policy.copy(
                    device = policy.device.copy(
                        nodes = listOf(root.copy(title = "После импорта"))
                    )
                )
            )
        }
        compose.onNodeWithTag("expert_delete_confirm").assertIsNotEnabled()
        compose.onNodeWithTag("expert_delete_cancel").performClick()
        compose.runOnIdle {
            assertThat(attempts).isEqualTo(0)
            current.value = ExpertRuntimeState(saved = policy)
        }
        remove()
        compose.onNodeWithTag("expert_delete_confirm").performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.expert_storage_error)).performScrollTo().assertIsDisplayed()
        capture("expert-branch-delete-error", dialog = true)
        compose.onNodeWithTag("expert_delete_confirm").performClick()
        compose.onNodeWithTag("expert_delete_cancel").assertIsNotEnabled()
        compose.onNodeWithTag("expert_delete_confirm").assertIsNotEnabled()
        compose.runOnIdle { release.complete(Unit) }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("expert_delete_confirm").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("branch-row:work").assertDoesNotExist()
        compose.onNodeWithTag("branch-row:other").assertIsDisplayed()
        compose.runOnIdle {
            assertThat(attempts).isEqualTo(2)
            assertThat(current.value.saved).isEqualTo(policy)
            assertThat(intents).isEmpty()
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-mdpi")
    fun walkingIncomingChannelsAllowsBackThenJumpToTheOriginalRuleInAnotherScope() {
        val first = PolicyScope.Device
        val officeScope = PolicyScope.Profile(office.id)
        val link = PolicyChannel("main", "Связь", first, PolicyTarget.Block)
        val hop = PolicyChannel("hop", "Переговоры", first, PolicyTarget.Channel(link.id))
        val home = node("home", "Служебное").copy(target = PolicyTarget.Channel(link.id))
        val input = node("call", "Связь с диспетчером").copy(target = PolicyTarget.Channel(hop.id))
        openSchema(
            NetworkPolicy(
                device = PolicyTree(first, listOf(home)), trees = listOf(PolicyTree(officeScope, listOf(input))),
                channels = listOf(link, hop)
            )
        )
        compose.onNodeWithTag("expert_schema_scope").performClick()
        compose.onNodeWithTag("expert_scope_profile_office").performClick()
        compose.onNodeWithTag("expert_schema_scope").assertTextContains(office.name, substring = true).performClick()
        compose.onNodeWithTag("expert_scope_device").performClick()
        compose.onNodeWithTag("branch-list-open").performClick()
        compose.onNodeWithTag("branch-options:home").performClick()
        compose.onNodeWithTag("branch-channel").performClick()
        compose.onNodeWithTag("expert_channel_title").assertTextContains(link.name, substring = true)
        capture("expert-channel-inputs", dialog = true)
        compose.onNodeWithTag("channel_source:1").assertTextContains(hop.name, substring = true).performClick()
        compose.onNodeWithTag("expert_channel_title").assertTextContains(hop.name, substring = true)
        capture("expert-channel-chain", dialog = true)
        compose.onNodeWithTag("expert_channel_up").performClick()
        compose.onNodeWithTag("expert_channel_title").assertTextContains(link.name, substring = true)
        compose.onNodeWithTag("channel_source:1").performClick()
        compose.onNodeWithTag("channel_source:0").assertTextContains(input.title, substring = true).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.expert_rule_title))
            .assertIsDisplayed().assertTextContains(input.title)
        compose.onNodeWithTag("expert_rule_save_draft").assertIsDisplayed()
        capture("expert-channel-source", dialog = true)
        compose.runOnIdle { assertThat(intents).isEmpty() }
    }

    @Test
    @Config(qualifiers = "w360dp-h705dp-mdpi")
    fun choosingAChildTreePreservesTheExitAndItsFallbackAndHidesReturnLoops() {
        val folder = TransferGroup("news", "Редакция", listOf(office.id))
        val library = bundle.copy(groups = listOf(folder))
        val work = PolicyScope.Profile(office.id)
        val news = PolicyScope.Folder(folder.id)
        val direct = UnavailableFallback.DIRECT
        var target by mutableStateOf<PolicyTarget>(PolicyTarget.Profile(office.id, routeScope = work, fallback = direct))
        var scope by mutableStateOf<PolicyScope>(PolicyScope.Device)
        var guarded by mutableStateOf(false)
        compose.setContent {
            LerNetTheme {
                InstrumentAppearance(125, true) {
                    Column(
                        Modifier
                            .verticalScroll(rememberScrollState())
                    ) {
                        ExpertTargetSelector(target, scope, library, NetworkPolicy(), guarded) { target = it }
                    }
                }
            }
        }
        fun tap(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()
        tap("expert_subtree")
        compose.onNodeWithTag("expert_subtree_profile").assertIsSelected()
        capture("expert-target-profile-tree", dialog = true)
        tap("expert_subtree_folder")
        compose.runOnIdle {
            assertThat(target).isEqualTo(PolicyTarget.Profile(office.id, routeScope = news, fallback = direct))
            scope = work
        }
        tap("expert_subtree")
        compose.onAllNodesWithTag("expert_subtree_profile").assertCountEquals(0)
        compose.onNodeWithText(compose.activity.getString(R.string.expert_tree_cycle_explanation)).assertIsDisplayed()
        capture("expert-target-avoid-loop", dialog = true)
        tap("expert_subtree_none")
        compose.runOnIdle {
            assertThat((target as PolicyTarget.Profile).routeScope).isNull()
            guarded = true
        }
        tap("expert_fallback_fix")
        compose.runOnIdle {
            assertThat((target as PolicyTarget.Profile).fallback).isEqualTo(UnavailableFallback.BLOCK)
            target = PolicyTarget.Folder(folder.id, routeScope = news)
            scope = PolicyScope.Device
        }
        tap("expert_subtree_clear")
        compose.runOnIdle { assertThat((target as PolicyTarget.Folder).routeScope).isNull() }
        tap("expert_target")
        compose.onNodeWithTag("patch_port:0").assertIsNotEnabled()
        capture("expert-target-protected-patch", dialog = true)
        compose.onNodeWithTag("patch_close").performClick()
        compose.runOnIdle { guarded = false }
        tap("expert_fallback_DIRECT")
        compose.runOnIdle { assertThat((target as PolicyTarget.Folder).fallback).isEqualTo(direct) }
    }
}
