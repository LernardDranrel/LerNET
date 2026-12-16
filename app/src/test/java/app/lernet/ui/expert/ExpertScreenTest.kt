package app.lernet.ui.expert

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.policy.ExternalExitKind
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.policy.PolicyTemplateChoice
import app.lernet.config.policy.VerifiedInterfaceBinding
import app.lernet.config.transfer.TransferBundle
import app.lernet.engine.policy.DirectFamilyAvailability
import app.lernet.engine.policy.ExpertConnectionObservation
import app.lernet.engine.policy.ExpertDirectNetworkFacts
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.FlowInspection
import app.lernet.engine.policy.FlowTransfer
import app.lernet.engine.policy.PolicyControlCapabilities
import app.lernet.engine.policy.TunIdentity
import app.lernet.engine.text.ExpertWords
import app.lernet.review.recordFrame
import app.lernet.routing.BoardShift
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.DestinationRedirect
import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyHealthSettings
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.UnavailableFallback
import app.lernet.ui.controls.ExpertTemplatePicker
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.TemplateAction
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Isolated UI fixture. It never creates LerNetApp, a service, a native engine or a network request. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpertScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val bundle = TransferBundle(scope = "all", groups = emptyList(), profiles = emptyList(), rules = emptyList())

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
    @Config(qualifiers = "w360dp-h800dp-xxhdpi")
    fun templateSwitchKeepsRunningPolicyUntilApply() {
        val general = NetworkPolicy(revision = 4)
        val work = general.copy(revision = 5)
        val commands = mutableListOf<ExpertIntent>()
        val snapshot = ExpertRuntimeState(
            saved = general, phase = ExpertSessionPhase.RUNNING, desiredEnabled = true,
            appliedPolicy = general, appliedRevision = general.revision,
            capabilities = PolicyControlCapabilities(true, true, true),
        )
        val ui = mutableStateOf(
            ExpertUiState(
                snapshot, bundle, templates = listOf(PolicyTemplateChoice("general", "Общий"), PolicyTemplateChoice("work", "Рабочий")),
                appliedTemplateId = "general",
            )
        )
        rule.setContent {
            FixtureTheme {
                ExpertScreen(
                    ui.value, remember { SnackbarHostState() }, {}, commands::add, {}, {}, {}, false,
                    onTemplateChange = { action ->
                        assertThat(action).isEqualTo(TemplateAction.Select("work"))
                        ui.value = ui.value.copy(selectedTemplateId = "work", runtime = snapshot.copy(saved = work, draft = work))
                        null
                    }
                )
            }
        }
        rule.onNodeWithTag("expert_template_picker").performClick()
        rule.onNodeWithText("Рабочий").performClick()
        rule.onNodeWithText("Сейчас работает «Общий»").assertIsDisplayed()
        rule.runOnIdle { assertThat(commands).isEmpty() }
        capture("android-expert-template-switch.png")
        rule.onNodeWithText("Применить шаблон").performClick()
        rule.runOnIdle { assertThat(commands).containsExactly(ExpertIntent.ApplySaved) }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun aLocalAddressDoesNotConfirmARouteAndANewNetworkDropsTheOldReading() {
        val facts = ExpertDirectNetworkFacts(
            DirectFamilyAvailability.UNKNOWN,
            DirectFamilyAvailability.UNAVAILABLE,
            "platform_underlay_addresses", "wlan0", 8, 1200, sourceIpv4 = true, sourceIpv6 = false
        )
        val session = ExpertRuntimeState(
            saved = NetworkPolicy(), phase = ExpertSessionPhase.RUNNING, desiredEnabled = true,
            tun = TunIdentity("qa"), appliedPolicy = NetworkPolicy(), appliedRevision = 0,
            directNetwork = facts
        )
        val runtime = mutableStateOf(session)
        rule.setContent {
            FixtureTheme {
                InstrumentAppearance(140, true) {
                    ExpertScreen(
                        ExpertUiState(runtime.value, bundle), remember { SnackbarHostState() }, {},
                        { error("Unexpected action") }, {}, {}, {}, false
                    )
                }
            }
        }
        fun expand() = rule.onNodeWithTag("expert_tunnel_details").performScrollTo().performClick()
        rule.onNodeWithTag("direct_families").assertDoesNotExist()
        expand()
        rule.onNodeWithTag("direct_families").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("есть адрес", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("нет подходящего адреса", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("маршрут есть", useUnmergedTree = true).assertDoesNotExist()
        capture("android-expert-address-families.png")
        rule.runOnIdle {
            runtime.value = session.copy(
                directNetwork = facts.copy(
                    networkEpoch = 9, interfaceName = "rmnet0",
                    sourceIpv4 = null, sourceIpv6 = null
                )
            )
        }
        rule.onNodeWithTag("direct_families").assertDoesNotExist()
        expand()
        rule.onNodeWithText("Основной интерфейс · rmnet0").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("есть адрес", useUnmergedTree = true).assertDoesNotExist()
        rule.runOnIdle { runtime.value = session.copy(directNetwork = null) }
        rule.onNodeWithTag("expert_tunnel_details").assertDoesNotExist()
    }

    @Test
    fun templateCopyRetainsTheEnteredNameWhenSavingFails() {
        rule.setContent {
            FixtureTheme {
                ExpertTemplatePicker(
                    listOf("general" to "Общий"), "general", enabled = true,
                    onChange = {
                        assertThat(it).isEqualTo(TemplateAction.Create("Рабочий"))
                        "Ошибка сохранения"
                    }
                )
            }
        }
        rule.onNodeWithTag("expert_template_picker").performClick()
        rule.onNodeWithText("Создать копию…").performClick()
        rule.onNodeWithTag("expert_template_name").performTextInput("Рабочий")
        rule.onNodeWithText("Создать").performClick()
        rule.onNodeWithText("Ошибка сохранения").assertIsDisplayed()
        rule.onNodeWithText("Рабочий").assertIsDisplayed()
    }

    @Test fun templateActionsRequireAUniqueNameAndRevokeAStaleDeletion() {
        val records = listOf("general" to "Общий", "work" to "Рабочий", "temp" to "Черновой")
        val version = mutableStateOf(1)
        val changes = mutableListOf<TemplateAction>()
        val restore = StateRestorationTester(rule)
        restore.setContent {
            FixtureTheme {
                ExpertTemplatePicker(
                    records, "general", enabled = true, protectedId = "work",
                    catalog = listOf(version.value), onChange = {
                        changes += it
                        null
                    }
                )
            }
        }
        fun manage(action: String) {
            rule.onNodeWithTag("expert_template_actions").performClick()
            rule.onNodeWithText(action).performClick()
        }
        manage("Переименовать…")
        rule.onNodeWithTag("expert_template_submit").assertIsNotEnabled()
        val field = rule.onNodeWithTag("expert_template_name")
        field.performTextReplacement("  РАБОЧИЙ  ")
        rule.onNodeWithText("Шаблон с таким названием уже есть").assertIsDisplayed()
        rule.onNodeWithTag("expert_template_submit").assertIsNotEnabled()
        capture("android-expert-template-duplicate.png", dialog = true)
        field.performTextReplacement("Личная сеть")
        restore.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Личная сеть").assertIsDisplayed()
        rule.onNodeWithText("Отмена").performClick()
        rule.onNodeWithTag("expert_edit_stay").performClick()
        rule.onNodeWithTag("expert_template_submit").assertIsEnabled().performClick()
        rule.runOnIdle { assertThat(changes).containsExactly(TemplateAction.Rename("general", "Личная сеть")) }
        manage("Создать копию…")
        rule.onNodeWithText("Отмена").performClick()
        fun request() {
            manage("Удалить другой шаблон…")
            rule.onNodeWithText("Рабочий").assertDoesNotExist()
            rule.onNodeWithText("Черновой").performClick()
            rule.onNodeWithText("Удалить шаблон?").assertIsDisplayed()
        }
        request()
        capture("android-expert-template-forget.png", dialog = true)
        fun submit() = rule.onNodeWithTag("expert_template_submit").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        val stale = submit()
        val cancel = rule.onNodeWithText("Отмена").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        rule.runOnIdle {
            check(cancel())
            check(stale())
        }
        request()
        rule.runOnIdle { check(stale()) }
        rule.onNodeWithText("Удалить шаблон?").assertIsDisplayed()
        restore.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Удалить шаблон?").assertDoesNotExist()
        rule.runOnIdle { assertThat(changes).hasSize(1) }
        request()
        rule.runOnIdle { version.value++ }
        rule.onNodeWithText("Удалить шаблон?").assertDoesNotExist()
        rule.runOnIdle { assertThat(changes).hasSize(1) }
        request()
        val confirm = submit()
        rule.runOnIdle {
            check(confirm())
            check(confirm())
        }
        rule.runOnIdle {
            assertThat(changes).containsExactly(TemplateAction.Rename("general", "Личная сеть"), TemplateAction.Delete("temp"))
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h320dp-xxhdpi")
    fun aLongTemplateCatalogIsSearchableInLandscape() {
        val records = (1..150).map { "row-$it" to "Схема $it" }
        val changes = mutableListOf<TemplateAction>()
        rule.setContent {
            FixtureTheme {
                ExpertTemplatePicker(
                    records, "row-1", enabled = true, protectedId = "row-2",
                    onChange = {
                        changes += it
                        null
                    }
                )
            }
        }
        rule.onNodeWithTag("expert_template_picker").performClick()
        rule.onNodeWithTag("choice_search").performTextReplacement("нет такого")
        rule.onNodeWithText("Совпадений нет").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("choice_search").performTextReplacement("150")
        rule.onNodeWithTag("choice:row-150").performScrollTo().assertIsDisplayed()
        capture("android-expert-template-wide.png", dialog = true)
        rule.onNodeWithTag("choice:row-150").performClick()
        rule.runOnIdle { assertThat(changes.single()).isEqualTo(TemplateAction.Select("row-150")) }
        rule.onNodeWithTag("expert_template_actions").performClick()
        rule.onNodeWithText("Удалить другой шаблон…").performClick()
        rule.onNodeWithTag("choice_search").performTextReplacement("149")
        rule.onNodeWithText("Схема 149").performScrollTo().performClick()
        rule.onNodeWithText("Отмена").performClick()
        rule.runOnIdle { assertThat(changes).hasSize(1) }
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

    @Test fun activeTrafficCanBePausedForInspectionAndOlderRowsNeedExplicitRemoval() {
        val session = TunIdentity("qa")
        fun encode(value: String) = Base64.getEncoder().encodeToString(value.toByteArray())
        val now = System.currentTimeMillis()
        val inspection = FlowInspection(
            encode("out"), encode("reply"),
            listOf(
                FlowTransfer(2, now, false, 5),
                FlowTransfer(1, now - 36, true, 3)
            ),
            2, true
        )
        val active = ExpertConnectionObservation(
            "14", application = "Телефон",
            destination = "work.example:80", protocol = "tcp", network = "tcp", decision = "По правилу",
            destinationIp = "2001:db8::1", destinationPort = 80, startedAtMs = now - 40_000,
            active = true, identity = session, inspection = inspection, observedAtMs = now
        )
        val closed = active.copy(
            id = "15", destination = "news.example:80", active = false, inspection = null,
            detailsLimited = true, errorReason = "system_route_changed", errorStage = "route", closeReason = "reset"
        )
        var clears = 0
        val runtime = mutableStateOf(
            ExpertRuntimeState(
                saved = NetworkPolicy(), tun = session,
                phase = ExpertSessionPhase.RUNNING, connections = listOf(active, closed)
            )
        )
        var selected: String? = null
        rule.setContent {
            FixtureTheme {
                ExpertActivity(runtime.value, bundle, onSimulate = { flow, historical ->
                    selected = if (historical) flow.id else "sample"
                }, onClear = { clears++ })
            }
        }
        fun tap(tag: String) = rule.onNodeWithTag(tag).performScrollTo().performClick()
        rule.onNodeWithTag("flow_search").performTextReplacement("missing")
        rule.onNodeWithText("Сбросить фильтры").performScrollTo().performClick()
        tap("flow_filter_CLOSED")
        rule.onNodeWithText("news.example:80").assertExists()
        tap("flow_filter_FAILED")
        rule.onNodeWithText("news.example:80").assertExists()
        rule.onNodeWithText("work.example:80").assertDoesNotExist()
        rule.onNodeWithText("tcp · Сбой · По правилу").assertExists()
        rule.onNodeWithTag("flow_rate").assertTextContains(ExpertWords.RATE_INACTIVE)
        tap("flow_record")
        rule.onNodeWithText(rule.activity.getString(R.string.expert_error_route_changed), substring = true)
            .performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(rule.activity.getString(R.string.expert_stage_route)).assertExists()
        capture("android-expert-flow-route-change.png", true)
        tap("flow_data")
        rule.onNodeWithText("У этой записи сокращены подробности", substring = true).assertExists()
        rule.onNodeWithText("Фрагменты и интервалы не переданы", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("flow_prefix_toggle").assertDoesNotExist()
        capture("android-expert-flow-limited.png", true)
        rule.onNodeWithText(rule.activity.getString(R.string.expert_close)).performClick()
        tap("flow_filter_LONG")
        rule.onNodeWithText("work.example:80").assertExists()
        rule.onNodeWithText("news.example:80").assertDoesNotExist()
        tap("flow_follow")
        capture("android-expert-flow-feed.png")
        rule.onNodeWithTag("flow_scroll_rail").assertDoesNotExist()
        fun feed(atMs: Long) = rule.runOnIdle {
            runtime.value = runtime.value.copy(connections = listOf(active.copy(observedAtMs = atMs), closed))
        }
        feed(System.currentTimeMillis() - 8_000L)
        rule.onNodeWithTag("flow_rate").assertTextContains(ExpertWords.RATE_STALE)
        tap("flow_quick_data")
        rule.onNodeWithTag("flow_sample").assertTextContains("Последний снимок")
        feed(System.currentTimeMillis())
        rule.onNodeWithTag("flow_sample").assertTextContains("Сейчас")
        rule.onNodeWithTag("flow_prefix_value").assertDoesNotExist()
        rule.onNodeWithText(rule.activity.getString(R.string.expert_close)).performClick()
        tap("flow_record")
        rule.onNodeWithText("[2001:db8::1]:80", substring = true).assertExists()
        tap("flow_data")
        rule.onNodeWithTag("flow_prefix_value").assertDoesNotExist()
        tap("flow_transfer_2")
        rule.onNodeWithText("После предыдущей передачи прошло 36 мс").assertExists()
        rule.runOnIdle {
            runtime.value = runtime.value.copy(
                connections = listOf(
                    active.copy(inspection = inspection.copy(transferCount = 5), observedAtMs = System.currentTimeMillis()), closed
                )
            )
        }
        rule.onNodeWithTag("flow_sample").assertTextContains("ещё 3", substring = true)
        capture("android-expert-flow-paused.png", true)
        tap("flow_prefix_toggle")
        tap("flow_prefix_down")
        rule.onNodeWithTag("flow_prefix_value").performScrollTo().assertTextContains("reply")
        tap("flow_prefix_hex")
        rule.onNodeWithTag("flow_prefix_value").performScrollTo().assertTextContains("72 65 70 6c 79")
        capture("android-expert-flow-hex.png", true)
        tap("flow_prefix_up")
        tap("flow_prefix_text")
        rule.onNodeWithTag("flow_prefix_value").performScrollTo().assertTextContains("out")
        rule.runOnIdle {
            runtime.value = runtime.value.copy(
                connections = runtime.value.connections.map { row ->
                    if (row.id == active.id) row.copy(observedAtMs = System.currentTimeMillis()) else row
                }
            )
        }
        tap("flow_freeze")
        rule.onNodeWithTag("flow_sample").assertTextContains("Сейчас")
        tap("flow_facts")
        rule.onNodeWithText("Показать путь").performScrollTo().performClick()
        rule.runOnIdle { assertThat(selected).isEqualTo("14") }
        rule.onNodeWithTag("flow_feed").performScrollToNode(hasTestTag("flow_clear"))
        tap("flow_clear")
        capture("android-expert-clear-closed.png", true)
        rule.onNodeWithTag("flow_clear_cancel").performClick()
        rule.runOnIdle { assertThat(clears).isEqualTo(0) }
        tap("flow_clear")
        rule.onNodeWithTag("flow_clear_confirm").performClick()
        rule.runOnIdle { assertThat(clears).isEqualTo(1) }
    }

    @Test fun historyRailHandlesTapsDragsAndProgressAndStopsFollowingWhenUsed() {
        val entries = (1..100).map { index ->
            ExpertConnectionObservation(
                index.toString(), application = "Телефон",
                destination = "item-$index.example", destinationPort = 443, protocol = "tcp", network = "tcp",
                startedAtMs = index * 1000L, active = false, decision = "В обход",
                detailsLimited = index == 1, closedAtMs = index * 1000L + 820L
            )
        }
        val state = mutableStateOf(ExpertRuntimeState(saved = NetworkPolicy(), connections = entries))
        rule.setContent { FixtureTheme { ExpertActivity(state.value, bundle) } }
        val rail = rule.onNodeWithTag("flow_scroll_rail").performScrollTo()
        rail.performTouchInput { click(Offset(center.x, height * .60f)) }
        rule.onNodeWithText("item-41.example:443").assertExists()
        rule.onNodeWithTag("flow_follow").assertTextContains(ExpertWords.FOLLOW_OFF_CHIP)
        rail.performTouchInput { swipe(Offset(center.x, height * .60f), Offset(center.x, height - 1f), 500) }
        rule.onNodeWithText("item-1.example:443").assertExists()
        capture("android-expert-history-bottom.png")
        rail.performSemanticsAction(SemanticsActions.SetProgress) { it(25f) }
        rule.onNodeWithText("item-75.example:443").assertExists()
        rule.runOnIdle {
            state.value = state.value.copy(
                connections = entries + entries.last().copy(
                    id = "101",
                    destination = "item-101.example", startedAtMs = 101_000L
                )
            )
        }
        rule.onNodeWithText("item-75.example:443").assertExists()
        rule.onNodeWithTag("flow_follow").performScrollTo().performClick()
        rule.onNodeWithText("item-101.example:443").assertExists()
    }

    @Test fun panelHealthPreservesInvalidTextOnCancelAndCommitsOnlyMillisecondValues() {
        val state = ExpertUiState(ExpertRuntimeState(saved = NetworkPolicy()), bundle)
        val writes = mutableListOf<PolicyHealthSettings>()
        rule.setContent {
            FixtureTheme {
                ExpertScreen(state, remember { SnackbarHostState() }, {}, {}, {}, {}, {}, false, onSaveHealth = { before, after ->
                    assertThat(before).isEqualTo(PolicyHealthSettings())
                    writes += after
                    null
                })
            }
        }
        rule.onNodeWithTag("expert_pult_health").performScrollTo().performClick()
        val field = rule.onNodeWithContentDescription(rule.activity.getString(R.string.expert_health_minimum))
        field.performScrollTo().performTextReplacement("1,0001")
        rule.onNodeWithText("✓ Готово").assertIsNotEnabled()
        rule.onNodeWithText(rule.activity.getString(R.string.cancel)).performClick()
        rule.onNodeWithTag("expert_edit_stay").performClick()
        rule.onNodeWithText("✓ Готово").assertIsNotEnabled()
        rule.runOnIdle { assertThat(writes).isEmpty() }
        field.performScrollTo().performTextReplacement("1,125")
        capture("android-expert-health-panel.png", true)
        rule.onNodeWithText("✓ Готово").assertIsEnabled().performClick()
        rule.waitUntil(4_000) { writes.size == 1 }
        rule.runOnIdle { assertThat(writes.single().minimumIntervalMs).isEqualTo(1125L) }
        rule.onNodeWithText("✓ Готово").assertDoesNotExist()
    }

    @Test
    fun healthSettingsStayOpenWhenDurableWriteIsRejected() {
        var dismissed = false
        var requested: PolicyHealthSettings? = null
        rule.setContent {
            FixtureTheme {
                ExpertHealthEditor(PolicyHealthSettings(), { dismissed = true }) {
                    requested = it
                    "Ошибка записи настроек"
                }
            }
        }
        rule.onNodeWithText("✓ Готово").assertIsDisplayed().performClick()
        rule.onNodeWithText("Ошибка записи настроек").assertExists()
        capture("android-expert-health-editor.png", dialog = true)
        rule.runOnIdle {
            assertThat(dismissed).isFalse()
            assertThat(requested).isEqualTo(PolicyHealthSettings())
        }
    }

    @Test
    fun browsingExpertDoesNotEnableTrafficAndStartupCanBeCancelled() {
        var starts = 0
        val commands = mutableListOf<ExpertIntent>()
        val runtime = ExpertRuntimeState(saved = NetworkPolicy(), phase = ExpertSessionPhase.STARTING)
        rule.setContent {
            FixtureTheme {
                ExpertScreen(
                    ExpertUiState(runtime, bundle), remember { SnackbarHostState() }, {}, commands::add,
                    { starts++ }, {}, {}, false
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
                    ExpertUiState(runtime, bundle), remember { SnackbarHostState() }, {}, commands::add,
                    { error("Просмотр не запускает сеанс") }, {}, {}, false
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

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun exitTimingAcceptsMillisecondsAndKeepsTheQueueGuardWhenCollapsed() {
        val policy = ExitLifecyclePolicy(true, 1_234, 2_500, 35_000, 15)
        var saved: ExitLifecyclePolicy? = null
        rule.setContent {
            FixtureTheme {
                ExpertLifecycleEditor(policy, {}, {
                    saved = it
                    null
                })
            }
        }
        val apply = rule.onNodeWithTag("exit_timing_save")
        val limits = rule.onNodeWithTag("exit_limits")
        val queue = rule.onNodeWithContentDescription("Запросов в очереди")
        rule.onNodeWithTag("exit_cold").assertIsOn()
        rule.onNodeWithTag("exit_idle_7200").performScrollTo().performClick()
        capture("android-expert-exit-idle.png", dialog = true)
        limits.performScrollTo().performClick()
        rule.onNodeWithContentDescription("Время на запуск, с").performScrollTo().performTextReplacement("1,125")
        queue.performScrollTo().performTextReplacement("1001")
        apply.assertIsNotEnabled()
        limits.performScrollTo().performClick()
        apply.assertIsNotEnabled()
        rule.onNodeWithText("Исправить ограничения").performScrollTo().performClick()
        queue.performScrollTo().performTextReplacement("1000")
        capture("android-expert-exit-limits.png", dialog = true)
        apply.assertIsEnabled().performClick()
        rule.runOnIdle {
            assertThat(saved).isEqualTo(
                policy.copy(
                    idleTimeoutMs = 7_200_000, startupTimeoutMs = 1_125,
                    maxPendingFlows = 1_000
                )
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h720dp-xhdpi")
    fun aProfileCanSleepOnItsOwnWithoutChangingTheExternalProxy() {
        val profile = ExternalExitProfiles.build(
            ExternalExitRequest(
                ExternalExitKind.HTTP, "Офисный",
                "2001:db8::8", 8080, "test-account", "test-only", tls = true
            )
        )
        val library = bundle.copy(profiles = listOf(profile))
        val source = mutableStateOf(NetworkPolicy())
        val changes = mutableListOf<NetworkPolicy>()
        var rename: ExternalExitRequest? = null
        rule.setContent {
            FixtureTheme {
                ExpertExits(
                    ExpertRuntimeState(saved = source.value), library, { error("Unexpected action") },
                    onSaveExternal = { request, expected ->
                        check(expected == profile)
                        rename = request
                        null
                    }, onSaveDraft = { before, after ->
                        check(before == source.value)
                        changes += after
                        if (changes.size == 1) {
                            "Запись не подтверждена"
                        } else {
                            source.value = after
                            null
                        }
                    }
                )
            }
        }
        fun tap(label: Int) = rule.onNodeWithText(rule.activity.getString(label)).performScrollTo().performClick()
        rule.onNodeWithTag("expert_config_row_" + profile.id).performScrollTo().performClick()
        rule.onNodeWithTag("exit_timing_open").performScrollTo().performClick()
        rule.onNodeWithTag("exit_cold").performScrollTo().performClick()
        rule.onNodeWithTag("exit_idle_7200").performScrollTo().performClick()
        rule.onNodeWithTag("exit_timing_save").assertIsEnabled().performClick()
        rule.waitUntil(5_000) { changes.isNotEmpty() }
        rule.onNodeWithText("Запись не подтверждена").assertIsDisplayed()
        capture("android-expert-profile-sleep-retry.png", true)
        rule.onNodeWithTag("exit_cold").assertIsOn()
        rule.onNodeWithTag("exit_timing_save").performClick()
        rule.waitUntil(5_000) { changes.size == 2 }
        rule.runOnIdle {
            assertThat(changes[0]).isEqualTo(changes[1])
            val settings = source.value.profilePolicies.single()
            assertThat(settings.profileId).isEqualTo(profile.id)
            assertThat(settings.lifecycle.coldStart).isTrue()
            assertThat(settings.lifecycle.idleTimeoutMs).isEqualTo(7_200_000L)
            assertThat(source.value.folderPolicies).isEmpty()
            assertThat(rename).isNull()
        }
        rule.onNodeWithTag("exit_timing_save").assertDoesNotExist()
        capture("android-expert-profile-sleep.png", true)
        tap(R.string.expert_external_details)
        rule.onNodeWithText("test-account", substring = true).assertDoesNotExist()
        rule.onNodeWithText(rule.activity.getString(R.string.expert_external_edit)).assertIsDisplayed().performClick()
        rule.onNodeWithTag("external_name").performScrollTo().performTextReplacement("Офисный запасной")
        capture("android-expert-profile-rename.png", true)
        rule.onNodeWithTag("external_save").performClick()
        rule.waitUntil(5_000) { rename != null }
        rule.runOnIdle {
            val updated = requireNotNull(rename)
            val original = requireNotNull(ExternalExitProfiles.describe(profile))
            assertThat(updated.name).isEqualTo("Офисный запасной")
            assertThat(updated.kind).isEqualTo(original.kind)
            assertThat(updated.host).isEqualTo(original.host)
            assertThat(updated.port).isEqualTo(original.port)
            assertThat(updated.tls).isEqualTo(original.tls)
            assertThat(updated.binding).isEqualTo(original.binding)
            assertThat(updated.dnsServer).isEqualTo(original.dnsServer)
            assertThat(updated.username == original.username && updated.password == original.password).isTrue()
        }
    }

    @Test fun theSleepEditorCannotAttachAPolicyToARemovedProfile() {
        val profile = ExternalExitProfiles.build(ExternalExitRequest(ExternalExitKind.SOCKS5, "Резерв", "127.0.0.1", 1080))
        val inventory = mutableStateOf(bundle.copy(profiles = listOf(profile)))
        rule.setContent {
            FixtureTheme {
                ExpertExits(
                    ExpertRuntimeState(saved = NetworkPolicy()), inventory.value, { error("Unexpected action") },
                    onSaveDraft = { _, _ -> error("The profile was removed") }
                )
            }
        }
        rule.onNodeWithTag("expert_config_row_" + profile.id).performClick()
        rule.onNodeWithTag("exit_timing_open").performScrollTo().performClick()
        rule.onNodeWithTag("exit_cold").performClick()
        rule.runOnIdle { inventory.value = bundle }
        rule.onNodeWithTag("exit_timing_save").assertIsNotEnabled()
        rule.onNodeWithText("Кассета недоступна", substring = true).assertIsDisplayed()
        capture("android-expert-exit-removed.png", true)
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

    @Test fun anAuthenticatedProxyCannotFallBackToAnonymousAndRotationDoesNotWriteTwice() {
        val mounted = mutableStateOf(true)
        val pending = CompletableDeferred<String?>()
        val requests = mutableListOf<ExternalExitRequest>()
        var closes = 0
        rule.setContent {
            val owner = rememberCoroutineScope()
            val memory = remember { ExpertFormMemory(owner) }
            val saved = rememberSaveableStateHolder()
            FixtureTheme {
                if (mounted.value) {
                    saved.SaveableStateProvider("proxy") {
                        ExpertExternalExitEditor(null, { closes++ }, memory) { request, _ ->
                            requests += request
                            pending.await()
                        }
                    }
                }
            }
        }
        fun tap(tag: String) = rule.onNodeWithTag(tag).performScrollTo().performClick()
        fun enter(tag: String, text: String) = rule.onNodeWithTag(tag).performScrollTo().performTextReplacement(text)
        tap("external_kind_HTTP")
        enter("external_name", "Личный выход")
        enter("host_address", "2001:db8::7")
        val port = rule.onNodeWithContentDescription("Порт сервера")
        port.performScrollTo().assertTextContains("8080")
        port.performTextReplacement("100000")
        val save = rule.onNodeWithTag("external_save")
        save.assertIsNotEnabled()
        port.performTextReplacement("1080")
        tap("external_kind_SOCKS5")
        tap("external_kind_HTTP")
        port.performScrollTo().assertTextContains("1080")
        rule.onNodeWithText("TLS до HTTP-прокси").performScrollTo().performClick()
        rule.onNodeWithText("Сервер требует имя и пароль").performScrollTo().performClick()
        save.assertIsNotEnabled()
        rule.onNodeWithText("Введите имя пользователя или выключите авторизацию.").performScrollTo().assertIsDisplayed()
        enter("external_username", "bad:login")
        save.assertIsNotEnabled()
        enter("external_username", "demo")
        enter("external_password", "test-only")
        capture("android-expert-proxy-credentials.png", dialog = true)
        save.assertIsEnabled().performClick()
        rule.runOnIdle {
            assertThat(requests).hasSize(1)
            assertThat(requests.single().serverAddress).isEqualTo("[2001:db8::7]:1080")
            assertThat(requests.single().tls).isTrue()
            assertThat(requests.single().password).isEqualTo("test-only")
            mounted.value = false
        }
        rule.runOnIdle { mounted.value = true }
        save.assertIsNotEnabled()
        rule.onNodeWithTag("host_address").performScrollTo().assertIsNotEnabled()
        port.assertIsNotEnabled()
        capture("android-expert-proxy-pending.png", dialog = true)
        rule.runOnIdle { pending.complete(null) }
        rule.waitUntil(5_000) { closes == 1 }
        rule.runOnIdle { assertThat(requests).hasSize(1) }
    }

    @Test
    fun externalProxyCanBeSavedFromVisibleButtonWithoutKeyboardDone() {
        var committed: ExternalExitRequest? = null
        var dismissed = false
        rule.setContent {
            FixtureTheme {
                ExpertExternalExitEditor(null, { dismissed = true }) { request, existing ->
                    assertThat(existing).isNull()
                    committed = request
                    null
                }
            }
        }
        rule.onNodeWithText("Название выхода").performTextInput("Local corporate relay")
        rule.onNodeWithText("Сервер или IP без схемы и порта").assertExists()
        rule.onNodeWithContentDescription("Сервер или IP без схемы и порта").performScrollTo().performTextInput("127.0.0.1")
        rule.onNodeWithText("✓ Готово").assertIsDisplayed()
        capture("android-expert-external-editor.png", dialog = true)
        rule.onNodeWithText("✓ Готово").performClick()
        rule.runOnIdle {
            assertThat(dismissed).isTrue()
            assertThat(committed?.host).isEqualTo("127.0.0.1")
            assertThat(ExternalExitProfiles.validate(requireNotNull(committed))).isEmpty()
        }
    }

    @Test
    fun failedExpertOffersExplicitStopToClearDesiredSessionBeforeRecovery() {
        val commands = mutableListOf<ExpertIntent>()
        var starts = 0
        rule.setContent {
            FixtureTheme {
                ExpertScreen(
                    ExpertUiState(ExpertRuntimeState(saved = NetworkPolicy(), phase = ExpertSessionPhase.FAILED), bundle),
                    remember { SnackbarHostState() }, {}, commands::add, { starts++ }, {}, {}, false
                )
            }
        }
        rule.onNodeWithText("Остановить").performScrollTo().performClick()
        rule.runOnIdle {
            assertThat(commands).containsExactly(ExpertIntent.Stop)
            assertThat(starts).isEqualTo(0)
        }
    }

    @Test
    fun corporateProfileWithAdvancedDnsRemainsVisibleAndReadOnly() {
        val profile = ExternalExitProfiles.build(
            ExternalExitRequest(
                ExternalExitKind.CORPORATE_INTERFACE, "Corporate interface",
                binding = VerifiedInterfaceBinding("d2267390-8548-4d79-9e3f-f1a1c593fb9a", "Fixture adapter", 17),
            )
        ).copy(dnsJson = "{}")
        assertThat(ExternalExitProfiles.describe(profile)).isNull()
        rule.setContent {
            FixtureTheme { ExpertExternalExitDetails(profile, {}, {}) }
        }
        rule.onNodeWithText("Fixture adapter").assertIsDisplayed()
        rule.onNodeWithText("Изменить внешний выход").assertDoesNotExist()
        capture("android-expert-corporate-unavailable.png", dialog = true)
    }

    @Test
    fun existingExternalProxyEditorKeepsItsTransportKind() {
        val profile = ExternalExitProfiles.build(ExternalExitRequest(ExternalExitKind.SOCKS5, "Fixture proxy", "127.0.0.1", 1080))
        rule.setContent {
            FixtureTheme { ExpertExternalExitEditor(profile, {}) { _, _ -> null } }
        }
        rule.onNodeWithText("SOCKS5").assertIsDisplayed()
        rule.onNodeWithText("HTTP-прокси").assertDoesNotExist()
        rule.onNodeWithText("✓ Готово").assertIsDisplayed()
        capture("android-expert-external-edit.png", dialog = true)
    }

    private fun host(value: String) = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf(value))))

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aDetachedBranchFindsItsParentByConditionAndUsesTheExactValidatedDraft() {
        val closed = PolicyNode(
            "work", title = "Работа", protected = true, conditions = host("office.example"),
            target = PolicyTarget.Block
        )
        val node = PolicyNode("child", title = "Документы", conditions = host("docs.example"), detached = true)
        val branch = PolicyTree(PolicyScope.Device, listOf(closed, node))
        val policy = NetworkPolicy(device = branch)
        var edited: NetworkPolicy? = null
        var dismissed = false
        rule.setContent {
            FixtureTheme {
                ExpertRuleEditor(
                    node, PolicyScope.Device, bundle, policy,
                    { _, draft ->
                        edited = draft
                        null
                    }, { dismissed = true }
                )
            }
        }
        rule.onNodeWithTag("expert_branch_detached").performScrollTo().assertIsOn()
        rule.onNodeWithTag("route_parent").performScrollTo().performClick()
        rule.onNodeWithTag("route_parent_search").performTextReplacement("office")
        rule.onNodeWithTag("route_parent:work").assertIsDisplayed()
        capture("android-expert-find-parent.png", true)
        rule.onNodeWithTag("route_parent:work").performClick()
        rule.onNodeWithTag("expert_rule_cancel").performClick()
        rule.onNodeWithTag("expert_edit_stay").assertIsDisplayed()
        capture("android-expert-unsaved.png", true)
        rule.onNodeWithTag("expert_edit_stay").performClick()
        rule.onNodeWithTag("route_parent").performScrollTo().assertIsDisplayed()
        capture("android-expert-reparented.png", true)
        rule.runOnIdle {
            assertThat(dismissed).isFalse()
            assertThat(edited).isNull()
        }
        rule.onNodeWithTag("expert_rule_save_draft").performClick()
        rule.waitUntil(7_000) { edited != null }
        val nodes = requireNotNull(edited).device.nodes
        val moved = nodes.single { it.id == node.id }
        assertThat(moved.parentId).isEqualTo("work")
        assertThat(moved.detached).isFalse()
        assertThat(moved.target).isEqualTo(PolicyTarget.Block)
        assertThat(nodes.single { it.parentId == "work" && it.otherwise }.target).isEqualTo(PolicyTarget.Block)
    }

    @Test fun discardAndRestoreAreBoundToTheDraftAndIgnoreLiveCounters() {
        val policy = NetworkPolicy()
        val dirty = policy.copy(device = policy.device.copy(defaultTarget = PolicyTarget.Block))
        val runtime = mutableStateOf(
            ExpertRuntimeState(
                saved = policy, draft = dirty,
                appliedPolicy = policy, appliedRevision = 0
            )
        )
        val commands = mutableListOf<ExpertIntent>()
        rule.setContent {
            FixtureTheme {
                Column(
                    Modifier.verticalScroll(
                        rememberScrollState()
                    )
                ) {
                    ExpertDraftActions(runtime.value, commands::add, bundle)
                }
            }
        }
        rule.onNodeWithTag("expert_discard").performScrollTo().performClick()
        rule.onNodeWithTag("expert_replace_draft").assertIsDisplayed()
        capture("android-expert-discard.png", true)
        rule.runOnIdle { runtime.value = runtime.value.copy(networkReason = "Wi-Fi") }
        rule.onNodeWithTag("expert_replace_draft").performClick()
        rule.onNodeWithTag("expert_restore").performScrollTo().performClick()
        rule.runOnIdle { runtime.value = runtime.value.copy(draft = dirty.copy(revision = 8)) }
        rule.onNodeWithTag("expert_replace_draft").assertDoesNotExist()
        rule.onNodeWithTag("expert_restore").performScrollTo().performClick()
        rule.onNodeWithTag("expert_replace_draft").performClick()
        rule.runOnIdle {
            assertThat(commands).containsExactly(ExpertIntent.DiscardDraft, ExpertIntent.RestoreAppliedToDraft).inOrder()
        }
    }

    @Test fun deletingAnExitClosesNoChannelThatWasConnectedAfterTheQuestionOpened() {
        val edited = PolicyChannel("wire", "Звонки", PolicyScope.Device, PolicyTarget.Block)
        val policy = NetworkPolicy(channels = listOf(edited))
        val current = mutableStateOf(policy)
        val memory = ExpertFormMemory()
        rule.setContent {
            FixtureTheme {
                ExpertChannelEditor(edited, policy, bundle, memory, {}, current.value) { _, _ ->
                    error("No deletion allowed")
                }
            }
        }
        rule.onNodeWithTag("expert_channel_delete").performScrollTo().performClick()
        rule.onNodeWithTag("expert_channel_delete_confirm").assertIsEnabled()
        rule.runOnIdle {
            current.value = policy.copy(device = policy.device.copy(defaultTarget = PolicyTarget.Channel("wire")))
        }
        rule.onNodeWithTag("expert_channel_delete_confirm").assertIsNotEnabled()
        capture("android-expert-wire-changed.png", true)
        rule.onNodeWithTag("expert_channel_delete_cancel").performClick()
        rule.onNodeWithTag("expert_channel_delete").assertDoesNotExist()
        rule.onNodeWithTag("channel_source:0").performScrollTo().assertIsDisplayed()
    }

    @Test fun anExistingSharedExitKeepsItsFallbackAndTreeWhenItsPortIsSelectedAgain() {
        val profile = ExternalExitProfiles.build(ExternalExitRequest(ExternalExitKind.SOCKS5, "Резерв", "127.0.0.1", 1080))
        val library = bundle.copy(profiles = listOf(profile))
        val original = PolicyTarget.Profile(profile.id, routeScope = null, fallback = UnavailableFallback.DIRECT)
        val channel = PolicyChannel("wire", "Звонки", PolicyScope.Device, original)
        val policy = NetworkPolicy(channels = listOf(channel))
        val memory = ExpertFormMemory()
        var saved: NetworkPolicy? = null
        rule.setContent {
            FixtureTheme {
                ExpertChannelEditor(channel, policy, library, memory, {}) { basis, next ->
                    assertThat(basis).isSameInstanceAs(policy)
                    saved = next
                    null
                }
            }
        }
        rule.onNodeWithTag("expert_target").performScrollTo().performClick()
        rule.onNode(hasText("Конфиг · Резерв") and isSelected()).performClick()
        rule.onNodeWithTag("expert_fallback_DIRECT").performScrollTo().assertIsDisplayed().assertIsSelected()
        rule.onNodeWithTag("expert_channel_name").performScrollTo().performTextReplacement("Голос")
        capture("android-expert-wire-draft.png", true)
        rule.onNodeWithTag("expert_channel_save").performClick()
        rule.waitUntil(6_000) { saved != null }
        val result = checkNotNull(saved)
        assertThat(result.channels).containsExactly(channel.copy(name = "Голос"))
        assertThat(result.trees).isEmpty()
    }

    @Test fun aChannelCanLinkToANeighbourButNeverBackToAnUpstreamInput() {
        val owner = PolicyScope.Device
        val edited = PolicyChannel("wire", "Выход", owner, PolicyTarget.Block)
        val first = PolicyChannel("source", "Вход", owner, PolicyTarget.Channel("wire"))
        val sink = PolicyChannel("next", "Резерв", owner, PolicyTarget.Block)
        val source = PolicyNode(
            "protected", conditions = host("mail.example"),
            protected = true, title = "Почта", target = PolicyTarget.Channel("source")
        )
        val policy = NetworkPolicy(device = PolicyTree(owner, listOf(source)), channels = listOf(edited, first, sink))
        val memory = ExpertFormMemory()
        var saved: NetworkPolicy? = null
        rule.setContent {
            FixtureTheme {
                ExpertChannelEditor(edited, policy, bundle, memory, {}) { _, next ->
                    saved = next
                    null
                }
            }
        }
        rule.onNodeWithTag("channel_source:0").performScrollTo().performClick()
        rule.onNodeWithText("Откуда приходит трафик").assertIsDisplayed()
        capture("android-expert-channel-input.png", true)
        rule.onNodeWithText("Назад").performClick()
        rule.onNodeWithTag("expert_channel_delete").assertDoesNotExist()
        rule.onNodeWithTag("expert_target").performScrollTo().performClick()
        rule.onNodeWithText("Канал · Вход").assertDoesNotExist()
        rule.onNodeWithText("Напрямую").assertIsNotEnabled()
        capture("android-expert-wire-safety.png", true)
        rule.onNodeWithText("Канал · Резерв").performClick()
        rule.onNodeWithTag("expert_channel_save").performClick()
        rule.waitUntil(6_000) { saved != null }
        assertThat(saved!!.channels.first()).isEqualTo(edited.copy(target = PolicyTarget.Channel("next")))
    }

    @Test fun deletingAnUnlinkedChannelRequiresConfirmationAndACheckedWrite() {
        val edited = PolicyChannel("free", "Звонки", PolicyScope.Device, PolicyTarget.Block)
        val policy = NetworkPolicy(channels = listOf(edited))
        var saved: NetworkPolicy? = null
        var attempts = 0
        val memory = ExpertFormMemory()
        rule.setContent {
            FixtureTheme {
                ExpertChannelEditor(edited, policy, bundle, memory, {}) { _, next ->
                    if (++attempts == 1) {
                        "Запись не подтверждена"
                    } else {
                        saved = next
                        null
                    }
                }
            }
        }
        fun request() = rule.onNodeWithTag("expert_channel_delete").performScrollTo().performClick()
        request()
        rule.runOnIdle { assertThat(attempts).isEqualTo(0) }
        capture("android-expert-remove-wire.png", true)
        rule.onNodeWithTag("expert_channel_delete_confirm").performClick()
        rule.waitUntil(5_000) { attempts == 1 }
        rule.onNodeWithText("Запись не подтверждена").assertIsDisplayed()
        capture("android-expert-wire-write-error.png", true)
        rule.runOnIdle { assertThat(saved).isNull() }
        request()
        rule.onNodeWithTag("expert_channel_delete_confirm").performClick()
        rule.waitUntil(5_000) { saved != null }
        assertThat(saved!!.channels).isEmpty()
    }

    private fun capture(name: String, dialog: Boolean = false) {
        val file = File("build/reports/ui/$name")
        file.parentFile?.mkdirs()
        rule.runOnIdle {
            val activityView = rule.activity.window.decorView
            val windows = WindowInspector.getGlobalWindowViews().filter {
                it.visibility == View.VISIBLE &&
                    it.width in 1..8192 &&
                    it.height in 1..8192 &&
                    it.width.toLong() * it.height <= 32_000_000
            }
            val view = if (dialog) {
                requireNotNull(windows.lastOrNull { it !== activityView }) {
                    "Dialog capture must draw its actual visible window"
                }
            } else {
                activityView
            }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            recordFrame(name, view)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }
}

@Composable
private fun FixtureTheme(content: @Composable () -> Unit) {
    LerNetTheme {
        Surface(
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
        ) { content() }
    }
}
