package app.lernet.engine.compile

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * sing-box 1.14 DNS server graph:
 * `domain_resolver` / `address_resolver` must name an existing `dns.servers[].tag`.
 * `detour` must name an existing outbound that is not an empty `direct`
 * (sing-box-lx 1.14.1 `dialer.DetourDialer`: "detour to an empty direct outbound makes no sense").
 * Resolver edges must be acyclic.
 * `dns.final` and `dns.rules[].server` must name a DNS server tag.
 * `route.default_domain_resolver` is the same resolver reference.
 */
object DnsDependency {
    /**
     * JSON keys that make `protocol/direct.Outbound.IsEmpty` false on lx.8.
     * `{"type":"direct","tag":"direct"}` matches `DialerOptions{UDPFragmentDefault:true}`.
     */
    private val NON_EMPTY_DIRECT_KEYS = setOf(
        "detour",
        "bind_interface",
        "inet4_bind_address",
        "inet6_bind_address",
        "bind_address_no_port",
        "protect_path",
        "routing_mark",
        "reuse_addr",
        "netns",
        "connect_timeout",
        "tcp_fast_open",
        "tcp_multi_path",
        "disable_tcp_keep_alive",
        "tcp_keep_alive",
        "tcp_keep_alive_interval",
        "udp_fragment",
        "domain_resolver",
        "network_strategy",
        "network_type",
        "fallback_network_type",
        "fallback_delay",
        "domain_strategy",
    )

    fun dangling(root: JsonObject): List<String> {
        val dns = root["dns"] as? JsonObject ?: return listOf("dns block is missing")
        val servers = dnsServers(dns)
        val dnsTags = servers.mapNotNull(::tagOf).filter { it.isNotBlank() }.toSet()
        val outbounds = outboundObjects(root)
        val problems = serverEdges(servers, dnsTags, outbounds).toMutableList()
        servers.mapNotNull(::tagOf).groupingBy { it }.eachCount().filterValues { it > 1 }.keys.forEach {
            problems += "duplicate dns server tag[$it]"
        }
        problems += outboundEdges(root, outbounds, dnsTags)
        problems += resolverCycles(servers)
        dns["final"]?.jsonPrimitive?.contentOrNull?.let { finalTag ->
            if (finalTag.isNotBlank() && finalTag !in dnsTags) {
                problems += "dns.final[$finalTag] not found"
            }
        }
        (dns["rules"] as? JsonArray)?.forEachIndexed { index, element ->
            val rule = element as? JsonObject ?: return@forEachIndexed
            rule["server"]?.jsonPrimitive?.contentOrNull?.let { server ->
                if (server.isNotBlank() && server !in dnsTags) {
                    problems += "dns.rules[$index].server[$server] not found"
                }
            }
        }
        resolverRef(root["route"] as? JsonObject, "default_domain_resolver")?.let { ref ->
            if (ref !in dnsTags) {
                problems += "route.default_domain_resolver[$ref] not found"
            }
        }
        return problems
    }

    private fun outboundEdges(root: JsonObject, outbounds: Map<String, JsonObject>, dnsTags: Set<String>): List<String> {
        val problems = mutableListOf<String>()
        val outboundTags = (root["outbounds"] as? JsonArray)?.mapNotNull { tagOf(it as? JsonObject ?: return@mapNotNull null) }.orEmpty()
        outboundTags.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.forEach { tag ->
            problems += "duplicate outbound tag[$tag]"
        }
        outbounds.forEach { (tag, outbound) ->
            resolverRef(outbound)?.let { ref ->
                if (ref !in dnsTags) problems += "outbound[$tag].domain_resolver[$ref] not found"
            }
            detourOf(outbound)?.let { ref ->
                if (ref !in outbounds) problems += "outbound[$tag].detour[$ref] not found"
            }
        }
        val settledOutbounds = HashSet<String>()
        outbounds.keys.forEach { start ->
            val chain = linkedSetOf<String>()
            var cursor: String? = start
            while (cursor != null && cursor !in settledOutbounds && cursor in outbounds) {
                if (!chain.add(cursor)) {
                    problems += "outbound detour cycle[$cursor]"
                    break
                }
                cursor = detourOf(outbounds.getValue(cursor))
            }
            settledOutbounds.addAll(chain)
        }
        return problems
    }

    fun resolverRef(server: JsonObject): String? = resolverRef(server, "domain_resolver")
        ?: resolverRef(server, "address_resolver")

    fun resolverRef(owner: JsonObject?, key: String): String? {
        if (owner == null) return null
        return when (val value = owner[key]) {
            is JsonPrimitive -> value.contentOrNull?.takeIf { it.isNotBlank() }
            is JsonObject -> value["server"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            else -> null
        }
    }

    /** sing-box accepts a scalar or a list of member tags. An address is never a reference. */
    internal fun groupRefs(server: JsonObject): List<String> {
        if (server["type"] != JsonPrimitive("group")) return emptyList()
        val members = when (val input = server["servers"]) {
            is JsonArray -> input
            is JsonPrimitive -> listOf(input)
            else -> emptyList()
        }
        return members.map { (it as? JsonPrimitive)?.takeIf { member -> member.isString }?.content.orEmpty() }
    }

    fun tagOf(obj: JsonObject): String? =
        obj["tag"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

    fun detourOf(server: JsonObject): String? =
        server["detour"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun serverEdges(
        servers: List<JsonObject>,
        dnsTags: Set<String>,
        outbounds: Map<String, JsonObject>,
    ): List<String> = buildList {
        servers.forEach { server ->
            val tag = tagOf(server) ?: "?"
            if (server["type"] == JsonPrimitive("group")) {
                val members = groupRefs(server)
                if (members.size !in 1..DnsGroupOptions.LIMIT || members.any(String::isBlank)) {
                    add("dns group[$tag] needs 1..64 member tags")
                }
                if (members.distinct().size != members.size) add("duplicate server in dns group[$tag]")
                if (DnsGroupMode.read((server["mode"] as? JsonPrimitive)?.contentOrNull.orEmpty()) == null) {
                    add("unsupported dns group mode[$tag]")
                }
                members.filter { it.isNotBlank() && it !in dnsTags }.distinct().forEach { missing ->
                    add("dependency[$missing] not found for group[$tag]")
                }
            }
            resolverRef(server)?.let { ref ->
                if (ref !in dnsTags) add("dependency[$ref] not found for server[$tag]")
            }
            detourOf(server)?.let { detour ->
                addAll(detourProblems(detour, tag, outbounds))
            }
        }
    }

    private fun detourProblems(
        detour: String,
        tag: String,
        outbounds: Map<String, JsonObject>,
    ): List<String> {
        val outbound = outbounds[detour]
        return when {
            outbound == null -> listOf("detour[$detour] not found for server[$tag]")
            isEmptyDirect(outbound) -> listOf("detour[$detour] is an empty direct outbound for server[$tag]")
            else -> emptyList()
        }
    }

    fun isEmptyDirect(outbound: JsonObject): Boolean {
        val type = outbound["type"]?.jsonPrimitive?.contentOrNull
        if (type != "direct") return false
        return NON_EMPTY_DIRECT_KEYS.none { outbound.containsKey(it) }
    }

    fun dnsServers(dns: JsonObject): List<JsonObject> =
        (dns["servers"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

    private fun outboundObjects(root: JsonObject): Map<String, JsonObject> {
        val objects = (root["outbounds"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        return objects.mapNotNull { outbound -> tagOf(outbound)?.let { it to outbound } }.toMap()
    }

    /** Iterative DFS also covers group → member → domain_resolver → group. */
    private fun resolverCycles(servers: List<JsonObject>): List<String> {
        val dependencies = buildMap {
            for (row in servers) {
                val tag = tagOf(row) ?: continue
                put(tag, listOfNotNull(resolverRef(row)) + groupRefs(row))
            }
        }
        val problems = mutableListOf<String>()
        val complete = mutableSetOf<String>()
        for (start in dependencies.keys) {
            if (start in complete) continue
            val path = mutableListOf<String>()
            val visiting = mutableMapOf<String, Int>()
            val cursors = ArrayDeque<Iterator<String>>()
            fun enter(tag: String) {
                visiting[tag] = path.size
                path.add(tag)
                cursors.addLast(dependencies[tag].orEmpty().iterator())
            }
            fun follow(next: String) {
                if (next in complete) return
                val at = visiting[next]
                if (at == null) {
                    enter(next)
                } else {
                    val cycle = path.subList(at, path.size).take(16) + next
                    problems += "resolver cycle ${cycle.joinToString("->")}"
                }
            }
            enter(start)
            while (cursors.isNotEmpty()) {
                val cursor = cursors.last()
                if (!cursor.hasNext()) {
                    cursors.removeLast()
                    val tag = path.removeAt(path.lastIndex)
                    visiting.remove(tag)
                    complete.add(tag)
                    continue
                }
                follow(cursor.next())
            }
        }
        return problems
    }
}
