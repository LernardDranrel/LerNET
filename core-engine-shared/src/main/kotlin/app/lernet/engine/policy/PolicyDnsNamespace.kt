package app.lernet.engine.policy

import app.lernet.engine.compile.DnsDependency
import app.lernet.engine.policy.PolicyConfigAssembler.BOOTSTRAP_DNS_TAG
import app.lernet.engine.policy.PolicyConfigAssembler.digest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Profile-local DNS server, rule and response tags must remain isolated across physical exits. */
internal class PolicyDnsNamespace(private val prefix: String, prepared: JsonObject) {
    val sources = DnsDependency.dnsServers(prepared)
    private val names = sources.mapNotNull { source ->
        DnsDependency.tagOf(source)?.let { it to "$prefix-${digest(it)}" }
    }.toMap()
    val final: String

    init {
        val fallback = (prepared["final"] as? JsonPrimitive)?.contentOrNull
        if (fallback == null || fallback !in names || names.size != sources.size) {
            throw AssemblyProblem("DNS: некорректные ссылки серверов конфига")
        }
        final = names.getValue(fallback)
    }

    fun server(tag: String): String = names.getValue(tag)

    fun resolver(tag: String): String = names[tag] ?: BOOTSTRAP_DNS_TAG

    fun group(source: JsonObject): JsonArray = JsonArray(
        PolicyDnsGraph.members(source).map { member ->
            JsonPrimitive(names[member] ?: throw AssemblyProblem("DNS: сервер группы отсутствует"))
        }
    )

    fun rules(prepared: JsonObject): List<JsonObject> = (prepared["rules"] as? JsonArray).orEmpty().map { element ->
        val inner = element as? JsonObject ?: throw AssemblyProblem("DNS: некорректное правило конфига")
        val action = action(inner)
        val fields = inner.toMutableMap()
        fields["action"] = JsonPrimitive(action)
        inner["server"]?.jsonPrimitive?.contentOrNull?.let { old ->
            fields["server"] = JsonPrimitive(names[old] ?: throw AssemblyProblem("DNS: сервер правила конфига отсутствует"))
        }
        if (action in setOf("route", "evaluate") && "server" !in fields) fields["server"] = JsonPrimitive(final)
        if (action == "evaluate") {
            inner["tag"]?.jsonPrimitive?.contentOrNull?.let { fields["tag"] = response(it) }
        }
        JsonObject(fields.mapValues { remapResponse(it.value) })
    }

    private fun action(inner: JsonObject): String {
        if (inner.keys.any { it in setOf("outbound", "geoip", "geosite") }) {
            throw AssemblyProblem("DNS: правило конфига содержит поля, удалённые из текущего ядра")
        }
        val action = inner["action"]?.jsonPrimitive?.contentOrNull ?: "route"
        if (action !in setOf("route", "reject", "predefined", "evaluate", "respond", "route-options")) {
            throw AssemblyProblem("DNS: действие правила конфига не поддерживается")
        }
        return action
    }

    private fun response(tag: String) = JsonPrimitive("$prefix-response-${digest(tag)}")

    private fun remapResponse(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(
            element.mapValues { (key, value) ->
                if (key == "match_response" && value is JsonPrimitive && value.isString) {
                    response(value.content)
                } else {
                    remapResponse(value)
                }
            }
        )
        is JsonArray -> JsonArray(element.map(::remapResponse))
        is JsonPrimitive -> element
    }
}
