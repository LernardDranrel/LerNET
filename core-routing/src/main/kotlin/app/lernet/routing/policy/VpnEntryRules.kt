package app.lernet.routing.policy

import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.RoutePatterns
import app.lernet.routing.RoutePlatform
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Basic-mode rules before the user's board. Expert and local proxy simulations have their own scope. */
enum class VpnEntryDecision { EXCLUDED_PACKAGE, DNS, LOCAL_ADDRESS, DIRECT_PROGRAM }

data class VpnEntryRules(val platform: RoutePlatform, private val configured: List<String>) {
    val applications = when (platform) {
        RoutePlatform.WINDOWS -> configured.filter(RoutePatterns::processFileName)
        RoutePlatform.ANDROID -> configured.map(String::trim)
            .filter { it.isNotEmpty() && it.length <= 255 && it.none(Char::isISOControl) }
    }.distinct().sorted()

    class Rule internal constructor(val decision: VpnEntryDecision, val condition: JsonObject) {
        fun toNative() = JsonObject(
            condition + when (decision) {
                VpnEntryDecision.DNS -> "action" to JsonPrimitive("hijack-dns")
                VpnEntryDecision.LOCAL_ADDRESS, VpnEntryDecision.DIRECT_PROGRAM -> "outbound" to JsonPrimitive("direct")
                VpnEntryDecision.EXCLUDED_PACKAGE -> error("Android excludes packages outside the route table")
            }
        )
    }

    /** Called after sniffing. Preserve the native order, including DNS before a Windows application exception. */
    fun ordered(fullVpn: Boolean, networkAware: Boolean): List<Rule> = buildList {
        add(Rule(VpnEntryDecision.DNS, buildJsonObject { put("port", 53) }))
        add(Rule(VpnEntryDecision.DNS, buildJsonObject { put("protocol", "dns") }))
        if (fullVpn && !networkAware) {
            add(Rule(VpnEntryDecision.LOCAL_ADDRESS, buildJsonObject { put("ip_is_private", true) }))
        }
        if (fullVpn && platform == RoutePlatform.WINDOWS && applications.isNotEmpty()) {
            add(
                Rule(
                    VpnEntryDecision.DIRECT_PROGRAM,
                    buildJsonObject {
                        put("process_name", JsonArray(applications.map { JsonPrimitive(it) }))
                    }
                )
            )
        }
    }

    /** Explicit matches only. Neither resolves an address nor guesses a process, package or protocol. */
    internal fun previewFor(program: PolicyProgram): (PolicySimulationInput) -> VpnEntryDecision? {
        val rules = ordered(fullVpn = true, networkAware = program.rules.any { usesUplink(it.condition) })
        return { input ->
            if (platform == RoutePlatform.ANDROID && input.packageName in applications) {
                VpnEntryDecision.EXCLUDED_PACKAGE
            } else {
                rules.firstOrNull { PolicyFlowMatcher.match(it.condition, input).result == PolicyMatchResult.MATCH }?.decision
            }
        }
    }

    override fun toString() = "VpnEntryRules($platform, ${applications.size} exceptions)"

    companion object {
        fun usesUplink(rule: JsonObject): Boolean = ConnectionNetworkSelector.FIELD in rule ||
            (rule["rules"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().any(::usesUplink)
    }
}
