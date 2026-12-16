package app.lernet.routing.policy

import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.RouteAction
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleConditions
import app.lernet.routing.RuleMatch
import app.lernet.routing.RuleNode
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BoardPacketPreviewTest {
    private val scope = PolicyScope.Profile("primary")
    private val office = ConnectionNetworkSelector("wifi", ssid = "CompanyOffice")

    @Test
    fun `a test packet uses the compiler priority, conditional parents and named outcomes`() {
        val nodes = listOf(
            rule("office", priority = 0, action = RouteAction.DIRECT).copy(
                conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.CONNECTION_NETWORK, connection = office))),
            ),
            rule("media", priority = 1, match = RuleMatch(domainSuffixes = listOf("example.test"))),
            rule("chat", "media", 0, RouteAction.PROXY, RuleMatch(domains = listOf("chat.example.test")), "relay"),
            rule("media-rest", "media", 1, RouteAction.BLOCK),
            rule("tail", priority = 2, action = RouteAction.PROXY),
        )
        for (platform in RoutePlatform.entries) {
            val program = BoardPacketPreview.vpn(nodes, scope, platform)
            assertThat(program.isValid).isTrue()
            fun packet(host: String, ssid: String) = PolicySimulationInput(
                domain = host,
                connection = ConnectionNetworkFacts("wifi", ssid = ssid)
            )
            val chat = PolicyFlowMatcher.preview(program, packet("chat.example.test", "Guest"))
            assertThat(chat.nodeIds).containsExactly("media", "chat").inOrder()
            assertThat(chat.target?.channelId).isEqualTo("relay")
            val officeVisit = PolicyFlowMatcher.preview(program, packet("chat.example.test", "CompanyOffice"))
            assertThat(officeVisit.nodeIds).containsExactly("office")
            assertThat(officeVisit.target?.target).isEqualTo(PolicyTarget.Direct)
            val fallback = PolicyFlowMatcher.preview(program, packet("public.test", "Guest"))
            assertThat(fallback.nodeIds).containsExactly("tail")
            assertThat(fallback.target?.target).isEqualTo(PolicyTarget.CurrentExit)
            val incomplete = PolicyFlowMatcher.preview(program, PolicySimulationInput(domain = "public.test", connectionObserved = false))
            assertThat(incomplete.confidence).isEqualTo(PolicyPreviewConfidence.INCOMPLETE)
            assertThat(incomplete.nodeIds).isEmpty()
        }
    }

    @Test fun onlyAnActiveUplinkConditionDisablesTheImplicitLanShortcut() {
        val uplink = RuleConditions(
            blocks = listOf(
                ConditionBlock(ConditionKind.CONNECTION_NETWORK, connection = office),
                ConditionBlock(ConditionKind.DOMAIN, listOf("portal.example")),
            )
        )
        for (platform in RoutePlatform.entries) {
            val foreignMatch = if (platform == RoutePlatform.WINDOWS) {
                RuleMatch(apps = listOf("app.mail"))
            } else {
                RuleMatch(processes = listOf("Mail.exe"))
            }
            fun before(parentMatch: RuleMatch, enabled: Boolean): VpnEntryDecision? {
                val program = BoardPacketPreview.vpn(
                    listOf(
                        rule("root", priority = 0, match = parentMatch).copy(enabled = enabled),
                        rule("child", "root", 0).copy(conditions = uplink),
                        rule("rest", "root", 1, RouteAction.BLOCK),
                        rule("tail", priority = 1, action = RouteAction.BLOCK),
                    ),
                    scope, platform
                )
                assertThat(program.errors).isEmpty()
                val packet = RouteTestSeries.parse(
                    "portal.office.example:443=10.4.3.2",
                    PolicySimulationInput(connection = ConnectionNetworkFacts("wifi", ssid = "CompanyOffice"))
                )
                return RouteTestSeries.run(program, packet, emptyMap(), VpnEntryRules(platform, emptyList()))
                    .single().preview.beforeBoard
            }
            val localMatch = RuleMatch(domainSuffixes = listOf("office.example"))
            assertThat(before(localMatch, true)).isNull()
            assertThat(before(localMatch, false)).isEqualTo(VpnEntryDecision.LOCAL_ADDRESS)
            assertThat(before(foreignMatch, true)).isEqualTo(VpnEntryDecision.LOCAL_ADDRESS)
        }
    }

    @Test
    fun `a profile board evaluates the selected scope and retains its real exit`() {
        val tree = PolicyTree(
            scope, listOf(PolicyNode("tail", otherwise = true, target = PolicyTarget.CurrentExit)),
            defaultTarget = PolicyTarget.CurrentExit
        )
        val policy = NetworkPolicy(trees = listOf(tree))
        val program = BoardPacketPreview.expert(policy, scope, PolicyInventory(setOf("primary"), emptyMap()), RoutePlatform.WINDOWS)
        val preview = PolicyFlowMatcher.preview(program, PolicySimulationInput(domain = "office.test"))
        assertThat(preview.confidence).isEqualTo(PolicyPreviewConfidence.MATCHED)
        assertThat(preview.nodeIds).containsExactly("tail")
        assertThat(preview.target?.target).isEqualTo(PolicyTarget.Profile("primary"))
    }

    private fun rule(
        id: String,
        parent: String? = null,
        priority: Int,
        action: RouteAction = RouteAction.PROXY,
        match: RuleMatch = RuleMatch(),
        pipe: String = ""
    ) = RuleNode(id, parent, true, priority, match, action, pipe)
}
