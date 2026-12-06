package app.lernet.engine.compile

import app.lernet.engine.policy.PolicyConfigAssembler
import app.lernet.engine.policy.PolicyDnsProjection
import app.lernet.routing.ConditionJson
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.RouteAction
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Once a VPN rule depends on the uplink, apply the same ordered branches before resolving a name. */
internal object ConnectionNetworkDns {
    fun apply(dns: JsonObject, routeRules: List<JsonObject>, otherwise: RouteAction): JsonObject {
        val rules = buildList {
            for (route in routeRules) {
                val action = when {
                    route["action"] == JsonPrimitive("reject") -> RouteAction.BLOCK
                    route["outbound"] == JsonPrimitive("direct") -> RouteAction.DIRECT
                    else -> RouteAction.PROXY
                }
                val match = PolicyDnsProjection.project(JsonObject(route - setOf("action", "outbound")))
                // Before a DNS reply there is no destination address. Same policy as Expert DNS.
                if (!match.inexact || action == RouteAction.BLOCK) addAll(branch(match.condition, action, dns))
            }
            addAll(branch(JsonObject(emptyMap()), otherwise, dns))
        }
        return JsonObject(dns + mapOf("rules" to JsonArray(rules), "disable_cache" to JsonPrimitive(true)))
    }

    fun usesUplink(rule: JsonObject): Boolean = ConnectionNetworkSelector.FIELD in rule ||
        (rule["rules"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().any(::usesUplink)

    private fun branch(condition: JsonObject, action: RouteAction, dns: JsonObject): List<JsonObject> {
        fun result(fields: Map<String, JsonElement>) = JsonObject(condition + fields)
        fun resolver(tag: JsonElement) = result(mapOf("action" to JsonPrimitive("route"), "server" to tag))
        return when (action) {
            RouteAction.BLOCK -> listOf(result(mapOf("action" to JsonPrimitive("reject"))))
            RouteAction.DIRECT -> listOf(resolver(JsonPrimitive(DnsBlock.DIRECT_TAG)))
            RouteAction.PROXY -> {
                val profileRules = (dns["rules"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                val scoped = profileRules.map { profileRule ->
                    val actions = profileRule.filterKeys { it in PolicyConfigAssembler.DNS_ACTION_FIELDS }
                    val predicate = JsonObject(profileRule - actions.keys)
                    val joined = ConditionJson.andAll(listOf(condition, predicate).filter { it.isNotEmpty() })
                    JsonObject(joined + actions)
                }
                scoped + resolver(dns.getValue("final"))
            }
        }
    }
}
