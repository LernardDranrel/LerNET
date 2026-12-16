package app.lernet.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.Density
import app.lernet.desktop.expert.BranchRuleInspector
import app.lernet.desktop.expert.DesktopRuleBranches
import app.lernet.desktop.expert.InspectedRule
import app.lernet.desktop.expert.RuleInspectorActions
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.ConnectionNetworkChoice
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.ConnectionNetworkInventory
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.MatchJoin
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.DestinationCountry
import app.lernet.ui.controls.PcbFrame
import app.lernet.ui.controls.PcbModuleState
import app.lernet.ui.controls.PcbRulePanel
import app.lernet.ui.controls.RoutePcbModule
import app.lernet.ui.controls.SimulationNetworkEditor
import app.lernet.ui.controls.pcbRuleReadout
import app.lernet.ui.controls.rememberPcbPanelHeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class StudioNetworkRuleTest : StudioFixture() {
    @Test fun aSlotAndACardPromiseDifferentThingsBeforeAndAfterSelection() {
        val slot = ConnectionNetworkFacts("cellular", simSlot = 2, subscriptionName = "Работа")
        val esim = slot.copy(subscription = "phone:7")
        for (current in listOf(slot, esim)) {
            val updates = mutableListOf<ConnectionNetworkSelector>()
            val scene = networkScene(ConnectionNetworkInventory(current), updates::add)
            try {
                val known = current == esim
                val suffix = if (known) "esim" else "slot"
                scene.frame("windows-current-$suffix-125")
                val button = scene.label("network_current_label")
                assertEquals(known, "Работа" in button)
                assertEquals(!known, "любая SIM в слоте 2" in button)
                scene.invokeTag("network_use_current")
                val selected = updates.single()
                assertEquals(known, selected.matches(esim.copy(simSlot = 1)))
                assertEquals(!known, selected.matches(slot.copy(subscription = "phone:2")))
                val hint = scene.label("network_sim_hint")
                assertTrue(hint, if (known) "другом слоте" in hint else "любая SIM в слоте 2" in hint)
                scene.frame("windows-selected-$suffix-125")
            } finally {
                scene.close()
            }
        }
    }

    @Test fun aMenuCannotChooseASecondSlotWhileClosing() {
        val updates = mutableListOf<ConnectionNetworkSelector>()
        val scene = networkScene(ConnectionNetworkInventory(), updates::add)
        try {
            scene.invokeTag("network_sim_slot")
            val first = scene.action("network_sim_slot_option_1")
            val second = scene.action("network_sim_slot_option_2")
            first()
            second()
            first()
            assertEquals(listOf(1), updates.map { it.simSlot })
            repeat(6) { scene.frame() }
            scene.invokeTag("network_sim_slot")
            second()
            scene.invokeTag("network_sim_slot_option_2")
            assertEquals(listOf(1, 2), updates.map { it.simSlot })
        } finally {
            scene.close()
        }
    }

    @Test fun manualSimSlotRejectsOldTextCancelledAndRepeatedActions() {
        val updates = mutableListOf<ConnectionNetworkSelector>()
        val scene = networkScene(ConnectionNetworkInventory(), updates::add)
        try {
            fun number(text: String) {
                scene.invokeTag("network_sim_slot")
                scene.invokeTag("network_sim_slot_option_3")
                scene.changeText("network_sim_number", text)
                repeat(5) { scene.frame() }
            }
            number("3")
            val old = scene.action("network_sim_apply")
            scene.changeText("network_sim_number", "4")
            old()
            assertTrue(updates.isEmpty())
            repeat(5) { scene.frame() }
            val cancelled = scene.action("network_sim_apply")
            scene.action("network_sim_cancel")()
            cancelled()
            assertTrue(updates.isEmpty())
            repeat(5) { scene.frame() }
            number("5")
            cancelled()
            old()
            val apply = scene.action("network_sim_apply")
            apply()
            apply()
            assertEquals(listOf(5), updates.map { it.simSlot })
        } finally {
            scene.close()
        }
    }

    @Test fun filteringASimListRetiresAnOlderChoiceEvenBeforeTheNextFrame() {
        val updates = mutableListOf<ConnectionNetworkSelector>()
        val cards = (1..10).map { ConnectionNetworkChoice("id-$it", "Карта $it") }
        val scene = networkScene(ConnectionNetworkInventory(subscriptions = cards), updates::add)
        try {
            scene.invokeTag("network_subscription")
            val old = scene.action("choice:1")
            scene.changeText("choice_search", "Карта 9")
            old()
            assertTrue(updates.isEmpty())
            repeat(5) { scene.frame() }
            old()
            val choice = scene.action("choice:9")
            choice()
            choice()
            assertEquals(listOf("id-9"), updates.map { it.subscription })
        } finally {
            scene.close()
        }
    }

    @Test fun networkExamplesDistinguishCardsWithTheSameNameAndIgnoreAliasOnlyChanges() {
        val same = "0".repeat(64)
        val home = ConnectionNetworkSelector("cellular", subscription = "$same:1", subscriptionName = "Работа")
        val office = home.copy(subscription = "$same:2")
        fun branch(id: String, network: ConnectionNetworkSelector, kind: ConditionKind = ConditionKind.CONNECTION_NETWORK) =
            PolicyNode(
                id, title = id,
                conditions = RuleConditions(blocks = listOf(ConditionBlock(kind, connection = network))),
                target = PolicyTarget.Direct
            )
        val nodes = listOf(
            branch("Первый", home), branch("Второй", office), branch("Копия", home.copy(subscriptionName = "Старое")),
            branch("Скрытый", home.copy(subscription = "$same:3"), ConditionKind.PORT)
        )
        val policy = NetworkPolicy(device = PolicyTree(PolicyScope.Device, nodes, PolicyTarget.Block))
        val current = mutableStateOf(ConnectionNetworkFacts("cellular", subscription = office.subscription, subscriptionName = "Новая"))
        val scene = ImageComposeScene(440, 620, Density(1f, 1.25f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    Column { SimulationNetworkEditor(current.value, policy, true) { current.value = requireNotNull(it) } }
                }
            }
        }
        try {
            repeat(4) { scene.frame() }
            val key = "network_rule_example"
            val selected = scene.tag(key).config[SemanticsProperties.ContentDescription].single()
            assertTrue(selected, selected.endsWith("Работа · …000000:2"))
            assertFalse(same in selected)
            scene.invokeTag(key)
            assertFalse(runCatching { scene.tag("${key}_option_2") }.isSuccess)
            scene.frame("windows-network-identities-125")
            scene.invokeTag("${key}_option_0")
            assertEquals(home.subscription, current.value.subscription)
            assertEquals("Работа", current.value.subscriptionName)
            assertTrue(scene.tag(key).config[SemanticsProperties.ContentDescription].single().endsWith("Работа · …000000:1"))
        } finally {
            scene.close()
        }
    }

    @Test fun boardPartKeepsItsFullPrintAndHitAreaWhenTallerThanTheWindow() {
        val blocks = (1..28).map { ConditionBlock(ConditionKind.DOMAIN, listOf("service-$it.example")) }
        val panel = PcbRulePanel("Корпоративная сеть", pcbRuleReadout(RuleConditions(blocks = blocks), false, emptyList()))
        val width = 408f
        var height = 0f
        var clicks = 0
        val scale = mutableStateOf(.23f)
        val scene = ImageComposeScene(320, 340, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                val measure = rememberPcbPanelHeight()
                val zoom = scale.value
                height = measure(panel, width)
                val place = Offset((320f - width * zoom) / 2f, 324f - height * zoom)
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()) {
                        RouteEditorPositioned(Offset.Zero, RouteCanvasTransform(zoom, place)) {
                            RoutePcbModule(
                                panel,
                                "VPN",
                                "1",
                                PcbModuleState(enabled = true, selected = false, matched = false),
                                PcbFrame(width, height, Modifier.testTag("test-module").clickable { clicks++ }),
                            )
                        }
                    }
                }
            }
        }
        try {
            for (zoom in listOf(.23f, .72f)) {
                scale.value = zoom
                repeat(6) { scene.frame() }
                val bounds = scene.tag("test-module").boundsInRoot
                val caption = "windows-pcb-long-" + if (zoom < .5f) "whole" else "end"
                scene.frame(caption)
                assertTrue(height > 2 * 340f)
                assertEquals(width * zoom, bounds.width, 1f)
                assertEquals(324f, bounds.bottom, 1f)
                val point = Offset(160f, 310f)
                scene.pointer(PointerEventType.Move, point, false)
                scene.pointer(PointerEventType.Press, point, true)
                scene.pointer(PointerEventType.Release, point, false)
                assertEquals(if (zoom < .5f) 1 else 2, clicks)
            }
        } finally {
            scene.close()
        }
    }

    @Test fun anImportedConditionCanBeReadAndSearchedWithoutScrollingPastFiveThousandItemsToEdit() {
        val values = (1..5200).map { "site-$it.department.office.example" }
        val rules = RuleConditions(
            MatchJoin.AND, listOf(ConditionBlock(ConditionKind.DOMAIN, values), ConditionBlock(ConditionKind.PORT, listOf("!443")))
        )
        val node = PolicyNode("import", title = "Филиалы", conditions = rules)
        val branches = DesktopRuleBranches(PolicyTree(PolicyScope.Device, listOf(node)))
        var edits = 0
        val scene = ImageComposeScene(688, 824, Density(2f, 1.25f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    BranchRuleInspector(
                        InspectedRule(node, branches = branches, status = null, destination = "VPN"),
                        Modifier.fillMaxSize(),
                        InspectorDismissal(),
                        controls = RuleInspectorActions(
                            focusId = null,
                            go = { error("Unexpected navigation") },
                            onEdit = { edits++ },
                            onAdd = null,
                        ),
                        actions = {},
                    )
                }
            }
        }
        try {
            repeat(5) { scene.frame() }
            scene.frame("windows-pcb-giant-inspector")
            scene.invokeTag("condition-directory")
            assertEquals(0, edits)
            scene.frame("windows-pcb-conditions-all")
            scene.changeText("condition-filter", "  SITE-5200.  ")
            repeat(5) { scene.frame() }
            assertEquals(values.last(), scene.label("condition-entry-0-5199"))
            assertTrue(runCatching { scene.tag("condition-entry-0-0") }.isFailure)
            assertEquals("1 из 5201", scene.label("condition-filter-count"))
            scene.frame("windows-pcb-conditions-found")
            scene.changeText("condition-filter", "!443")
            repeat(5) { scene.frame() }
            assertEquals("!443", scene.label("condition-entry-1-0"))
            scene.changeText("condition-filter", "unused.example")
            repeat(5) { scene.frame() }
            assertEquals("0 из 5201", scene.label("condition-filter-count"))
            scene.invokeTag("condition-directory-close")
            assertEquals(0, edits)
            scene.invokeTag("condition-directory")
            scene.tag("condition-entry-0-0")
            scene.invokeTag("condition-directory-close")
            scene.invokeTag("inspector-edit")
            assertEquals(1, edits)
        } finally {
            scene.close()
        }
    }

    @Test fun changingAHostOrItsScopeRetiresTheOldConfirmation() {
        val saved = mutableListOf<ConditionBlock>()
        val scene = patternScene(ConditionBlock(ConditionKind.DOMAIN), saved::add)
        try {
            scene.invokeTag("pattern_add")
            scene.changeText("pattern_input", "office.example")
            repeat(5) { scene.frame() }
            val exact = scene.action("pattern_apply")
            scene.action("pattern_suffix_true")()
            exact()
            assertTrue(saved.isEmpty())
            repeat(5) { scene.frame() }
            val wildcard = scene.action("pattern_apply")
            scene.action("pattern_cancel")()
            wildcard()
            assertTrue(saved.isEmpty())
            repeat(5) { scene.frame() }
            scene.invokeTag("pattern_add")
            scene.changeText("pattern_input", "office.example")
            repeat(4) { scene.frame() }
            val old = scene.action("pattern_apply")
            scene.changeText("pattern_input", "media.example")
            old()
            assertTrue(saved.isEmpty())
            repeat(4) { scene.frame() }
            old()
            val apply = scene.action("pattern_apply")
            apply()
            apply()
            assertEquals(listOf(listOf("media.example")), saved.map { it.values })
        } finally {
            scene.close()
        }
    }

    @Test fun anOldLinkHintCannotReplaceANewDomain() {
        val saved = mutableListOf<ConditionBlock>()
        val scene = patternScene(ConditionBlock(ConditionKind.DOMAIN), saved::add)
        try {
            scene.invokeTag("pattern_add")
            scene.changeText("pattern_input", "https://office.example/path")
            repeat(5) { scene.frame() }
            val extract = scene.action("pattern_host")
            scene.changeText("pattern_input", "safe.example")
            extract()
            repeat(5) { scene.frame() }
            assertEquals("safe.example", scene.label("pattern_summary"))
            scene.invokeTag("pattern_apply")
            assertEquals(listOf("safe.example"), saved.single().values)
        } finally {
            scene.close()
        }
    }

    @Test fun applyingCountriesRequiresTheReviewedSelectionAndOneDecision() {
        val saved = mutableListOf<ConditionBlock>()
        val scene = patternScene(ConditionBlock(ConditionKind.GEOIP), saved::add)
        try {
            scene.invokeTag("country_open")
            scene.changeText("country_query", "nl")
            repeat(5) { scene.frame() }
            val empty = scene.action("country_apply")
            scene.action("country_item_nl")()
            empty()
            assertTrue(saved.isEmpty())
            repeat(5) { scene.frame() }
            empty()
            assertTrue(saved.isEmpty())
            val ready = scene.action("country_apply")
            ready()
            ready()
            assertEquals(listOf(listOf("nl")), saved.map { it.values })
        } finally {
            scene.close()
        }
    }

    @Test fun closingTheObservedCountryChooserCannotEraseTheFact() {
        val saved = mutableListOf<String?>()
        val scene = ImageComposeScene(520, 720, Density(1f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) { Column { DestinationCountry("DE", saved::add) } }
            }
        }
        try {
            repeat(4) { scene.frame() }
            scene.invokeTag("country_fact")
            val clear = scene.action("country_clear")
            scene.action("country_back")()
            clear()
            assertTrue(saved.isEmpty())
            repeat(5) { scene.frame() }
            scene.invokeTag("country_fact")
            scene.changeText("country_query", "nl")
            repeat(5) { scene.frame() }
            val choose = scene.action("country_item_nl")
            choose()
            choose()
            assertEquals(listOf("NL"), saved)
        } finally {
            scene.close()
        }
    }
}
