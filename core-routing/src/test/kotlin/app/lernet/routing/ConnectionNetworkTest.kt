package app.lernet.routing

import app.lernet.routing.policy.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class ConnectionNetworkTest {
    private fun network(selector: ConnectionNetworkSelector) = ConditionBlock(ConditionKind.CONNECTION_NETWORK, connection = selector)
    private val office = ConnectionNetworkSelector("wifi", ssid = "CompanyOffice")

    @Test fun oneSiteFollowsTheActiveUnderlayAndTheExplicitOtherwiseOnBothPlatforms() {
        fun branch(id: String, order: Int, selector: ConnectionNetworkSelector, target: PolicyTarget) =
            PolicyNode(id, sortIndex = order, conditions = RuleConditions(MatchJoin.AND, listOf(
                ConditionBlock(ConditionKind.DOMAIN, listOf("team.example")), network(selector))), target = target)
        val cable = ConnectionNetworkSelector("ethernet", adapter = "94d05407-ae8a-45b0-a6be-29a1aed5f869", profile = "office-profile")
        val subscription = ConnectionNetworkSelector("cellular", subscription = "device-A:7", subscriptionName = "Работа eSIM")
        val nodes = listOf(branch("office", 0, office, PolicyTarget.Direct), branch("cable", 1, cable, PolicyTarget.Direct),
            branch("esim", 2, subscription, PolicyTarget.Profile("work")), branch("slot", 3, ConnectionNetworkSelector("cellular", simSlot = 2),
                PolicyTarget.Profile("travel")))
        val policy = NetworkPolicy(device = PolicyTree(PolicyScope.Device, nodes, PolicyTarget.Block))
        for (platform in RoutePlatform.entries) {
            val program = PolicyProgramCompiler.compile(policy, PolicyInventory(setOf("work", "travel"), emptyMap()), platform)
            assertTrue(program.errors.toString(), program.isValid)
            fun route(facts: ConnectionNetworkFacts, domain: String = "team.example") =
                PolicyFlowMatcher.preview(program, PolicySimulationInput(domain = domain, connection = facts)).target?.target
            assertEquals(PolicyTarget.Direct, route(ConnectionNetworkFacts("wifi", "CompanyOffice")))
            assertEquals(PolicyTarget.Block, route(ConnectionNetworkFacts("wifi", "companyoffice")))
            assertEquals(PolicyTarget.Block, route(ConnectionNetworkFacts("wifi")))
            assertEquals(PolicyTarget.Block, route(ConnectionNetworkFacts()))
            assertEquals(PolicyTarget.Block, route(ConnectionNetworkFacts("wifi", "CompanyOffice"), "other.example"))
            assertEquals(PolicyTarget.Direct, route(ConnectionNetworkFacts("ethernet", adapter = "{${cable.adapter.uppercase()}}", profile = "OFFICE-PROFILE")))
            assertEquals(PolicyTarget.Block, route(ConnectionNetworkFacts("ethernet", adapter = cable.adapter, profile = "station")))
            assertEquals(PolicyTarget.Block, route(ConnectionNetworkFacts("ethernet", adapter = cable.adapter)))
            for (slot in listOf(1, 2)) assertEquals(PolicyTarget.Profile("work"), route(ConnectionNetworkFacts("cellular", simSlot = slot, subscription = "device-A:7")))
            assertEquals(PolicyTarget.Profile("travel"), route(ConnectionNetworkFacts("cellular", simSlot = 2, subscription = "device-B:7")))
            assertEquals(PolicyTarget.Block, route(ConnectionNetworkFacts("cellular", simSlot = 1, subscription = "device-B:7")))
        }
    }

    @Test fun aStructuredOnlyBranchIsNeitherBlankNorOtherwiseAndRetainsIdentityAcrossTransfer() {
        val conditions = RuleConditions(blocks = listOf(network(office)))
        val saved = ConditionCodec.decodeStrict(ConditionCodec.encode(conditions))
        assertEquals(conditions, saved)
        val branch = RuleNode("wifi", null, true, 0, RuleMatch(), RouteAction.DIRECT, conditions = saved)
        val otherwise = RuleNode("rest", null, true, 1, RuleMatch(), RouteAction.BLOCK)
        val compiled = RouteCompiler.compile(listOf(branch, otherwise))
        assertTrue(compiled.errors.toString(), compiled.isValid)
        assertEquals(RouteAction.BLOCK, compiled.finalAction)
        assertEquals(office.runtimeJson(), RouteCompiler.toSingBoxRules(compiled, "tunnel").single()["lernet_network"])
        val incomplete = branch.copy(conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.CONNECTION_NETWORK))))
        assertFalse(RouteCompiler.compile(listOf(incomplete, otherwise)).isValid)
    }

    @Test fun emptyIdentityAndMalformedSelectorsCannotBecomeAnyNetwork() {
        for (json in listOf("""{"transport":"wifi","ssid":""}""", """{"transport":"ethernet","profile":"{}"}""",
                """{"transport":"wifi","sim_slot":2}""", """{"transport":"cellular","sim_slot":0}""",
                """{"transport":"ethernet","adapter":"{}"}""", """{"transport":"cellular","subscription":"a\nb"}""",
                """{"transport":"cellular","sim_slot":"1"}""", """{"transport":"ethernet","future":"x"}""")) {
            assertNull(json, ConnectionNetworkSelector.fromRuntime(Json.parseToJsonElement(json).jsonObject))
        }
        val raw = ConditionJson.of(RuleConditions(blocks = listOf(network(office))))
        assertEquals(PolicyMatchResult.UNKNOWN, PolicyFlowMatcher.match(raw, PolicySimulationInput(connectionObserved = false)).result)
        assertEquals(PolicyMatchResult.NO_MATCH, PolicyFlowMatcher.match(raw, PolicySimulationInput()).result)
        assertFalse(ConnectionNetworkSelector("ethernet", adapter = "eth0").matches(ConnectionNetworkFacts("ethernet", adapter = "ETH0")))
        assertTrue(ConnectionNetworkSelector("cellular").matches(ConnectionNetworkFacts("cellular")))
    }
}
