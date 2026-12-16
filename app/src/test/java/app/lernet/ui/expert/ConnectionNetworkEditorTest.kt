package app.lernet.ui.expert

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import app.lernet.R
import app.lernet.config.transfer.TransferBundle
import app.lernet.engine.policy.ExpertConnectionObservation
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.review.recordFrame
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionCodec
import app.lernet.routing.ConditionKind
import app.lernet.routing.ConnectionNetworkChoice
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.ConnectionNetworkInventory
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.ConnectionNetworkEditor
import app.lernet.ui.controls.LocalConnectionNetworkInventory
import app.lernet.ui.controls.LocalRequestConnectionNetworkAccess
import app.lernet.ui.theme.LerNetTheme
import java.io.File
import org.junit.Assert
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class ConnectionNetworkEditorTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val office = ConnectionNetworkSelector("wifi", ssid = "CompanyOffice")
    private val branch = PolicyNode(
        "office", title = "Офис",
        conditions = RuleConditions(
            blocks = listOf(
                ConditionBlock(ConditionKind.CONNECTION_NETWORK, connection = office)
            )
        ),
        target = PolicyTarget.Direct
    )
    private val policy = NetworkPolicy(device = PolicyTree(PolicyScope.Device, listOf(branch), PolicyTarget.Block))
    private val bundle = TransferBundle(scope = "all", groups = emptyList(), profiles = emptyList(), rules = emptyList())
    private val inventory = ConnectionNetworkInventory(
        current = ConnectionNetworkFacts(
            "cellular", simSlot = 2,
            subscription = "test-phone:7", subscriptionName = "Работа eSIM"
        ),
        subscriptions = listOf(ConnectionNetworkChoice("test-phone:7", "Работа eSIM"))
    )

    @Test fun editedWifiNamePersistsAsAnExactNetworkCondition() {
        var saved: PolicyNode? = null
        ui.setContent {
            LerNetTheme {
                ExpertRuleEditor(
                    branch, PolicyScope.Device, bundle, policy,
                    onCommit = { next, _ ->
                        saved = next
                        null
                    }, onDismiss = {}
                )
            }
        }
        ui.onNodeWithTag("network_ssid").performScrollTo().performTextReplacement("CompanyOffice-Guest")
        ui.onNodeWithTag("expert_rule_save_draft").performClick()
        ui.waitUntil(5_000) { saved != null }
        val restored = ConditionCodec.decodeStrict(ConditionCodec.encode(saved!!.conditions))
        assertEquals(ConnectionNetworkSelector("wifi", ssid = "CompanyOffice-Guest"), restored.blocks.single().connection)
    }

    @Test fun localSsidDraftSurvivesActivityRecreationAndCommitsOnlyOnSave() {
        val restoration = StateRestorationTester(ui)
        val memory = ExpertFormMemory()
        var saved: PolicyNode? = null
        restoration.setContent {
            LerNetTheme {
                ExpertRuleEditor(
                    branch, PolicyScope.Device, bundle, policy,
                    onCommit = { next, _ ->
                        saved = next
                        null
                    }, onDismiss = {}, formMemory = memory
                )
            }
        }
        ui.onNodeWithTag("network_ssid").performScrollTo().performTextReplacement("Guest-Rotate")
        restoration.emulateSavedInstanceStateRestore()
        ui.onNode(hasSetTextAction() and hasText("Guest-Rotate")).performScrollTo().assertIsDisplayed()
        ui.runOnIdle { assertEquals(null, saved) }
        ui.onNodeWithTag("expert_rule_save_draft").performClick()
        ui.waitUntil(5_000) { saved != null }
        assertEquals("Guest-Rotate", saved!!.conditions.blocks.single().connection?.ssid)
    }

    @Test fun switchingToEthernetDiscardsTheOldWifiIdentityAndPersistsTheWiredTransport() {
        var saved: PolicyNode? = null
        ui.setContent {
            LerNetTheme {
                ExpertRuleEditor(
                    branch, PolicyScope.Device, bundle, policy,
                    onCommit = { next, _ ->
                        saved = next
                        null
                    }, onDismiss = {}
                )
            }
        }
        ui.onNodeWithTag("network_transport").performScrollTo().performTouchInput { click(center) }
        ui.onNodeWithText("Ethernet").performTouchInput { click(center) }
        ui.onNodeWithTag("network_ssid").assertDoesNotExist()
        ui.onNodeWithTag("expert_rule_save_draft").performClick()
        ui.waitUntil(5_000) { saved != null }
        val restored = ConditionCodec.decodeStrict(ConditionCodec.encode(saved!!.conditions))
        assertEquals(ConnectionNetworkSelector("ethernet"), restored.blocks.single().connection)
    }

    @Test fun currentEsimFromTheRealBranchEditorSurvivesSavingWithoutPinningItsSlot() {
        var saved: PolicyNode? = null
        ui.setContent {
            LerNetTheme {
                CompositionLocalProvider(LocalConnectionNetworkInventory provides inventory) {
                    ExpertRuleEditor(branch, PolicyScope.Device, bundle, policy, onCommit = { next, _ ->
                        saved = next
                        null
                    }, onDismiss = {})
                }
            }
        }
        ui.onNodeWithTag("network_transport").performScrollTo().performClick()
        ui.onNodeWithText("Мобильная сеть").performClick()
        ui.onNodeWithTag("network_use_current").performScrollTo().assertIsDisplayed()
        capture("android-current-esim")
        ui.onNodeWithTag("network_use_current").performScrollTo().performClick()
        ui.onNodeWithTag("network_subscription").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Работа eSIM", useUnmergedTree = true).assertExists()
        ui.onNodeWithTag("network_sim_hint").performScrollTo().assertIsDisplayed()
            .assertTextContains("другом слоте", substring = true)
        capture("android-selected-esim")
        ui.onNodeWithText(ui.activity.getString(R.string.expert_editor_conditions)).performScrollTo()
        capture("android-network-editor")
        ui.onNodeWithTag("expert_rule_save_draft").performClick()
        ui.waitUntil(5_000) { saved != null }
        assertEquals(
            ConnectionNetworkSelector("cellular", subscription = "test-phone:7", subscriptionName = "Работа eSIM"),
            ConditionCodec.decodeStrict(ConditionCodec.encode(saved!!.conditions)).blocks.single().connection
        )
    }

    @Test fun anUnidentifiedCardIsShownAndSavedAsAnyCardInThatSlot() {
        var saved: PolicyNode? = null
        val now = ConnectionNetworkFacts("cellular", simSlot = 2, subscriptionName = "Работа eSIM")
        ui.setContent {
            LerNetTheme {
                CompositionLocalProvider(LocalConnectionNetworkInventory provides ConnectionNetworkInventory(now)) {
                    ExpertRuleEditor(branch, PolicyScope.Device, bundle, policy, onCommit = { next, _ ->
                        saved = next
                        null
                    }, onDismiss = {})
                }
            }
        }
        ui.onNodeWithTag("network_transport").performScrollTo().performClick()
        ui.onNodeWithText("Мобильная сеть").performClick()
        ui.onNodeWithTag("network_use_current").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Выбрать текущее подключение · любая SIM в слоте 2", useUnmergedTree = true).assertExists()
        ui.onNodeWithText("Работа eSIM", substring = true, useUnmergedTree = true).assertDoesNotExist()
        capture("android-current-slot")
        ui.onNodeWithTag("network_use_current").performClick()
        ui.onNodeWithTag("network_sim_hint").performScrollTo().assertIsDisplayed()
            .assertTextContains("любая SIM в слоте 2", substring = true)
        capture("android-selected-slot")
        ui.onNodeWithTag("expert_rule_save_draft").performClick()
        ui.waitUntil(5_000) { saved != null }
        val onlySlot = ConditionCodec.decodeStrict(ConditionCodec.encode(saved!!.conditions)).blocks.single().connection!!
        assertEquals(ConnectionNetworkSelector("cellular", simSlot = 2), onlySlot)
        Assert.assertTrue(onlySlot.matches(now.copy(subscription = "phone:3", subscriptionName = "Другая")))
        Assert.assertFalse(onlySlot.matches(now.copy(simSlot = 1)))
    }

    @Test fun simSlotAndSearchableNetworkListsKeepTheIdentityChosenByTheUser() {
        var current = ConnectionNetworkSelector("cellular", simSlot = 2)
        val selected = mutableStateOf(current)
        val cards = (1..180).map { ConnectionNetworkChoice("id-$it", if (it <= 2) "Работа" else "SIM $it") }
        val choices = mutableStateOf(inventory.copy(subscriptions = cards))
        val requested = mutableListOf<String>()
        ui.setContent {
            LerNetTheme {
                CompositionLocalProvider(
                    LocalConnectionNetworkInventory provides choices.value,
                    LocalRequestConnectionNetworkAccess provides { requested += it }
                ) {
                    ConnectionNetworkEditor(selected.value) { updated ->
                        current = updated
                        selected.value = updated
                    }
                }
            }
        }
        fun tap(tag: String) = ui.onNodeWithTag(tag).performClick()
        tap("network_sim_slot")
        tap("network_sim_slot_option_3")
        ui.onNodeWithTag("network_sim_number").performTextReplacement("0")
        ui.onNodeWithTag("network_sim_apply").assertIsNotEnabled()
        assertEquals(2, current.simSlot)
        ui.onNodeWithTag("network_sim_number").performTextReplacement("4")
        tap("network_sim_cancel")
        assertEquals(2, current.simSlot)
        tap("network_sim_slot")
        tap("network_sim_slot_option_3")
        ui.onNodeWithTag("network_sim_number").assertTextContains("2")
        ui.onNodeWithTag("network_sim_number").performTextReplacement("4")
        tap("network_sim_apply")
        assertEquals(4, current.simSlot)
        tap("network_sim_slot")
        tap("network_sim_slot_option_0")
        assertEquals(null, current.simSlot)
        tap("network_subscription")
        ui.onNodeWithTag("choice_search").performTextReplacement("Работа")
        ui.onNodeWithText("Работа · id-2").assertIsDisplayed()
        capture("android-network-identities")
        ui.runOnIdle { choices.value = choices.value.copy(subscriptions = cards.reversed()) }
        ui.onNodeWithTag("choice_search").assertDoesNotExist()
        assertEquals("", current.subscription)
        tap("network_subscription")
        ui.onNodeWithTag("choice_search").performTextReplacement("SIM 179")
        ui.onNode(hasText("SIM 179") and !hasSetTextAction()).performClick()
        assertEquals("id-179", current.subscription)
        assertEquals("SIM 179", current.subscriptionName)
        ui.runOnIdle {
            selected.value = ConnectionNetworkSelector("ethernet", adapter = " ")
            choices.value = ConnectionNetworkInventory(accessHints = mapOf("ethernet" to "Нет доступа к имени сети"))
        }
        ui.onNodeWithText("Проверь сохранённый код").assertIsDisplayed()
        tap("network_adapter")
        tap("network_adapter_option_0")
        assertEquals(ConnectionNetworkSelector("ethernet"), current)
        ui.onNodeWithText("Доступ к сведениям о сети").performClick()
        assertEquals(listOf("ethernet"), requested)
    }

    @Test fun theRuleEditorCombinesWifiTransportAndPortFromTheMenusWithoutRawTokens() {
        var saved: PolicyNode? = null
        ui.setContent {
            LerNetTheme {
                ExpertRuleEditor(
                    branch, PolicyScope.Device, bundle, policy,
                    onCommit = { next, _ ->
                        saved = next
                        null
                    }, onDismiss = {}
                )
            }
        }
        fun tap(tag: String) = ui.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()
        tap("rule_add_condition")
        tap("rule_add_NETWORK")
        tap("route_network_tcp")
        tap("rule_add_condition")
        tap("rule_add_PORT")
        tap("route_value_add")
        tap("route_port_443")
        ui.onNodeWithTag("route_value_accept").assertIsEnabled().performClick()
        ui.onNodeWithTag("route_network_tcp").performScrollTo()
        capture("android-network-rule-mixed")
        ui.onNodeWithTag("expert_rule_save_draft").performClick()
        ui.waitUntil(5_000) { saved != null }
        val restored = ConditionCodec.decodeStrict(ConditionCodec.encode(saved!!.conditions))
        assertEquals(
            branch.conditions.copy(
                blocks = branch.conditions.blocks + listOf(
                    ConditionBlock(ConditionKind.NETWORK, listOf("tcp")),
                    ConditionBlock(ConditionKind.PORT, listOf("443"))
                )
            ),
            restored
        )
    }

    @Test fun anInvalidNetworkCannotMasqueradeAsAConfirmedSimulation() {
        val memory = ExpertFormMemory()
        ui.setContent {
            LerNetTheme {
                ExpertScreen(
                    ExpertUiState(ExpertRuntimeState(saved = policy), bundle),
                    remember { SnackbarHostState() },
                    navigation = ExpertNavigation(
                        onVpn = {},
                        selectedSection = ExpertSection.SIMULATION,
                        onSectionChange = {},
                    ),
                    session = ExpertSessionActions(
                        onIntent = {},
                        onStart = {},
                        onExport = {},
                        onAndroidSettings = {},
                        permissionDenied = false,
                    ),
                    formMemory = memory,
                )
            }
        }
        ui.onNodeWithTag("simulation_create").performScrollTo().performClick()
        ui.onNodeWithTag("network_rule_example").performScrollTo().performClick()
        ui.onNodeWithText("Wi-Fi · CompanyOffice").performClick()
        ui.onNodeWithTag("network_ssid").performScrollTo().performTextReplacement("я".repeat(17))
        ui.onNodeWithTag("simulation_run").assertIsNotEnabled()
        ui.onNodeWithText("Проверь сеть примера", substring = true).assertExists()
        ui.onNodeWithTag("network_ssid").performTextReplacement("я".repeat(16))
        ui.onNodeWithTag("simulation_run").assertIsEnabled()
    }

    @Test fun aMissingNetworkOffersAllPossibleBranchesWithoutPretendingThereIsAWinner() {
        val memory = ExpertFormMemory()
        ui.setContent {
            LerNetTheme {
                ExpertScreen(
                    ExpertUiState(ExpertRuntimeState(saved = policy), bundle),
                    remember { SnackbarHostState() },
                    navigation = ExpertNavigation(
                        onVpn = {},
                        selectedSection = ExpertSection.SIMULATION,
                        onSectionChange = {},
                    ),
                    session = ExpertSessionActions(
                        onIntent = {},
                        onStart = {},
                        onExport = {},
                        onAndroidSettings = {},
                        permissionDenied = false,
                    ),
                    formMemory = memory,
                )
            }
        }
        ui.onNodeWithTag("simulation_create").performScrollTo().performClick()
        ui.onNodeWithTag("simulation_edit").performScrollTo().performClick()
        ui.onNodeWithTag("simulation_run").performScrollTo().performClick()
        ui.waitUntil(10_000) { memory.preview.value != null }
        val result = requireNotNull(memory.preview.value).second
        assertEquals(null, result.selected)
        assertEquals(2, result.candidates.size)
        ui.onNodeWithTag("possible_branches").performScrollTo().performClick()
        capture("android-expert-possible-branches")
        ui.onNodeWithTag("choice:0").assertTextContains("Офис", substring = true)
        ui.onNodeWithTag("choice:1").assertTextContains("По умолчанию", substring = true).performScrollTo().performClick()
        ui.onNodeWithText("Возможные ветки · 2 из 2").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Условия подходят", substring = true).assertExists()
        capture("android-expert-unsure-branch")
        assertEquals(null, memory.preview.value?.second?.selected)
        ui.onNodeWithTag("simulation_edit").performScrollTo().performClick()
        ui.onNodeWithTag("network_transport").performScrollTo().performClick()
        ui.onNodeWithText("Сеть не распознана").performClick()
        ui.onNodeWithTag("simulation_run").performScrollTo().performClick()
        ui.waitUntil(10_000) { memory.preview.value?.second?.target?.target == PolicyTarget.Block }
        ui.onNodeWithTag("possible_branches").assertDoesNotExist()
        ui.onNodeWithTag("network_transport").performScrollTo().performClick()
        ui.onNodeWithText("Не задана").performClick()
        ui.onNodeWithTag("simulation_run").performScrollTo().performClick()
        ui.waitUntil(10_000) { memory.preview.value?.second?.candidates?.size == 2 }
        assertEquals(null, memory.preview.value?.second?.selected)
    }

    @Test fun simulatorRunsTheSameExampleInOfficeAndPublicWifi() {
        val memory = ExpertFormMemory()
        ui.setContent {
            LerNetTheme {
                CompositionLocalProvider(LocalConnectionNetworkInventory provides inventory) {
                    ExpertScreen(
                        ExpertUiState(ExpertRuntimeState(saved = policy), bundle),
                        remember { SnackbarHostState() },
                        navigation = ExpertNavigation(
                            onVpn = {},
                            selectedSection = ExpertSection.SIMULATION,
                            onSectionChange = {},
                        ),
                        session = ExpertSessionActions(
                            onIntent = {},
                            onStart = {},
                            onExport = {},
                            onAndroidSettings = {},
                            permissionDenied = false,
                        ),
                        formMemory = memory,
                    )
                }
            }
        }
        ui.onNodeWithTag("simulation_create").performScrollTo().performClick()
        ui.onNodeWithTag("network_rule_example").performScrollTo().performClick()
        ui.onNodeWithText("Wi-Fi · CompanyOffice").performClick()
        fun run(expected: PolicyTarget) {
            ui.onNodeWithText(ui.activity.getString(R.string.expert_simulation_run)).performScrollTo().performClick()
            ui.waitUntil(10_000) { memory.preview.value?.second?.target?.target == expected }
        }
        run(PolicyTarget.Direct)
        ui.onNodeWithTag("simulation_result_network").performScrollTo().assertIsDisplayed().assertTextEquals("Wi-Fi · CompanyOffice")
        capture("android-network-simulation-office")
        ui.onNodeWithTag("network_ssid").performScrollTo()
        ui.onNode(hasSetTextAction() and hasText("CompanyOffice")).performTextReplacement("Public Wi-Fi")
        ui.onNodeWithTag("simulation_edit").performScrollTo().performClick()
        run(PolicyTarget.Block)
        ui.onNodeWithTag("simulation_result_network").performScrollTo().assertIsDisplayed().assertTextEquals("Wi-Fi · Public Wi-Fi")
        capture("android-network-simulation")
    }

    @Test fun purgingAnEditedHistoryExampleKeepsOnlyTheValuesTypedByTheUser() {
        val row = ExpertConnectionObservation(
            "42", application = "Плеер",
            destination = "old.example", domain = "old.example", destinationPort = 8443, protocol = "tcp",
            decision = "По правилу", active = false, startedAtMs = 8000, policyRevision = policy.revision,
            destinationIp = "192.0.2.9", packageNames = listOf("private.work.player")
        )
        val runtime = mutableStateOf(ExpertRuntimeState(saved = policy, connections = listOf(row)))
        val memory = ExpertFormMemory()
        ui.setContent {
            LerNetTheme {
                ExpertScreen(
                    ExpertUiState(runtime.value, bundle),
                    remember { SnackbarHostState() },
                    navigation = ExpertNavigation(
                        onVpn = {},
                        selectedSection = ExpertSection.SIMULATION,
                        onSectionChange = {},
                    ),
                    session = ExpertSessionActions(
                        onIntent = {},
                        onStart = {},
                        onExport = {},
                        onAndroidSettings = {},
                        permissionDenied = false,
                    ),
                    formMemory = memory,
                )
            }
        }
        ui.onNodeWithTag("simulation_history").performScrollTo().performClick()
        ui.onNodeWithTag("flow_history_item_0").performClick()
        ui.onNodeWithTag("simulation_edit").performScrollTo().performClick()
        ui.onNodeWithTag("simulation_domain").performScrollTo().performTextReplacement("new.example")
        Assert.assertTrue(ui.onAllNodesWithText("private.work.player").fetchSemanticsNodes().isNotEmpty())
        ui.runOnIdle { runtime.value = runtime.value.copy(historyChange = 1, connections = emptyList()) }
        ui.onNodeWithTag("simulation_domain").assertTextContains("new.example")
        ui.onNodeWithText("private.work.player").assertDoesNotExist()
        ui.onNodeWithText("8443").assertDoesNotExist()
        ui.onNodeWithText("192.0.2.9").assertDoesNotExist()
    }

    @Test fun frozenHistoryPicksTheIntendedConnectionAndDoesNotReturnAfterPurge() {
        val row = ExpertConnectionObservation(
            "3", application = "Плеер",
            destination = "2001:db8::7", destinationPort = 8443, protocol = "tcp", decision = "По правилу",
            active = false, startedAtMs = 8000, policyRevision = policy.revision, nodeIds = listOf("office"),
            destinationIp = "2001:db8::7", packageNames = listOf("sample.work.player")
        )
        val older = row.copy(id = "2", startedAtMs = 6000, destination = "news.example", packageNames = emptyList())
        val runtime = mutableStateOf(
            ExpertRuntimeState(
                saved = policy, appliedPolicy = policy,
                connections = listOf(older, row), connectionHistoryTruncated = true
            )
        )
        val memory = ExpertFormMemory()
        ui.setContent {
            LerNetTheme {
                ExpertScreen(
                    ExpertUiState(runtime.value, bundle),
                    remember { SnackbarHostState() },
                    navigation = ExpertNavigation(
                        onVpn = {},
                        selectedSection = ExpertSection.SIMULATION,
                        onSectionChange = {},
                    ),
                    session = ExpertSessionActions(
                        onIntent = {},
                        onStart = {},
                        onExport = {},
                        onAndroidSettings = {},
                        permissionDenied = false,
                    ),
                    formMemory = memory,
                )
            }
        }
        ui.onNodeWithTag("simulation_create").performScrollTo().performClick()
        ui.onNodeWithTag("simulation_history").performScrollTo().performClick()
        ui.onNodeWithTag("flow_history_item_0").assertTextContains("[2001:db8::7]:8443")
        ui.runOnIdle {
            runtime.value = runtime.value.copy(
                connections = runtime.value.connections +
                    row.copy(id = "4", startedAtMs = 9000, destination = "added.example")
            )
        }
        val search = ui.onNodeWithTag("flow_history_search")
        search.performTextReplacement("no match")
        ui.onNodeWithText("Совпадений нет", substring = true).assertExists()
        search.performTextReplacement("sample.work")
        ui.onNodeWithTag("flow_history_item_1").assertDoesNotExist()
        capture("android-expert-history-picker")
        ui.onNodeWithTag("flow_history_item_0").assertTextContains("[2001:db8::7]:8443").performClick()
        ui.onNodeWithTag("recorded_route_proof").performScrollTo().assertIsDisplayed()
        ui.onNodeWithTag("simulation_history").assertTextContains("[2001:db8::7]:8443", substring = true)
        ui.runOnIdle { runtime.value = runtime.value.copy(historyChange = 1, connections = emptyList()) }
        ui.onNodeWithTag("recorded_route_proof").assertDoesNotExist()
        ui.onNodeWithText("[2001:db8", substring = true).assertDoesNotExist()
        ui.onNodeWithTag("simulation_history").performScrollTo().performClick()
        ui.onNodeWithText("В истории пока нет", substring = true).assertIsDisplayed()
        ui.onNodeWithTag("flow_history_close").performClick()
    }

    private fun capture(name: String) {
        ui.waitForIdle()
        ui.runOnIdle {
            // A dismissed nested dialog remains ShadowDialog's latest, although its parent is still on top.
            val view = WindowInspector.getGlobalWindowViews().lastOrNull {
                it.isShown && it.width > 0 && it.height > 0 && it !== ui.activity.window.decorView
            } ?: ui.activity.window.decorView
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(image))
                val corner = image.getPixel(0, 0)
                check(
                    (1 until image.width step 10).any { x ->
                        (1 until image.height step 12).any { y -> image.getPixel(x, y) != corner }
                    }
                ) { "Blank capture $name" }
                recordFrame(name, view)
                val file = File("build/reports/ui/$name.png")
                requireNotNull(file.parentFile).mkdirs()
                file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                image.recycle()
            }
        }
    }
}
