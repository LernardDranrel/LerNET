package app.lernet.engine.compile

import app.lernet.routing.policy.PolicyDestinationAddress
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

data class DnsServerDraft(
    val index: Int,
    val type: String,
    val tag: String,
    val server: String,
    val detour: String,
    val port: String = "",
    val referenced: Boolean = false,
    val primary: Boolean = false,
    val tlsName: String = "",
    val path: String = "",
    /** Imported settings that would not be legal on another transport. Never include secret values. */
    val importedOptions: Set<String> = emptySet(),
    /** Filled from resolver and group references. Retain the source rule dependency on draft edits. */
    val ruleTarget: Boolean = false,
    val uses: Set<String> = emptySet(),
    val group: DnsGroupOptions? = null,
) {
    override fun toString() = "DnsServerDraft(index=$index)"
}

object DnsDraft {
    private val needsAddress = setOf("udp", "tcp", "tls", "https", "quic", "h3")
    val types = needsAddress + "local"
    private val encrypted = setOf("tls", "https", "quic", "h3")
    private val web = setOf("https", "h3")
    private val protocolFields = setOf(
        "server", "server_port", "tls", "method", "headers", "path", "prefer_go", "neighbor_domain",
        "lernet_system_route"
    )

    fun needsAddress(draft: DnsServerDraft): Boolean = draft.type.lowercase() in needsAddress
    fun usesTls(draft: DnsServerDraft) = draft.type.lowercase() in encrypted
    fun usesHttp(draft: DnsServerDraft) = draft.type.lowercase() in web

    fun removedOptions(draft: DnsServerDraft): Set<String> {
        val type = draft.type.lowercase()
        if (type !in types) return emptySet()
        return draft.importedOptions.filterTo(mutableSetOf()) { key ->
            when (key) {
                "server", "server_port", "lernet_system_route" -> type !in needsAddress
                "prefer_go", "neighbor_domain" -> type != "local"
                "tls" -> type !in encrypted
                "method", "headers", "path" -> type !in web
                else -> false
            }
        }
    }

    fun validAll(drafts: List<DnsServerDraft>): Boolean {
        val tags = mutableSetOf<String>()
        val indices = mutableSetOf<Int>()
        return drafts.isNotEmpty() &&
            drafts.all { valid(it) && indices.add(it.index) && (it.tag.isBlank() || tags.add(it.tag)) } &&
            drafts.count { it.primary } <= 1
    }

    fun valid(draft: DnsServerDraft): Boolean = if (draft.type == "group") {
        draft.group?.valid == true
    } else {
        !needsAddress(draft) ||
            (
                PolicyDestinationAddress.normalize(draft.server.trim()) != null &&
                    (draft.port.isEmpty() || draft.port.all { it in '0'..'9' } && draft.port.toIntOrNull() in 1..65535) &&
                    (!usesTls(draft) || ProfileDraft.validTlsName(draft.tlsName)) &&
                    (!usesHttp(draft) || draft.path.isEmpty() || draft.path.startsWith("/") && ProfileDraft.validPath(draft.path))
                )
    }

    fun primary(drafts: List<DnsServerDraft>): DnsServerDraft? =
        drafts.firstOrNull { it.primary && it.tag.isNotBlank() }

    private fun newTag(drafts: List<DnsServerDraft>): String {
        val tags = drafts.mapTo(mutableSetOf()) { it.tag }
        return generateSequence(1) { it + 1 }.map { "dns-$it" }.first { it !in tags }
    }

    fun select(drafts: List<DnsServerDraft>, index: Int): List<DnsServerDraft> {
        val selected = drafts.singleOrNull { it.index == index } ?: return drafts
        if (selected.tag.isNotBlank() && drafts.count { it.tag == selected.tag } != 1) return drafts
        val chosen = selected.tag.ifBlank { newTag(drafts) }
        return drafts.map {
            if (it.index == index) it.copy(primary = true, tag = chosen) else it.copy(primary = false)
        }
    }

    fun remove(drafts: List<DnsServerDraft>, index: Int): List<DnsServerDraft> {
        val target = drafts.singleOrNull { it.index == index } ?: return drafts
        if (drafts.size <= 1 || target.referenced) return drafts
        val left = markDependencies(drafts.filterNot { it.index == index })
        return if (target.primary) select(left, left.first().index) else left
    }

    fun defaultPort(type: String) = when (type.lowercase()) {
        "https", "h3" -> 443
        "tls", "quic" -> 853
        else -> 53
    }

    fun add(drafts: List<DnsServerDraft>): List<DnsServerDraft> {
        val tag = newTag(drafts)
        val id = (drafts.minOfOrNull { it.index } ?: 0).coerceAtMost(0) - 1
        return drafts + DnsServerDraft(id, "udp", tag, "", "", primary = drafts.isEmpty())
    }

    private fun addRuleReferences(element: JsonElement?, tags: MutableSet<String>) {
        when (element) {
            is JsonObject -> {
                (element["server"] as? JsonPrimitive)?.contentOrNull?.let(tags::add)
                addRuleReferences(element["rules"], tags)
            }
            is JsonArray -> element.forEach { addRuleReferences(it, tags) }
            else -> Unit
        }
    }

    internal fun markDependencies(rows: List<DnsServerDraft>): List<DnsServerDraft> {
        val targets = rows.flatMapTo(mutableSetOf()) { it.uses }
        return rows.map { it.copy(referenced = it.ruleTarget || it.tag in targets) }
    }

    fun read(dnsJson: String?): List<DnsServerDraft> {
        if (dnsJson.isNullOrBlank()) return emptyList()
        val dns = DnsBlock.normalize(dnsJson)
        val servers = dns["servers"] as? JsonArray ?: return emptyList()
        val targeted = mutableSetOf<String>()
        addRuleReferences(dns["rules"], targeted)
        val requested = text(dns, "final")
        // sealDependencies supplies dns-direct when final is absent or points to a missing entry.
        val selected = requested.takeIf {
            it.isNotBlank() &&
                servers.any { row ->
                    (row as? JsonObject)?.let(DnsDependency::tagOf) == requested
                }
        } ?: DnsBlock.DIRECT_TAG
        val rows = servers.mapIndexedNotNull { index, element ->
            val server = element as? JsonObject ?: return@mapIndexedNotNull null
            DnsServerDraft(
                index = index,
                type = text(server, "type"),
                tag = text(server, "tag"),
                server = text(server, "server"),
                detour = text(server, "detour"),
                port = text(server, "server_port"),
                tlsName = (server["tls"] as? JsonObject)?.let { text(it, "server_name") }.orEmpty(),
                path = text(server, "path"),
                importedOptions = server.keys.intersect(protocolFields),
                primary = text(server, "tag") == selected,
                ruleTarget = text(server, "tag").let { it.isNotBlank() && it in targeted },
                group = DnsGroupOptions.read(server),
                uses = (DnsDependency.groupRefs(server) + listOfNotNull(DnsDependency.resolverRef(server))).toSet(),
            )
        }
        return markDependencies(rows)
    }

    fun write(dnsJson: String?, drafts: List<DnsServerDraft>): String? {
        if (drafts.isEmpty()) return dnsJson
        val base = if (dnsJson.isNullOrBlank()) emptyDns() else DnsBlock.normalize(dnsJson)
        val existing = ((base["servers"] as? JsonArray)?.toMutableList()) ?: mutableListOf()
        drafts.forEach { draft -> applyDraft(existing, draft) }
        val next = base.toMutableMap()
        next["servers"] = JsonArray(existing)
        if (base["final"] == null) {
            val tag = drafts.firstOrNull { it.tag.isNotBlank() }?.tag ?: DnsBlock.DIRECT_TAG
            next["final"] = JsonPrimitive(tag)
        }
        return JsonObject(next).toString()
    }

    /** Rebuilds the editor's complete list while retaining TLS and resolver options from each original row. */
    fun writeAll(dnsJson: String?, drafts: List<DnsServerDraft>): String? {
        if (drafts.isEmpty()) return dnsJson
        val base = if (dnsJson.isNullOrBlank()) emptyDns() else DnsBlock.normalize(dnsJson)
        val original = base["servers"] as? JsonArray
        val servers = drafts.map { draft -> serverObject(original?.getOrNull(draft.index) as? JsonObject, draft) }
        val tags = drafts.map { it.tag }.filter(String::isNotBlank)
        return JsonObject(
            base.toMutableMap().apply {
                put("servers", JsonArray(servers))
                val final = (get("final") as? JsonPrimitive)?.contentOrNull
                val chosen = drafts.singleOrNull { it.primary && it.tag.isNotBlank() }?.tag
                when {
                    chosen != null && tags.count { it == chosen } == 1 -> put("final", JsonPrimitive(chosen))
                    final !in tags &&
                        tags.isNotEmpty() &&
                        (
                            original.isNullOrEmpty() ||
                                original.filterIsInstance<JsonObject>().any {
                                    DnsDependency.tagOf(it) != null &&
                                        DnsDependency.tagOf(it) == final
                                }
                            ) ->
                        put("final", JsonPrimitive(tags.first()))
                    tags.isEmpty() -> remove("final")
                }
            }
        ).toString()
    }

    private fun applyDraft(existing: MutableList<JsonElement>, draft: DnsServerDraft) {
        val current = existing.getOrNull(draft.index) as? JsonObject
        val next = serverObject(current, draft)
        if (draft.index in existing.indices) existing[draft.index] = next else existing += next
    }

    private fun serverObject(current: JsonObject?, draft: DnsServerDraft): JsonObject {
        val type = draft.type.ifBlank { "udp" }
        val fields = current.orEmpty().toMutableMap()
        if (current != null && text(current, "type") != type) {
            removedOptions(draft.copy(importedOptions = current.keys.intersect(protocolFields))).forEach(fields::remove)
        }
        fields["type"] = JsonPrimitive(type)
        if (draft.tag.isNotBlank()) fields["tag"] = JsonPrimitive(draft.tag)
        if (draft.detour.isNotBlank()) fields["detour"] = JsonPrimitive(draft.detour)
        draft.group?.write(current, fields)
        if (needsAddress(draft)) {
            if (current == null || text(current, "server") != draft.server) fields["server"] = JsonPrimitive(editedHost(draft.server))
            val port = draft.port.toIntOrNull()
            if (port == null) fields.remove("server_port") else fields["server_port"] = JsonPrimitive(port)
        }
        if (usesTls(draft)) {
            val tls = (fields["tls"] as? JsonObject) ?: JsonObject(emptyMap())
            if (text(tls, "server_name") != draft.tlsName) {
                val next = tls.toMutableMap()
                if (draft.tlsName.isBlank()) {
                    next.remove("server_name")
                } else {
                    next["server_name"] = JsonPrimitive(editedHost(draft.tlsName))
                }
                if (next.isEmpty()) fields.remove("tls") else fields["tls"] = JsonObject(next)
            }
        }
        if (usesHttp(draft) && draft.path != (fields["path"] as? JsonPrimitive)?.contentOrNull.orEmpty()) {
            if (draft.path.isEmpty()) fields.remove("path") else fields["path"] = JsonPrimitive(draft.path)
        }
        return JsonObject(fields)
    }

    private fun emptyDns(): JsonObject = buildJsonObject {
        put("servers", JsonArray(emptyList()))
        put("strategy", DnsBlock.STRATEGY_IPV4_ONLY)
    }

    private fun text(obj: JsonObject, key: String): String =
        (obj[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
}
