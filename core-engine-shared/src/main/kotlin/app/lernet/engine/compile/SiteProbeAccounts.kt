package app.lernet.engine.compile

import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.site.SiteProbeTraffic
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** Ordinary LerNET requests and site checks have distinct logins on the existing local port. */
internal class SiteProbeAccounts private constructor(
    private val byTag: Map<String, LocalProxyAccess>,
    val outbounds: List<JsonObject>,
) {
    val users: Collection<LocalProxyAccess> get() = byTag.values

    fun routes(guard: JsonObject?): List<JsonObject> = buildList {
        guard?.let(::add)
        byTag.forEach { (tag, access) -> add(route(tag, access.username)) }
        add(rejectAll)
    }

    companion object {
        private val appInbound = listOfValue(LocalListeners.APP_PROXY_TAG)
        val inboundCondition = JsonObject(mapOf("inbound" to appInbound))
        private val rejectAll = JsonObject(inboundCondition + ("action" to JsonPrimitive("reject")))

        fun create(access: LocalProxyAccess, primaryTag: String, plan: BoostPlan?, existingOutbounds: JsonArray): SiteProbeAccounts {
            val used = hashSetOf(access.username)
            val targets = (listOf(primaryTag) + plan?.candidates.orEmpty().drop(1).map { it.tag }).distinct()
            val occupied = existingOutbounds.filterIsInstance<JsonObject>().mapNotNullTo(HashSet()) {
                (it["tag"] as? JsonPrimitive)?.content
            }
            val selectors = SiteProbeTraffic.tags(occupied).take(targets.size).toList().zip(targets)
            val logins = selectors.associate { (alias, _) ->
                alias to
                    generateSequence { LocalProxyAccess.random(access.port) }.first { login -> used.add(login.username) }
            }
            // A single-target selector keeps the exit's existing transport and labels its connection
            // errors so a manual check cannot be mistaken for an ordinary failed flow.
            return SiteProbeAccounts(
                logins,
                selectors.map { (alias, tag) ->
                    buildJsonObject {
                        put("type", "selector")
                        put("tag", alias)
                        put("outbounds", listOfValue(tag))
                    }
                }
            )
        }

        fun route(tag: String, username: String? = null) = buildJsonObject {
            put("inbound", appInbound)
            if (username != null) put("auth_user", listOfValue(username))
            put("outbound", tag)
        }

        fun isSiteScoped(rule: JsonObject): Boolean {
            if (rule["invert"] != null) return false
            if (rule["inbound"] == appInbound) return true
            return rule["type"] == JsonPrimitive("logical") &&
                rule["mode"] == JsonPrimitive("and") &&
                (rule["rules"] as? JsonArray)?.firstOrNull() == inboundCondition
        }

        /** Read only users whose route was installed in the guarded segment after the platform preamble. */
        fun fromInstalled(config: String, tags: Set<String>): Map<String, LocalProxyAccess> {
            val root = runCatching { Json.parseToJsonElement(config) as? JsonObject }.getOrNull() ?: return emptyMap()
            val listener = (root["inbounds"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().singleOrNull {
                it["tag"] == JsonPrimitive(LocalListeners.APP_PROXY_TAG) &&
                    it["type"] == JsonPrimitive("mixed") &&
                    it["listen"] == JsonPrimitive(LocalProxyAccess.HOST)
            } ?: return emptyMap()
            val port = (listener["listen_port"] as? JsonPrimitive)?.intOrNull?.takeIf { it in 1..65535 } ?: return emptyMap()
            val accounts = (listener["users"] as? JsonArray).orEmpty().drop(1).filterIsInstance<JsonObject>()
            return guardedAccounts(root, tags, port, accounts)
        }

        private fun guardedAccounts(
            root: JsonObject,
            tags: Set<String>,
            port: Int,
            accounts: List<JsonObject>,
        ): Map<String, LocalProxyAccess> {
            val route = root["route"] as? JsonObject ?: return emptyMap()
            val rules = (route["rules"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            val guard = rules.dropWhile { isSiteScoped(it) }.drop(ConfigAssembler.STANDARD_ACTION_COUNT).takeWhile(::isSiteScoped)
            if (guard.lastOrNull() != rejectAll) return emptyMap()
            val selectors = (root["outbounds"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().filter {
                it["type"] == JsonPrimitive("selector") && (it["tag"] as? JsonPrimitive)?.content?.let(SiteProbeTraffic::isTag) == true
            }
            return tags.mapNotNull { tag ->
                val alias = selectors.singleOrNull { it["outbounds"] == listOfValue(tag) }?.get("tag") ?: return@mapNotNull null
                val mapped = guard.singleOrNull { it.keys == ACCOUNT_FIELDS && it["outbound"] == alias }
                    ?: return@mapNotNull null
                val name = ((mapped["auth_user"] as? JsonArray)?.singleOrNull() as? JsonPrimitive)?.content
                    ?.takeIf(LocalProxyAccess::valid) ?: return@mapNotNull null
                val password = (accounts.singleOrNull { it["username"] == JsonPrimitive(name) }?.get("password") as? JsonPrimitive)
                    ?.content?.takeIf(LocalProxyAccess::valid) ?: return@mapNotNull null
                tag to LocalProxyAccess(port, name, password)
            }.toMap()
        }

        private val ACCOUNT_FIELDS = setOf("inbound", "auth_user", "outbound")
        private fun listOfValue(value: String) = JsonArray(listOf(JsonPrimitive(value)))
    }
}
