package app.lernet.engine.policy

import app.lernet.engine.compile.EnginePlatform
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.MatchJoin
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyDnsProjectionTest : PolicyAssemblyFixture() {
    @Test fun lookupDoesNotConfuseItsOwnSocketWithTheFutureConnection() {
        val port = ConditionBlock(ConditionKind.PORT, listOf("443", "8443:8445"))
        val network = ConditionBlock(ConditionKind.NETWORK, listOf("tcp"))
        val host = ConditionBlock(ConditionKind.DOMAIN, listOf("example.org"))
        val blocked = PolicyNode(
            "limit", target = PolicyTarget.Block,
            conditions = RuleConditions(
                MatchJoin.AND, listOf(port, network)
            )
        )
        for (platform in EnginePlatform.entries) {
            fun assemble(node: PolicyNode): JsonObject {
                val policy = NetworkPolicy(device = PolicyTree(PolicyScope.Device, listOf(node), PolicyTarget.Direct))
                val result = PolicyConfigAssembler.assemble(workspace(policy), platform)
                assertTrue(result.errors.toString(), result.isValid)
                val route = rules(result).first { "port_range" in it }
                assertEquals(JsonPrimitive("tcp"), route.getValue("network").jsonArray.single())
                val dns = root(result.policyJson).getValue("dns").jsonObject
                val decisions = dns.getValue("rules").jsonArray
                assertFalse(decisions.toString().contains("\"port_range\""))
                assertFalse(decisions.toString().contains("\"network\""))
                assertTrue(result.notes.any { it.contains("транспорт") })
                return dns
            }
            val ordinary = assemble(blocked)
            assertFalse(
                ordinary.getValue("rules").jsonArray.any {
                    it.jsonObject["action"] == JsonPrimitive("reject") && it.jsonObject.size == 1
                }
            )
            val throughExit = assemble(
                blocked.copy(
                    target = PolicyTarget.Profile("de"), protected = true,
                    conditions = blocked.conditions.copy(blocks = listOf(port, network, host))
                )
            )
            val selected = throughExit.getValue("rules").jsonArray.map { it.jsonObject }
                .first { "example.org" in it.toString() && it["server"] != null }
            assertTrue(
                throughExit.getValue("servers").jsonArray.any {
                    it.jsonObject["tag"] == selected["server"] && "detour" in it.jsonObject
                }
            )
        }
    }

    @Test fun currentDnsCanProveOneArmButCannotProveAnInvertedPacketCondition() {
        val original = Json.parseToJsonElement(
            """{"type":"logical","mode":"or","rules":[{"network":["udp"]},{"domain":["a.test"]}]}"""
        ).jsonObject
        val ordinary = requireNotNull(PolicyDnsProjection.forRoute(original, protected = false))
        assertEquals(Json.parseToJsonElement("""{"domain":["a.test"]}"""), ordinary.condition)
        assertTrue(requireNotNull(PolicyDnsProjection.forRoute(original, protected = true)).condition.isEmpty())
        val inverted = JsonObject(original + ("invert" to JsonPrimitive(true)))
        assertTrue(PolicyDnsProjection.forRoute(inverted, protected = false) == null)
    }

    @Test fun networkRulesAlsoSelectTheDnsBranchAndIsolateEarlierAnswers() {
        val wifi = ConnectionNetworkSelector("wifi", ssid = "CompanyOffice")
        val office = PolicyNode(
            "office",
            conditions = RuleConditions(
                blocks = listOf(
                    ConditionBlock(ConditionKind.CONNECTION_NETWORK, connection = wifi)
                )
            ),
            target = PolicyTarget.Direct
        )
        val policy = NetworkPolicy(device = PolicyTree(PolicyScope.Device, listOf(office), PolicyTarget.Block))
        for (platform in EnginePlatform.entries) {
            val compiled = PolicyConfigAssembler.assemble(workspace(policy), platform)
            assertTrue(compiled.errors.toString(), compiled.isValid)
            val dns = root(compiled.policyJson).getValue("dns").jsonObject
            assertEquals(JsonPrimitive(true), dns["disable_cache"])
            val decisions = (dns.getValue("rules") as JsonArray).map { it.jsonObject }
            val direct = decisions.indexOfFirst {
                it["lernet_network"] == wifi.runtimeJson() && it["server"] == JsonPrimitive("dns-direct")
            }
            assertTrue(decisions.toString(), direct >= 0)
            assertTrue(decisions.drop(direct + 1).any { it["action"] == JsonPrimitive("reject") && "lernet_network" !in it })
        }
    }

    @Test
    fun `negated exact DNS predicates preserve logical inversion`() {
        val condition = Json.parseToJsonElement("""{"type":"logical","mode":"and","rules":[{"domain":["one.example"]}],"invert":true}""")
            .jsonObject
        val projected = PolicyDnsProjection.project(condition)
        assertFalse(projected.inexact)
        assertEquals(condition, projected.condition)
    }

    @Test
    fun `protected app policy allows only safe unknown owner DNS and rejects unknown non DNS`() {
        val conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.APP, listOf("org.telegram.messenger"))))
        val node = PolicyNode("app", conditions = conditions, target = PolicyTarget.Profile("de"), protected = true)
        val config = PolicyConfigAssembler.assemble(
            workspace(NetworkPolicy(device = PolicyTree(PolicyScope.Device, listOf(node)))),
            EnginePlatform.ANDROID
        )
        assertTrue(config.errors.toString(), config.isValid)
        val route = root(config.policyJson).getValue("route").jsonObject
        assertEquals("package", route.getValue("lernet_owner_guard").jsonPrimitive.content)
        val guard = rules(config).indexOfFirst { it.containsKey("package_name_regex") }
        val hijack = rules(config).indexOfFirst { it["action"]?.jsonPrimitive?.content == "hijack-dns" }
        assertTrue(guard > hijack)
        assertEquals("reject", rules(config)[guard].getValue("action").jsonPrimitive.content)
        assertEquals("true", route.getValue("lernet_unknown_owner_dns_safe").jsonPrimitive.content)
        assertEquals("false", route.getValue("auto_detect_interface").jsonPrimitive.content)
        assertEquals("false", root(config.ingressJson).getValue("route").jsonObject.getValue("auto_detect_interface").jsonPrimitive.content)
        val dns = root(config.policyJson).getValue("dns").jsonObject
        val dnsRules = (dns.getValue("rules") as JsonArray).map { it.jsonObject }
        val catchall = dnsRules.indexOfFirst { "package_name_regex" in it && it["action"]?.jsonPrimitive?.content == "reject" }
        assertTrue(catchall > 0)
        val servers = (dns.getValue("servers") as JsonArray).map { it.jsonObject }.associateBy { it.getValue("tag").jsonPrimitive.content }
        dnsRules.take(catchall).filter { "server" in it }.forEach { rule ->
            val server = servers.getValue(rule.getValue("server").jsonPrimitive.content)
            assertTrue(server.getValue("detour").jsonPrimitive.content in config.exits.map { it.tag })
        }
    }

    @Test
    fun `explicit app block denies DNS even without protected checkbox and explains broad impact`() {
        val app = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.APP, listOf("blocked.app"))))
        val policy = NetworkPolicy(
            device = PolicyTree(
                PolicyScope.Device,
                listOf(
                    PolicyNode(
                        "deny", conditions = app,
                        target = PolicyTarget.Block
                    )
                )
            )
        )
        val config = PolicyConfigAssembler.assemble(workspace(policy), EnginePlatform.ANDROID)
        assertTrue(config.errors.toString(), config.isValid)
        val dnsRules = root(config.policyJson).getValue("dns").jsonObject.getValue("rules") as JsonArray
        assertTrue(dnsRules.any { it.jsonObject["action"]?.jsonPrimitive?.content == "reject" && it.jsonObject.keys == setOf("action") })
        assertTrue(config.notes.any { "другие программы" in it })
        assertEquals("package", root(config.policyJson).getValue("route").jsonObject.getValue("lernet_owner_guard").jsonPrimitive.content)
    }

    @Test
    fun `protected owner DNS does not rely on the system resolver retaining application identity`() {
        val original = Json.parseToJsonElement("""{"package_name":["org.telegram.messenger"],"domain":["inside.example"]}""").jsonObject
        val projection = PolicyDnsProjection.project(original)
        assertTrue(projection.inexact)
        assertFalse(projection.condition.containsKey("package_name"))
        assertEquals(original["domain"], projection.condition["domain"])
        val onlyOwner = PolicyDnsProjection.project(Json.parseToJsonElement("""{"package_name":["org.telegram.messenger"]}""").jsonObject)
        assertTrue(onlyOwner.condition.isEmpty())
    }
}
