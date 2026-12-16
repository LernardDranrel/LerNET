package app.lernet.engine.site

import app.lernet.engine.compile.SiteProbeAccounts
import app.lernet.engine.compile.SiteProbeGate
import app.lernet.routing.policy.PolicyFlowMatcher
import app.lernet.routing.policy.PolicyMatchResult
import app.lernet.routing.policy.PolicySimulationInput
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteProbeGateTest {
    @Test fun siteRefusalKeepsPriorityOfPositiveAndNegativeOrdinaryRules() {
        val ordinary = listOf(
            rule("""{"domain":["allow.example"],"outbound":"vpn"}"""),
            rule("""{"domain_suffix":["example"],"outbound":"direct"}"""),
            rule("""{"port":8443,"outbound":"vpn"}"""),
            rule("""{"domain":["exception.org"],"invert":true,"action":"reject"}"""),
        )
        val programs = listOf(ordinary, ordinary.reversed(), ordinary.drop(1), ordinary.take(1), emptyList())
        for (finalViaVpn in listOf(false, true)) {
            for (rules in programs) {
                assertSiteDecisions(rules, finalViaVpn)
            }
        }
    }

    private fun assertSiteDecisions(rules: List<JsonObject>, finalViaVpn: Boolean) {
        val guard = SiteProbeGate.rejectRule(rules, finalViaVpn)
        if (guard != null) assertTrue(SiteProbeAccounts.isSiteScoped(guard))
        for (host in listOf("allow.example", "blocked.example", "exception.org", "third.org")) {
            for (port in listOf(443, 8443, 80)) {
                val query = PolicySimulationInput(domain = host, destinationPort = port)
                val selected = rules.firstOrNull { matches(JsonObject(it - actionFields), query) }
                val expected = selected?.let { it["outbound"] == JsonPrimitive("vpn") } ?: finalViaVpn
                assertEquals("$host:$port $rules fallback=$finalViaVpn", !expected, denied(guard, query))
            }
        }
    }

    @Test fun thousandsOfAlternatingRulesStaySerializableAndKeepTheirOrder() {
        val ordinary = (0 until 4096).map { index ->
            val host = JsonArray(listOf(JsonPrimitive("node-$index.fixture.example")))
            val action = if (index % 2 == 0) "outbound" to JsonPrimitive("vpn") else "action" to JsonPrimitive("reject")
            JsonObject(mapOf("domain_suffix" to host, action))
        }
        val guard = requireNotNull(SiteProbeGate.rejectRule(ordinary, finalViaVpn = true))
        val parsed = Json.parseToJsonElement(guard.toString()).jsonObject
        listOf(0, 1, 1024, 1025, 2047, 4094, 4095, 4096).forEach { index ->
            assertEquals(
                "Rule $index", index < ordinary.size && index % 2 == 1,
                denied(parsed, PolicySimulationInput(domain = "node-$index.fixture.example"))
            )
        }
    }

    @Test fun consecutiveExactDomainsCanBeFoldedWithoutChangingFirstMatch() {
        val ordinary = listOf(
            rule("""{"domain":["same.example","allowed.example"],"outbound":"vpn"}"""),
            rule("""{"domain":["same.example","blocked.example"],"action":"reject"}"""),
            rule("""{"domain_suffix":["example"],"outbound":"direct"}"""),
            rule("""{"domain":["otherwise.example"],"outbound":"vpn"}"""),
        )
        val guard = requireNotNull(SiteProbeGate.rejectRule(ordinary, finalViaVpn = true))
        val expected = mapOf(
            "same.example" to false, "allowed.example" to false, "blocked.example" to true,
            "otherwise.example" to true, "outside.org" to false
        )
        expected.forEach { (domain, reject) -> assertEquals(domain, reject, denied(guard, PolicySimulationInput(domain = domain))) }
    }

    private fun denied(guard: JsonObject?, query: PolicySimulationInput): Boolean {
        if (guard == null) return false
        val conditions = if (guard["inbound"] != null) {
            JsonObject(guard - setOf("action", "inbound"))
        } else {
            (guard.getValue("rules") as JsonArray).last().jsonObject
        }
        return matches(conditions, query)
    }

    private fun matches(condition: JsonObject, query: PolicySimulationInput) =
        PolicyFlowMatcher.match(condition, query).result == PolicyMatchResult.MATCH

    private fun rule(raw: String) = Json.parseToJsonElement(raw).jsonObject
    private val actionFields = setOf("action", "outbound")
}
