package app.lernet.ui.expert

import android.app.Application
import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntSize
import app.lernet.R
import app.lernet.config.transfer.ArchiveContents
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.ConnectionState
import app.lernet.engine.EngineCleanup
import app.lernet.engine.RunMode
import app.lernet.engine.SimpleModeOrigin
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertConnectionObservation
import app.lernet.engine.policy.ExpertExitKey
import app.lernet.engine.policy.ExpertExitState
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.FlowInspection
import app.lernet.engine.policy.TunIdentity
import app.lernet.review.recordFrame
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.RouteTree
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.UnavailableFallback
import app.lernet.ui.controls.ArchiveExportDialog
import app.lernet.ui.controls.DetachedBranches
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.PolicyReviewKey
import app.lernet.ui.controls.RouteParent
import app.lernet.ui.controls.WorkspaceExportDialog
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.launchSystemActivity
import app.lernet.ui.routes.BoardPixelsPerUnit
import app.lernet.ui.routes.BranchSelection
import app.lernet.ui.routes.RuleBranchIndex
import app.lernet.ui.routes.RuleBranchSearch
import app.lernet.ui.theme.LerNetTheme
import app.lernet.vpn.expert.AndroidExpertEnvironmentState
import app.lernet.vpn.expert.AndroidVpnLockdown
import app.lernet.vpn.expert.AndroidVpnUse
import com.google.common.truth.Truth
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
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
    private val office = TransferProfile(
        "office", "Москва · офис", "VLESS",
        listOf(TransferOutbound("main", "proxy", "vless", """{"type":"vless","server":"office.example","server_port":443}""")), "main"
    )
    private val bundle = TransferBundle(scope = "all", groups = emptyList(), profiles = listOf(office), rules = emptyList())

    private fun node(id: String, title: String, parent: String? = null, order: Int = 0, domain: String = "*.corp.example") =
        PolicyNode(
            id, parentId = parent, sortIndex = order, title = title,
            conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf(domain))))
        )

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
                        ExpertUiState(runtime.value, library), remember { SnackbarHostState() },
                        {}, intents::add, {}, {}, {}, false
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
                ExpertExits(state.value, library, intents::add, onSaveDraft = { before, next ->
                    assertThat(before).isEqualTo(state.value.draft)
                    state.value = state.value.copy(draft = next)
                    null
                })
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
                ExpertExits(state.value, bundle, intents::add, onSimulate = { flow, historical ->
                    assertThat(historical).isTrue()
                    selected = flow
                })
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

    @Test
    fun fallbackHasOneWholeLegendAtNormalAndLargeType() {
        val scale = mutableStateOf(100)
        val tree = PolicyTree(PolicyScope.Device, listOf(PolicyNode("else", otherwise = true, target = PolicyTarget.Block)))
        compose.setContent {
            LerNetTheme {
                InstrumentAppearance(scale.value, true) {
                    ExpertScreen(
                        ExpertUiState(ExpertRuntimeState(saved = NetworkPolicy(device = tree)), bundle),
                        remember { SnackbarHostState() }, {}, intents::add, {}, {}, {}, false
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
                            Rect(32f, 60f, 248f, 154f),
                            IntSize(320, 700), "Филиалы", full, null, null,
                            { error("Full condition should open read-only") }, menu, { menu = it },
                            nearby = emptyList(), placement = emptyMap(), positioning = false,
                            setPositioning = { error("Position controls are unavailable in this fixture") }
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

    private fun startOrigin() = SimpleModeOrigin(
        4L, office.id, "main", RunMode.FULL_VPN,
        ConnectionState.CONNECTED, EngineCleanup.NONE, 45L
    )

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-mdpi")
    fun aShortPhoneCanReviewTheExactHandoverAndDeclineOrKeepTheActiveVpn() {
        val ui = ExpertUiState(ExpertRuntimeState(saved = NetworkPolicy()), bundle)
        val offer = requireNotNull(ExpertStartRequest.capture(ui, startOrigin(), 8L))
        var selected by mutableStateOf(false)
        var approval: ExpertStartRequest.Approval? = null
        compose.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    ExpertStartDialog(
                        offer, ui, true, selected, { selected = it }, { error("dismissed") },
                        { approval = offer.confirm(selected) }, { error("no conflict") }, { error("already checked") }
                    )
                }
            }
        }
        compose.onNodeWithTag("expert_start_accept").assertIsDisplayed()
        compose.onNodeWithTag("expert_start_cancel").assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(R.string.expert_direct_switch_body)).performScrollTo().assertIsDisplayed()
        capture("expert-start-direct-wide", dialog = true)
        compose.onNodeWithTag("expert_start_keep").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.expert_keep_vpn_body)).performScrollTo().assertIsDisplayed()
        capture("expert-start-keep-wide", dialog = true)
        compose.onNodeWithTag("expert_start_accept").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertThat(approval?.handoverId).isEqualTo(office.id)
            assertThat(offer.confirm(false)).isNull()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun externalVpnAndChangedArchiveNeverUseTheOldStartConfirmation() {
        val ui = ExpertUiState(ExpertRuntimeState(saved = NetworkPolicy()), bundle)
        val offer = requireNotNull(ExpertStartRequest.capture(ui, startOrigin(), 9L))
        val occupied = AndroidExpertEnvironmentState(
            AndroidVpnUse.OTHER, AndroidVpnLockdown.UNKNOWN, false,
        )
        val state = mutableStateOf(ui.copy(environment = occupied))
        var settings = 0
        var retries = 0
        var dismissed = false
        compose.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    ExpertStartDialog(
                        offer, state.value, true, false, {}, {
                            dismissed = true
                            offer.dismiss()
                        },
                        { error("withdrawn consent") }, {
                            settings++
                            launchSystemActivity { throw SecurityException() }
                        },
                        retry = {
                            retries++
                            state.value = ui
                        }
                    )
                }
            }
        }
        compose.onNodeWithTag("expert_start_accept").assertDoesNotExist()
        compose.onNodeWithTag("expert_start_settings").assertIsDisplayed().performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.expert_settings_missing)).performScrollTo().assertIsDisplayed()
        capture("expert-start-occupied", dialog = true)
        compose.runOnIdle {
            state.value = ui.copy(environment = occupied.copy(vpn = AndroidVpnUse.UNKNOWN))
        }
        compose.onNodeWithTag("expert_start_accept").assertDoesNotExist()
        compose.onNodeWithTag("expert_start_settings").assertDoesNotExist()
        compose.onNodeWithText(compose.activity.getString(R.string.expert_vpn_unavailable)).assertIsDisplayed()
        capture("expert-start-unknown-vpn", dialog = true)
        compose.onNodeWithTag("expert_start_retry").assertIsDisplayed().performClick()
        compose.runOnIdle { assertThat(retries).isEqualTo(1) }
        compose.onNodeWithTag("expert_start_keep").performScrollTo().assertIsDisplayed()
        capture("expert-start-narrow", dialog = true)
        compose.runOnIdle { state.value = ui.copy(inventory = bundle.copy(profiles = emptyList())) }
        compose.onNodeWithTag("expert_start_accept").assertIsNotEnabled()
        compose.onNodeWithTag("expert_start_keep").assertDoesNotExist()
        capture("expert-start-stale", dialog = true)
        compose.onNodeWithTag("expert_start_cancel").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertThat(dismissed).isTrue()
            assertThat(settings).isEqualTo(1)
            assertThat(offer.confirm(false)).isNull()
            assertThat(launchSystemActivity { throw ActivityNotFoundException() }).isFalse()
            assertThat(launchSystemActivity { }).isTrue()
        }
    }

    @Test
    @Config(qualifiers = "w340dp-h680dp-mdpi")
    fun expertWorkspaceMenuAsksBeforeWritingSecretsAndCanOpenAnImportSeparately() {
        val url = "https://sub.example/private-value"
        val linked = bundle.copy(profiles = listOf(office.copy(subscriptionUrl = url)))
        val state = ExpertUiState(ExpertRuntimeState(saved = NetworkPolicy()), linked)
        val offer = ExpertExportOffer(state)
        var prompt by mutableStateOf(false)
        var imports = 0
        val exports = mutableListOf<ArchiveOptions>()
        compose.setContent {
            LerNetTheme {
                ExpertScreen(
                    state, remember { SnackbarHostState() }, {}, intents::add, {}, { prompt = true }, {}, false,
                    onImport = { imports++ }
                )
                if (prompt) {
                    WorkspaceExportDialog(offer.contents, { prompt = false }) {
                        exports.add(it)
                        prompt = false
                    }
                }
            }
        }
        fun openMenu(item: String) {
            compose.onNodeWithTag("expert_more").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag(item).performScrollTo().performClick()
            compose.waitForIdle()
        }
        openMenu("expert_menu_import")
        openMenu("expert_menu_export")
        compose.onNodeWithText("секреты конфигов", substring = true).assertIsDisplayed()
        compose.onNodeWithText("private-value", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("archive_export_workspace").assertIsDisplayed()
        compose.onNodeWithTag("archive_export_templates").assertDoesNotExist()
        capture("expert-archive-secrets", dialog = true)
        compose.onNodeWithTag("expert_export_cancel").performClick()
        compose.runOnIdle { assertThat(exports).isEmpty() }
        openMenu("expert_menu_export")
        compose.onNodeWithTag("archive_export_subscriptions").performScrollTo().performClick()
        compose.onNodeWithTag("archive_export_detached").performScrollTo().assertIsDisplayed()
        capture("expert-archive-workspace-detached", dialog = true)
        compose.onNodeWithTag("expert_export_accept").performClick()
        compose.runOnIdle {
            assertThat(exports).containsExactly(ArchiveOptions(true, false))
            assertThat(imports).isEqualTo(1)
            assertThat(intents).isEmpty()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h686dp-mdpi")
    fun anArchiveListsSensitivePartsAndRequiresAnExplicitChoiceWhenTemplatesCannotBeRead() {
        var contents by mutableStateOf(ArchiveContents(null, 3, 5, 2, 4, rules = 8))
        var choice: ArchiveOptions? = null
        var dismissed = false
        compose.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    ArchiveExportDialog(contents, { dismissed = true }) { choice = it }
                }
            }
        }
        compose.onNodeWithTag("archive_export_scope").assertIsDisplayed()
        capture("archive-all", dialog = true)
        compose.onNodeWithTag("archive_export_subscriptions").performScrollTo().performClick()
        compose.onNodeWithTag("archive_export_detached").performScrollTo().assertIsDisplayed()
        capture("archive-detached", dialog = true)
        compose.onNodeWithTag("archive_export_choose").performClick()
        compose.runOnIdle {
            assertThat(choice).isEqualTo(ArchiveOptions(true, false))
            contents = ArchiveContents(null, 1, 2, 0, null, rules = 8)
        }
        compose.onNodeWithTag("archive_export_choose").assertIsNotEnabled()
        compose.onNodeWithTag("archive_export_unavailable").performScrollTo().assertIsDisplayed()
        capture("archive-unavailable", dialog = true)
        compose.onNodeWithTag("archive_export_templates").performScrollTo().performClick()
        compose.onNodeWithTag("archive_export_choose").performClick()
        compose.runOnIdle {
            assertThat(choice).isEqualTo(ArchiveOptions(false, false))
            contents = ArchiveContents("Редакция", 1, 7, 0, null, rules = 8)
        }
        compose.onNodeWithTag("archive_export_scope").performScrollTo().assertTextContains("Редакция", substring = true)
        capture("archive-folder", dialog = true)
        compose.onNodeWithTag("archive_export_cancel").performClick()
        compose.runOnIdle { assertThat(dismissed).isTrue() }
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

    private fun capture(name: String, dialog: Boolean = false) {
        val file = File("build/reports/ui/android-$name.png")
        file.parentFile?.mkdirs()
        compose.runOnIdle {
            val activity = compose.activity.window.decorView
            val view = if (dialog) {
                WindowInspector.getGlobalWindowViews().last {
                    it !== activity && it.visibility == View.VISIBLE && it.width > 0 && it.height > 0
                }
            } else {
                activity
            }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                recordFrame(file.name, view)
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                bitmap.recycle()
            }
        }
    }
}
