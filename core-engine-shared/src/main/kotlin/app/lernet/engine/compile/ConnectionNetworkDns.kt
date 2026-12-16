package app.lernet.engine.compile

import app.lernet.engine.policy.PolicyConfigAssembler
import app.lernet.engine.policy.PolicyDnsProjection
import app.lernet.routing.ConditionJson
import app.lernet.routing.RouteAction
import app.lernet.routing.policy.VpnEntryRules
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
                val match = PolicyDnsProjection.forRoute(JsonObject(route - setOf("action", "outbound")), protected = false)
                    ?: continue
                // Before a DNS reply there is no destination address. Same policy as Expert DNS.
                if (!match.inexact || action == RouteAction.BLOCK) addAll(branch(match.condition, action, dns))
            }
            addAll(branch(JsonObject(emptyMap()), otherwise, dns))
        }
        return JsonObject(dns + mapOf("rules" to JsonArray(rules), "disable_cache" to JsonPrimitive(true)))
    }

    /** Match only the direct rules that apply() could have produced, including a direct fallback. */
    fun restoreDirectBranches(root: JsonObject, original: JsonObject, prepared: JsonObject): JsonObject {
        val route = root["route"] as? JsonObject ?: return prepared
        val rules = (route["rules"] as? JsonArray)?.filterIsInstance<JsonObject>() ?: return prepared
        if (rules.none(::usesUplink)) return prepared
        return restoreRules(route, rules, original, prepared)
    }

    private fun restoreRules(
        route: JsonObject,
        rules: List<JsonObject>,
        original: JsonObject,
        prepared: JsonObject,
    ): JsonObject {
        val old = original["rules"] as? JsonArray
        val next = prepared["rules"] as? JsonArray
        if (original["disable_cache"] != JsonPrimitive(true) || old == null || next == null) return prepared
        if (old.size != next.size || old == next) return prepared
        val permitted = directBranches(rules, prepared)
        val fallback = if (route["final"] == JsonPrimitive("direct")) {
            branch(JsonObject(emptyMap()), RouteAction.DIRECT, prepared).single()
        } else {
            null
        }
        val verified = next.mapIndexed { index, rule ->
            val previous = old[index] as? JsonObject
            if (previous != null && (previous in permitted || index == old.lastIndex && previous == fallback)) previous else rule
        }
        return JsonObject(prepared + ("rules" to JsonArray(verified)))
    }

    private fun directBranches(rules: List<JsonObject>, prepared: JsonObject): Set<JsonObject> = buildSet {
        for (rule in rules) {
            if (rule["outbound"] != JsonPrimitive("direct")) continue
            val match = PolicyDnsProjection.forRoute(JsonObject(rule - setOf("action", "outbound")), protected = false)
            if (match != null && !match.inexact && match.condition.isNotEmpty()) {
                addAll(branch(match.condition, RouteAction.DIRECT, prepared))
            }
        }
    }

    fun usesUplink(rule: JsonObject): Boolean = VpnEntryRules.usesUplink(rule)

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
