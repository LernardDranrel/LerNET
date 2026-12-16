package app.lernet.engine.policy

import app.lernet.engine.compile.DnsDependency
import app.lernet.engine.compile.DnsGroupMode
import app.lernet.routing.policy.PolicyDestinationAddress
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** DNS group members and hostname resolvers form a single dependency graph. */
internal object PolicyDnsGraph {
    fun members(source: JsonObject): List<String> {
        if (source["type"]?.jsonPrimitive?.contentOrNull != "group") return emptyList()
        val members = when (val value = source["servers"]) {
            is JsonArray -> value
            is JsonPrimitive -> JsonArray(listOf(value))
            else -> throw AssemblyProblem("DNS: у группы отсутствует список серверов")
        }
        val invalid = members.any { it !is JsonPrimitive || !it.isString || it.content.isBlank() }
        if (members.size !in 1..64 || invalid) {
            throw AssemblyProblem("DNS: группа должна содержать от 1 до 64 идентификаторов серверов")
        }
        val names = members.map { it.jsonPrimitive.content }
        if (names.distinct().size != names.size) throw AssemblyProblem("DNS: в группе повторяется сервер")
        validateMode(source)
        return names
    }

    private fun validateMode(source: JsonObject) {
        if (DnsGroupMode.read((source["mode"] as? JsonPrimitive)?.contentOrNull.orEmpty()) == null) {
            throw AssemblyProblem("DNS: выберите поддерживаемый режим группы")
        }
    }

    fun validate(sources: List<JsonObject>) {
        val byTag = sources.associateBy { requireNotNull(DnsDependency.tagOf(it)) }
        val walking = mutableSetOf<String>()
        val complete = mutableSetOf<String>()
        fun visit(tag: String, depth: Int) {
            if (tag in complete) return
            if (depth > 64) throw AssemblyProblem("DNS: слишком большая глубина групп и зависимостей")
            if (!walking.add(tag)) throw AssemblyProblem("DNS: цикл групп и зависимостей серверов")
            val source = byTag[tag] ?: throw AssemblyProblem("DNS: сервер группы отсутствует")
            val dependencies = members(source) + listOfNotNull(DnsDependency.resolverRef(source))
            dependencies.forEach { dependency -> visit(dependency, depth + 1) }
            walking -= tag
            complete += tag
        }
        byTag.keys.forEach { visit(it, 0) }
    }

    /** Only referenced resolvers matter; numeric remote servers never invoke a hostname resolver. */
    fun reachable(dns: JsonObject): Set<String> {
        val sources = DnsDependency.dnsServers(dns).associateBy { DnsDependency.tagOf(it) }
        val pending = ArrayDeque<String>()
        dns["final"]?.jsonPrimitive?.contentOrNull?.let(pending::addLast)
        dns["rules"]?.let { enqueueRules(it, pending) }
        val used = mutableSetOf<String>()
        while (pending.isNotEmpty()) {
            val tag = pending.removeFirst()
            if (used.add(tag)) sources[tag]?.let { enqueueDependencies(it, pending) }
        }
        return used
    }

    private fun enqueueRules(element: JsonElement, pending: ArrayDeque<String>) {
        when (element) {
            is JsonObject -> element.forEach { (key, value) ->
                if (key == "server" && value is JsonPrimitive) {
                    pending += value.content
                } else if (key == "rules") {
                    enqueueRules(value, pending)
                }
            }
            is JsonArray -> element.forEach { enqueueRules(it, pending) }
            is JsonPrimitive -> Unit
        }
    }

    private fun enqueueDependencies(source: JsonObject, pending: ArrayDeque<String>) {
        val server = source["server"]?.jsonPrimitive?.contentOrNull
        val numeric = server?.let(PolicyDestinationAddress::normalize)?.let {
            ':' in it || Regex("[0-9]+\\.[0-9]+\\.[0-9]+\\.[0-9]+").matches(it)
        } == true
        if (server != null && !numeric) {
            DnsDependency.resolverRef(source)?.let(pending::addLast)
        }
        if (source["type"]?.jsonPrimitive?.contentOrNull == "group") {
            members(source).forEach(pending::addLast)
        }
    }
}
