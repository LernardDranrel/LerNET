package app.lernet.ui.routes

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionCodec
import app.lernet.routing.ConditionKind
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.MatchJoin
import app.lernet.routing.RouteAction
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleConditions
import app.lernet.routing.RuleMatch
import app.lernet.routing.RuleNode
import app.lernet.routing.policy.BoardPacketPreview
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyInventory
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyRoutePreview
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.VpnEntryDecision
import app.lernet.routing.policy.VpnEntryRules
import app.lernet.ui.controls.PcbLibraryRevision
import app.lernet.ui.controls.PcbPacketDialog
import app.lernet.ui.controls.PcbProbeCatalog
import app.lernet.ui.controls.PcbProbeMemory
import app.lernet.ui.controls.PcbProbeReadout
import app.lernet.ui.controls.PcbProbeResult
import app.lernet.ui.controls.PcbProbeSource
import app.lernet.ui.controls.packetOwners
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w320dp-h700dp-mdpi")
class RouteProbeInteractionTest : RouteValueFixture() {
    @Test fun aDisappearingConnectionChoiceCannotTurnIntoAProbeFromAnUnspecifiedNetwork() {
        val wifi = ConnectionNetworkSelector("wifi", ssid = "Офис")
        val branch = PolicyNode(
            "office",
            conditions = RuleConditions(
                blocks = listOf(
                    ConditionBlock(ConditionKind.CONNECTION_NETWORK, connection = wifi)
                )
            ),
            target = PolicyTarget.Direct
        )
        var tree by mutableStateOf(PolicyTree(PolicyScope.Device, listOf(branch), defaultTarget = PolicyTarget.Block))
        var sent = 0
        val memory = PcbProbeMemory()
        content(1.25f) {
            val catalog = PcbProbeCatalog(tree)
            PcbPacketDialog(
                PcbProbeSource(catalog.networks, catalog = catalog),
                {
                    BoardPacketPreview.vpn(
                        listOf(RuleNode("else", null, true, 0, RuleMatch(), RouteAction.BLOCK)),
                        PolicyScope.Device, RoutePlatform.ANDROID
                    )
                },
                { sent++ },
                {},
                memory,
            )
        }
        tag("pcb-probe-destination").performTextReplacement("docs.example")
        click("pcb-probe-options")
        click("pcb-probe-network")
        ui.onNode(hasText("Wi-Fi · Офис") and hasAnyAncestor(hasTestTag("choice_list"))).performClick()
        ui.runOnIdle { tree = tree.copy(nodes = emptyList()) }
        tag("pcb-probe-run").assertIsNotEnabled()
        ui.onNodeWithText("В правилах больше нет сети «Wi-Fi · Офис».").performScrollTo().assertIsDisplayed()
        capture("android-packet-stale-network")
        val keys = listOf("", "tcp", "udp", "icmp").map { tag("pcb-probe-transport-" + it) }
        keys.last().performScrollTo()
        val areas = keys.map { it.assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        assertTrue("No horizontal scrolling is needed for transport", areas.all { it.width >= 48f })
        assertEquals(areas[0].left, areas[2].left, 1f)
        assertTrue(areas[0].bottom <= areas[2].top + 1f)
        keys[1].performTouchInput { click(center) }
        keys[1].assertIsSelected()
        keys[3].performTouchInput { click(center) }
        keys[3].assertIsSelected()
        keys[0].performClick()
        capture("android-packet-transport-grid")
        ui.runOnIdle { assertEquals(0, sent) }
        click("pcb-network-stale")
        tag("pcb-probe-destination").assertTextContains("docs.example")
        tag("pcb-probe-run").assertIsEnabled().performClick()
        ui.waitUntil(8_000) { sent == 1 }
        tag("pcb-network-stale").assertDoesNotExist()
    }

    @Test fun aChangedChannelNeverPublishesTheOldResultAndARepositionKeepsTheComparison() {
        val scope = PolicyScope.Device
        val tree = PolicyTree(scope, defaultTarget = PolicyTarget.Channel("link"))
        val channel = PolicyChannel("link", "Касса", scope, PolicyTarget.Profile("one"))
        val original = NetworkPolicy(device = tree, channels = listOf(channel))
        val moved = original.copy(device = tree.copy(positions = mapOf("root" to PolicyCanvasPoint(100f, 20f))))
        val changed = moved.copy(channels = listOf(channel.copy(target = PolicyTarget.Profile("two"))))
        val generation = PcbLibraryRevision()
        fun catalog(policy: NetworkPolicy) = PcbProbeCatalog(
            policy.device, policy, generation,
            profiles = mapOf("one" to "Север", "two" to "Юг")
        )
        assertEquals(catalog(original).revision, catalog(moved).revision)
        assertNotEquals(catalog(original).revision, catalog(changed).revision)
        assertNotEquals(catalog(original).revision, PcbProbeCatalog(tree, original, PcbLibraryRevision()).revision)
        var policy by mutableStateOf(original)
        val entered = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        val history = PcbProbeMemory()
        var published: PolicyRoutePreview? = null
        content {
            val current = policy
            PcbPacketDialog(
                PcbProbeSource(emptyList(), catalog = catalog(current)),
                {
                    entered.countDown()
                    check(proceed.await(8, TimeUnit.SECONDS))
                    BoardPacketPreview.expert(current, scope, PolicyInventory(setOf("one", "two"), emptyMap()), RoutePlatform.ANDROID)
                },
                { published = it },
                {},
                history,
            )
        }
        try {
            tag("pcb-probe-destination").performTextReplacement("docs.example\nnews.example")
            tag("pcb-probe-run").performClick()
            ui.waitUntil(5_000) { entered.count == 0L }
            ui.runOnIdle { policy = changed }
            ui.waitForIdle()
        } finally {
            proceed.countDown()
        }
        ui.waitUntil(8_000) { ui.onAllNodesWithTag("pcb-probe-stale").fetchSemanticsNodes().isNotEmpty() }
        tag("pcb-probe-destination").assertTextContains("docs.example", substring = true)
        tag("pcb-probe-run").performClick()
        ui.waitUntil(8_000) { ui.onAllNodesWithTag("pcb-series-summary").fetchSemanticsNodes().isNotEmpty() }
        tag("pcb-series-row-0").assertTextContains("Канал «Касса» → Кассета «Юг»", substring = true)
        capture("packet-series-names")
        ui.runOnIdle { policy = original }
        tag("pcb-series-row-0").assertDoesNotExist()
        tag("pcb-probe-stale").assertExists()
        tag("pcb-probe-run").performClick()
        ui.waitUntil(8_000) { ui.onAllNodesWithTag("pcb-series-summary").fetchSemanticsNodes().isNotEmpty() }
        ui.runOnIdle { policy = moved }
        tag("pcb-series-row-0").assertTextContains("Было · Выход · Канал «Касса» → Кассета «Юг»")
        tag("pcb-series-row-0").assertTextContains("Кассета «Север»", substring = true)
        assertNull(published)
        tag("pcb-series-row-0").performClick()
        assertEquals(PolicyTarget.Profile("one"), published?.target?.target)
    }

    @Test fun changingTheVpnListInvalidatesTheAnswerButKeepsTheTestAndItsComparison() {
        val tree = PolicyTree(PolicyScope.Device)
        val app = "org.example.mail"
        val exceptions = mutableStateOf(listOf(app))
        val rules = listOf(RuleNode("tail", null, true, 0, RuleMatch(), RouteAction.BLOCK))
        val preview = mutableStateOf<PolicyRoutePreview?>(null)
        val memory = PcbProbeMemory()
        content(1.25f) {
            val catalog = PcbProbeCatalog(tree, vpn = VpnEntryRules(RoutePlatform.ANDROID, exceptions.value))
            if (preview.value == null) {
                PcbPacketDialog(
                    PcbProbeSource(emptyList(), platform = RoutePlatform.ANDROID, catalog = catalog),
                    {
                        BoardPacketPreview.vpn(rules, PolicyScope.Device, RoutePlatform.ANDROID)
                    },
                    { preview.value = it },
                    {},
                    memory,
                )
            } else {
                PcbProbeReadout(
                    PcbProbeResult(requireNotNull(preview.value), 1), catalog = catalog,
                    onClear = { preview.value = null }
                )
            }
        }
        tag("pcb-probe-destination").performTextReplacement("docs.example:443")
        click("pcb-probe-options")
        tag("pcb-probe-owner").performScrollTo().performTextReplacement("!org.example.mail")
        tag("pcb-probe-run").assertIsNotEnabled()
        click("pcb-probe-options")
        tag("pcb-probe-run").assertIsNotEnabled()
        click("pcb-probe-exceptions")
        ui.onNodeWithText(app).performTouchInput { click(center) }
        tag("pcb-probe-run").assertIsEnabled().performClick()
        ui.waitUntil(8000) { preview.value != null }
        ui.runOnIdle {
            assertEquals(PolicyTarget.Block, preview.value?.target?.target)
            assertEquals(VpnEntryDecision.EXCLUDED_PACKAGE, preview.value?.beforeBoard)
            assertNull(PcbProbeResult(requireNotNull(preview.value), 1).onBoard)
        }
        tag("pcb-probe-readout").performTouchInput { click(center) }
        tag("route_decision_priority").assertTextContains("Приложения через VPN", substring = true)
        capture("android-vpn-exception-details")
        tag("route_decision_close").performClick()
        tag("pcb-clear-result").performClick()
        tag("pcb-probe-run").performClick()
        ui.waitUntil(8000) { ui.onAllNodesWithTag("pcb-series-summary").fetchSemanticsNodes().isNotEmpty() }
        ui.runOnIdle { exceptions.value = emptyList() }
        tag("pcb-probe-stale").assertExists()
        tag("pcb-probe-exceptions").assertDoesNotExist()
        tag("pcb-probe-destination").assertTextContains("docs.example:443")
        tag("pcb-probe-run").performClick()
        ui.waitUntil(8000) { ui.onAllNodesWithTag("pcb-series-summary").fetchSemanticsNodes().isNotEmpty() }
        tag("pcb-series-row-0").performScrollTo().assertTextContains("Изменилось решение до схемы")
            .assertTextContains("Было · Вне VPN", substring = true)
        capture("android-vpn-exception-delta")
        tag("pcb-series-row-0").performClick()
        ui.runOnIdle {
            assertNull(preview.value?.beforeBoard)
            assertNotNull(PcbProbeResult(requireNotNull(preview.value), 2).onBoard)
        }
    }

    @Test fun packetCanSupplyOwnerAndTransportAndOpenTheExactDecisionFromTheBoard() {
        val special = RuleConditions(
            MatchJoin.AND,
            listOf(
                ConditionBlock(ConditionKind.DOMAIN, listOf("chat.example")),
                ConditionBlock(ConditionKind.PORT, listOf("440:444")),
                ConditionBlock(ConditionKind.NETWORK, listOf("tcp")),
                ConditionBlock(ConditionKind.APP, listOf("app.private")),
            )
        )
        val rules = listOf(
            RuleNode("except", null, true, 0, RuleMatch(domains = listOf("news.example")), RouteAction.DIRECT),
            RuleNode("chat", null, true, 1, ConditionCodec.project(special), RouteAction.BLOCK, conditions = special),
            RuleNode("other", null, true, 2, RuleMatch(), RouteAction.PROXY),
        )
        val preview = mutableStateOf<PolicyRoutePreview?>(null)
        val owners = packetOwners(listOf(PolicyNode("chat", conditions = special)), RoutePlatform.ANDROID)
        assertEquals(listOf("app.private"), owners)
        var attempt = 0
        content {
            if (preview.value == null) {
                PcbPacketDialog(
                    PcbProbeSource(emptyList(), platform = RoutePlatform.ANDROID, knownOwners = owners),
                    {
                        if (attempt++ == 0) error("This must never appear in the UI")
                        BoardPacketPreview.vpn(rules, PolicyScope.Device, RoutePlatform.ANDROID)
                    },
                    { preview.value = it },
                    {},
                )
            } else {
                PcbProbeReadout(
                    PcbProbeResult(requireNotNull(preview.value), 1),
                    title = { if (it == "chat") "Мессенджер" else "Новости" }
                )
            }
        }
        tag("pcb-probe-destination").performTextReplacement("chat.example:443 = 192.0.2.42")
        click("pcb-probe-options")
        click("pcb-probe-transport-tcp")
        click("pcb-probe-owners")
        ui.onNodeWithText("app.private").performClick()
        tag("pcb-probe-owner").performScrollTo().assertTextContains("app.private")
        capture("packet-properties-320")
        tag("pcb-probe-run").performClick()
        ui.waitUntil(8000) { ui.onAllNodesWithTag("pcb-probe-failed").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("This must never", substring = true).assertDoesNotExist()
        tag("pcb-probe-run").performClick()
        ui.waitUntil(8000) { preview.value != null }
        ui.runOnIdle {
            assertEquals(PolicyTarget.Block, preview.value?.target?.target)
            assertEquals(2, preview.value?.trace?.checked)
        }
        tag("pcb-probe-readout").performClick()
        tag("route_decision_rule_1").performClick()
        ui.onNodeWithText("Мессенджер").assertExists()
        ui.onNodeWithText("app.private").assertDoesNotExist()
        capture("decision-320")
        tag("route_decision").performScrollToNode(hasTestTag("route_decision_stop"))
        tag("route_decision_stop").assertIsDisplayed()
        tag("route_decision_close").performClick()
        tag("pcb-probe-readout").assertIsDisplayed()
    }
}
