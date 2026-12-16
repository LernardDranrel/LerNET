package app.lernet.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionCodec
import app.lernet.routing.ConditionKind
import app.lernet.routing.MatchJoin
import app.lernet.routing.RouteAction
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleConditions
import app.lernet.routing.RuleMatch
import app.lernet.routing.RuleNode
import app.lernet.routing.policy.BoardPacketPreview
import app.lernet.routing.policy.PolicyFlowMatcher
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.ui.controls.RouteDecisionButton
import app.lernet.ui.controls.RouteValueEditor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class StudioRouteValueTest : StudioFixture() {
    @Test fun changingTheMeaningOfAPortDisarmsTheOldButton() {
        val saved = mutableListOf<ConditionBlock>()
        val scene = routeEditor(ConditionBlock(ConditionKind.PORT), saved::add)
        try {
            scene.invokeTag("route_value_add")
            scene.invokeTag("route_port_443")
            val old = scene.action("route_value_accept")
            scene.action("route_exclude_true")()
            old()
            assertTrue(saved.isEmpty())
            repeat(5) { scene.frame() }
            old()
            assertTrue(saved.isEmpty())
            val fresh = scene.action("route_value_accept")
            fresh()
            fresh()
            assertEquals(listOf(listOf("!443")), saved.map { it.values })
        } finally {
            scene.close()
        }
    }

    @Test fun editingTheBatchBeforeTheNextFrameCannotApproveEitherVersion() {
        val saved = mutableListOf<ConditionBlock>()
        val scene = routeEditor(ConditionBlock(ConditionKind.CIDR), saved::add)
        try {
            scene.invokeTag("route_prefix_batch")
            fun update(text: String) {
                assertTrue(scene.tag("route_prefix_values").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text)))
            }
            update("192.0.2.0/24")
            repeat(4) { scene.frame() }
            val old = scene.action("route_batch_accept")
            update("!198.51.100.19/24")
            old()
            assertTrue(saved.isEmpty())
            repeat(4) { scene.frame() }
            val fresh = scene.action("route_batch_accept")
            old()
            assertTrue(saved.isEmpty())
            fresh()
            fresh()
            assertEquals(listOf(listOf("!198.51.100.0/24")), saved.map { it.values })
        } finally {
            scene.close()
        }
    }

    @Test fun cancellingTheSplitMustKeepTheOriginalGateAndBothExceptions() {
        val ports = ConditionBlock(ConditionKind.PORT, listOf("!443", "!80"))
        val conditions = mutableStateOf(RuleConditions(blocks = listOf(ports)))
        val changes = mutableListOf<RuleConditions>()
        val scene = ImageComposeScene(568, 852, Density(1f, 1.25f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        RouteConditionsEditor(conditions.value, {
                            changes.add(it)
                            conditions.value = it
                        }, ConditionKind.entries)
                    }
                }
            }
        }
        try {
            repeat(6) { scene.frame() }
            assertTrue(scene.label("condition-warning-0").contains("Порт 443 подходит под «Кроме 80»"))
            scene.frame("windows-route-exclusions")
            scene.invokeTag("condition-split-0")
            assertEquals("Порт 443 больше не подойдёт.", scene.label("condition-split-example"))
            scene.frame("windows-route-exclusions-review")
            val stale = scene.action("condition-split-accept")
            scene.action("condition-split-cancel")()
            stale()
            assertTrue(changes.isEmpty())
            repeat(5) { scene.frame() }
            assertEquals(MatchJoin.OR, conditions.value.join)
            scene.invokeTag("condition-split-0")
            val accept = scene.action("condition-split-accept")
            accept()
            accept()
            assertEquals(1, changes.size)
            assertEquals(MatchJoin.AND, conditions.value.join)
            assertEquals(listOf("!443", "!80"), conditions.value.blocks.map { it.values.single() })
        } finally {
            scene.close()
        }
    }

    @Test fun portNetworkAndDecisionAreReachableInTheNarrowDesktopLayout() {
        val port = mutableStateOf(ConditionBlock(ConditionKind.PORT))
        val network = mutableStateOf(ConditionBlock(ConditionKind.NETWORK))
        val scene = ImageComposeScene(690, 710, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        RouteValueEditor(port.value) { port.value = it }
                        RouteValueEditor(network.value) { network.value = it }
                        if (port.value.filled() && network.value.filled()) {
                            val conditions = RuleConditions(MatchJoin.AND, listOf(port.value, network.value))
                            val rules = listOf(
                                RuleNode(
                                    "office", null, true, 0, ConditionCodec.project(conditions),
                                    RouteAction.PROXY, conditions = conditions
                                ),
                                RuleNode("other", null, true, 1, RuleMatch(), RouteAction.DIRECT)
                            )
                            val program = BoardPacketPreview.vpn(rules, PolicyScope.Device, RoutePlatform.WINDOWS)
                            RouteDecisionButton(PolicyFlowMatcher.preview(program, PolicySimulationInput(destinationPort = 443))) {
                                if (it == "office") "Рабочие приложения" else "Остальные пакеты"
                            }
                        }
                    }
                }
            }
        }
        try {
            repeat(4) { scene.frame() }
            scene.press("route_network_tcp")
            assertEquals(listOf("tcp"), network.value.values)
            scene.press("route_value_add")
            scene.invokeTag("route_port_443")
            scene.frame("port-443-690")
            scene.invokeTag("route_value_accept")
            assertEquals(listOf("443"), port.value.values)
            scene.press("route_decision_open")
            scene.invokeTag("route_decision_rule_0")
            scene.frame("decision-missing-690")
            scene.invokeTag("route_decision_close")
            scene.press("route_network_udp")
            assertEquals(listOf("tcp", "udp"), network.value.values)
            scene.press("route_network_tcp")
            assertEquals(listOf("udp"), network.value.values)
        } finally {
            scene.close()
        }
    }
}
