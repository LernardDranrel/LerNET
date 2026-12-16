package app.lernet.ui.expert

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import app.lernet.R
import app.lernet.config.transfer.TransferGroup
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertConnectionObservation
import app.lernet.engine.policy.ExpertExitKey
import app.lernet.engine.policy.ExpertExitState
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.FlowInspection
import app.lernet.engine.policy.TunIdentity
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.routes.BoardPixelsPerUnit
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
class ExpertExitNavigationTest : ExpertNavigationFixture() {
    @Test
    @Config(qualifiers = "w320dp-h750dp-xhdpi")
    fun aLargeFolderOnlyComposesVisibleCassettesAndFiltersTheFavoriteBeforeChangingTheDraft() {
        val members = (1..600).map { office.copy(id = "s$it", name = "Кассета $it") }
        val folder = TransferGroup("work", "Редакция", members.map { it.id }, autoSwap = true)
        val library = bundle.copy(groups = listOf(folder), profiles = members)
        val before = NetworkPolicy()
        val runtime = ExpertRuntimeState(
            saved = before,
            exits = listOf(
                ExpertExitState(ExpertExitKey("s600", folderId = "work"), ExitPhase.SLEEPING),
            )
        )
        compose.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    Box(Modifier.fillMaxSize().instrumentDesk()) {
                        ExpertExits(runtime, library, intents::add)
                    }
                }
            }
        }
        val search = compose.onNodeWithTag("expert_exit_find")
        search.performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("expert_config_row_s600").assertDoesNotExist()
        capture("expert-exits-600-large")
        search.performTextReplacement("нет такого")
        compose.onNodeWithText("Нет конфигов или папок с таким названием").performScrollTo().assertIsDisplayed()
        search.performScrollTo().performTextReplacement("600")
        compose.onNodeWithTag("expert_folder_header_work").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("expert_config_row_s600").performScrollTo().assertIsDisplayed()
        capture("expert-exit-filter-large")
        compose.onNodeWithTag("expert_config_row_s1").assertDoesNotExist()
        compose.onNodeWithTag("expert_sleeping_only").performScrollTo().performClick()
        search.performScrollTo().performTextReplacement("")
        compose.onNodeWithTag("expert_config_row_s600").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("expert_config_row_s1").assertDoesNotExist()
        compose.onNodeWithTag("expert_folder_settings_work").performScrollTo().performClick()
        compose.onNodeWithTag("expert_folder_preferred_pick").performScrollTo().performClick()
        compose.onNodeWithTag("expert_preferred_search").performTextReplacement("599")
        compose.onNodeWithTag("expert_prefer_s599").assertIsDisplayed()
        capture("expert-preferred-search-large", dialog = true)
        compose.runOnIdle { assertThat(intents).isEmpty() }
        compose.onNodeWithTag("expert_prefer_s599").performClick()
        compose.runOnIdle {
            val edit = intents.single() as ExpertIntent.EditChecked
            assertThat(edit.base).isEqualTo(before)
            assertThat(edit.policy.folderPolicies.single().preferredProfileId).isEqualTo("s599")
        }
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

    @OptIn(ExperimentalTestApi::class)
    @Test
    @Config(qualifiers = "w390dp-h844dp-mdpi")
    fun miniatureCanAimDuringDragAndReturnFromTheKeyboardWithoutChangingAnyModules() {
        val tree = PolicyTree(PolicyScope.Device, (1..5).map { node("n$it", "Ветка $it", order = it) })
        openSchema(NetworkPolicy(device = tree))
        compose.onNodeWithTag("branch-map-fit").performClick()
        val board = compose.onNodeWithTag("expert-branch-map")
        fun scale() = board.fetchSemanticsNode().config[BoardPixelsPerUnit]
        val mini = compose.onNodeWithTag("branch-map-overview").assertIsDisplayed()
        val fitted = scale()
        val cards = (1..5).map { compose.onNodeWithTag("branch-map-node:n$it") }
        fun centers() = cards.map { runCatching { it.fetchSemanticsNode().boundsInRoot.center.x }.getOrNull() }
        mini.performTouchInput {
            down(Offset(width * .36f, center.y))
            moveTo(Offset(width * .58f, center.y))
        }
        val held = centers()
        assertThat(scale()).isGreaterThan(fitted)
        assertThat(held.any { it != null }).isTrue()
        capture("overview-drag")
        mini.performTouchInput {
            moveTo(Offset(width * .25f, center.y))
            up()
        }
        val aimed = centers()
        assertThat(aimed).isNotEqualTo(held)
        mini.performSemanticsAction(SemanticsActions.RequestFocus)
        mini.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        assertThat(centers()).isNotEqualTo(aimed)
        mini.performKeyInput { pressKey(Key.Enter) }
        assertThat(scale()).isWithin(.01f).of(fitted)
        cards.forEach { it.assertIsDisplayed() }
        capture("overview-fit")
        compose.runOnIdle { assertThat(intents).isEmpty() }
    }

    @Test
    fun coldPanelCountsLibraryCassettesAndOpensThoseCassettesAfterTheChannelsWereViewed() {
        val library = bundle.copy(profiles = listOf(office, office.copy(id = "reserve", name = "Запас")))
        val cold = ExpertRuntimeState(saved = NetworkPolicy())
        val runtime = mutableStateOf(cold)
        val scale = mutableStateOf(100)
        compose.setContent {
            LerNetTheme {
                InstrumentAppearance(scale.value, true) {
                    ExpertScreen(
                        ExpertUiState(runtime.value, library),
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
        val tile = compose.onNodeWithTag("expert_tile_exits")
        tile.performScrollTo().assertTextContains("2 всего", substring = true)
        capture("expert-library-total")
        compose.onNodeWithText("Выходы готовы", substring = true).assertDoesNotExist()
        compose.runOnIdle {
            runtime.value = runtime.value.copy(
                phase = ExpertSessionPhase.RUNNING, desiredEnabled = true,
                exits = listOf(
                    ExpertExitState(ExpertExitKey("office"), ExitPhase.READY),
                    ExpertExitState(ExpertExitKey("reserve"), ExitPhase.SLEEPING),
                    ExpertExitState(ExpertExitKey("office", "backup-channel"), ExitPhase.FAILED),
                )
            )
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
    @Config(qualifiers = "w360dp-h720dp-xhdpi")
    fun aChannelCanBeAddedFromTheCatalogWithTheExactSelectedOwner() {
        val members = (1..120).map { office.copy(id = "s$it", name = "Кассета $it") }
        val folder = TransferGroup("work", "Редакция", members.map { it.id }, autoSwap = true)
        val library = bundle.copy(groups = listOf(folder), profiles = members)
        val state = mutableStateOf(ExpertRuntimeState(saved = NetworkPolicy()))
        compose.setContent {
            LerNetTheme {
                ExpertExits(
                    state.value,
                    library,
                    intents::add,
                    edits = ExpertWorkspaceEdits(
                        onSaveDraft = { before, next ->
                            assertThat(before).isEqualTo(state.value.draft)
                            state.value = state.value.copy(draft = next)
                            null
                        },
                    ),
                )
            }
        }
        val channels = compose.activity.getString(R.string.expert_channels_heading)
        compose.onNode(hasText(channels) and hasAnyAncestor(hasTestTag("expert_exits_segments")))
            .performScrollTo().performClick()
        compose.onNodeWithTag("expert_channel_add").performScrollTo().performClick()
        compose.onNodeWithTag("expert_scope_search").performTextReplacement("no match")
        compose.onNodeWithText("Нет подходящих схем").assertIsDisplayed()
        compose.onNodeWithTag("expert_scope_search").performTextReplacement("Кассета 120")
        capture("expert-channel-owner-search", dialog = true)
        compose.onNodeWithTag("expert_scope_profile_s120").performClick()
        compose.onNodeWithTag("expert_channel_name").performScrollTo().performTextReplacement("Переговоры")
        compose.onNodeWithTag("expert_channel_save").performClick()
        compose.waitUntil(5_000) { state.value.draft.channels.isNotEmpty() }
        val wire = state.value.draft.channels.single()
        assertThat(wire.owner).isEqualTo(PolicyScope.Profile("s120"))
        assertThat(wire.target).isEqualTo(PolicyTarget.CurrentExit)
        compose.onNodeWithTag("expert_channel_row_" + wire.id).performScrollTo().assertIsDisplayed()
        assertThat(intents).isEmpty()
    }

    @Test
    @Config(qualifiers = "w360dp-h720dp-xhdpi")
    fun anExitWithFiveHundredFlowsOpensItsOwnHistoryAndCannotSleepWithTraffic() {
        val key = ExpertExitKey(office.id)
        val source = ExpertExitState(key, ExitPhase.READY, latencyMs = 28, activeFlows = 1)
        val owner = TunIdentity("studio")
        val rows = (1..500).map { index ->
            ExpertConnectionObservation(
                index.toString(), application = "Связь",
                protocol = "tcp", destination = "service-$index.example", destinationPort = 443, decision = "В туннель",
                active = index == 500, exit = key, identity = owner, startedAtMs = index * 1000L,
                inspection = FlowInspection("YQ==", payloadAvailable = true)
            )
        }
        val state = mutableStateOf(
            ExpertRuntimeState(
                saved = NetworkPolicy(), phase = ExpertSessionPhase.RUNNING,
                tun = owner, exits = listOf(source), connections = rows, connectionHistoryTruncated = true
            )
        )
        var selected: ExpertConnectionObservation? = null
        compose.setContent {
            LerNetTheme {
                ExpertExits(
                    state.value,
                    bundle,
                    intents::add,
                    links = ExpertExitLinks(
                        onSimulate = { flow, historical ->
                            assertThat(historical).isTrue()
                            selected = flow
                        },
                    ),
                )
            }
        }
        fun tap(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()
        tap("expert_config_row_office")
        compose.onNodeWithTag("exit_sleep").performScrollTo().assertIsNotEnabled()
        tap("expert_exit_details")
        compose.onNodeWithTag("exit_sleep").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("exit_history").performScrollTo().assertTextContains("500", substring = true)
        capture("expert-exit-live", dialog = true)
        tap("exit_history")
        compose.onNodeWithTag("flow_history_item_0").assertTextContains("service-500.example:443")
        compose.onNodeWithTag("flow_history_item_499").assertDoesNotExist()
        compose.onNodeWithTag("flow_history_search").performTextReplacement("service-1.")
        capture("expert-exit-history", dialog = true)
        compose.onNodeWithTag("flow_history_item_0").assertTextContains("service-1.example:443").performClick()
        compose.onNodeWithText("Показать путь").performScrollTo().performClick()
        compose.runOnIdle {
            assertThat(selected?.id).isEqualTo("1")
            assertThat(selected?.inspection).isNull()
            state.value = state.value.copy(exits = listOf(source.copy(activeFlows = 0)))
        }
        tap("expert_config_row_office")
        tap("exit_sleep")
        compose.runOnIdle { assertThat(intents).containsExactly(ExpertIntent.SleepExit(key)) }
        compose.runOnIdle { state.value = state.value.copy(exits = listOf(source.copy(activeFlows = 0, phase = ExitPhase.DEGRADED))) }
        tap("exit_wake")
        compose.runOnIdle { assertThat(intents.last()).isEqualTo(ExpertIntent.WakeExit(key)) }
    }
}
