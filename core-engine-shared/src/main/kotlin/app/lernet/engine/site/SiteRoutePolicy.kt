package app.lernet.engine.site

import app.lernet.engine.RunMode
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.compile.SiteProbeAccounts
import app.lernet.routing.policy.PolicyFlowMatcher
import app.lernet.routing.policy.PolicyMatchResult
import app.lernet.routing.policy.PolicySimulationInput
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

enum class SiteRoute { VPN, DIRECT, BLOCK, UNKNOWN }

/** Evaluates only the installed legacy VPN policy, never the editable draft or a live packet. */
internal class SiteRoutePolicy private constructor(
    private val terminals: List<Pair<JsonObject, SiteRoute>>,
    private val fallback: SiteRoute,
) {
    fun assess(input: PolicySimulationInput): SiteRoute {
        val possible = LinkedHashSet<SiteRoute>()
        for ((condition, route) in terminals) {
            when (PolicyFlowMatcher.match(condition, input).result) {
                PolicyMatchResult.NO_MATCH -> Unit
                PolicyMatchResult.UNKNOWN -> possible += route
                PolicyMatchResult.MATCH -> {
                    possible += route
                    return possible.singleOrNull() ?: SiteRoute.UNKNOWN
                }
            }
        }
        possible += fallback
        return possible.singleOrNull() ?: SiteRoute.UNKNOWN
    }

    companion object {
        private val sniff = JsonObject(mapOf("action" to JsonPrimitive("sniff"), "timeout" to JsonPrimitive(ConfigAssembler.SNIFF_TIMEOUT)))
        private val dnsPort = JsonObject(mapOf("action" to JsonPrimitive("hijack-dns"), "port" to JsonPrimitive(53)))
        private val dnsProtocol = JsonObject(mapOf("action" to JsonPrimitive("hijack-dns"), "protocol" to JsonPrimitive("dns")))
        private val lanFallback = JsonObject(mapOf("ip_is_private" to JsonPrimitive(true), "outbound" to JsonPrimitive("direct")))
        private val preamble = listOf(sniff, dnsPort, dnsProtocol)
        private val vpnTypes = setOf(
            "vless", "vmess", "trojan", "shadowsocks", "hysteria2", "tuic", "anytls", "socks", "http", "ssh",
            "wireguard"
        )

        fun read(config: String, mode: RunMode, primaryTag: String, boostSelectors: Set<String>): SiteRoutePolicy? {
            val root = runCatching { Json.parseToJsonElement(config) as? JsonObject }.getOrNull() ?: return null
            val outbounds = (root["outbounds"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            val types = outbounds.associate { it.value("tag") to it.value("type") }
            val route = root["route"] as? JsonObject ?: return null
            val rules = userRules(route, mode)
            if (rules == null || types[primaryTag] !in vpnTypes) return null
            fun target(tag: String?): SiteRoute = when (types[tag]) {
                "direct" -> SiteRoute.DIRECT
                "block" -> SiteRoute.BLOCK
                in vpnTypes -> SiteRoute.VPN
                "selector" -> if (tag in boostSelectors) SiteRoute.VPN else SiteRoute.UNKNOWN
                else -> SiteRoute.UNKNOWN
            }
            val terminals = rules.map { rule ->
                val destination = when (rule.value("action")) {
                    "reject" -> SiteRoute.BLOCK
                    null, "route" -> target(rule.value("outbound"))
                    else -> SiteRoute.UNKNOWN
                }
                JsonObject(rule - actionFields) to destination
            }
            return SiteRoutePolicy(terminals, target(route.value("final")))
        }

        private fun userRules(route: JsonObject, mode: RunMode): List<JsonObject>? {
            val items = (route["rules"] as? JsonArray)?.map { it as? JsonObject ?: return null } ?: return null
            val afterApp = items.dropWhile(SiteProbeAccounts::isSiteScoped)
            if (afterApp.take(preamble.size) != preamble) return null
            val afterPreamble = afterApp.drop(preamble.size).dropWhile(SiteProbeAccounts::isSiteScoped)
            // The product's LAN fallback is about a resolved address on the physical interface.
            // The instrument accepts names for an explicit HTTPS check through a VPN exit only.
            return if (mode == RunMode.FULL_VPN && afterPreamble.firstOrNull() == lanFallback) {
                afterPreamble.drop(1)
            } else {
                afterPreamble
            }
        }

        private val actionFields = setOf("outbound", "action")
        private fun JsonObject.value(key: String) = (get(key) as? JsonPrimitive)?.content
    }
}
