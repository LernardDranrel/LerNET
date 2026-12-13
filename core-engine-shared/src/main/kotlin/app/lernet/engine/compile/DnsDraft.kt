package app.lernet.engine.compile

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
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
)

object DnsDraft {
    private val needsAddress = setOf("udp", "tcp", "tls", "https", "quic", "h3")

    fun needsAddress(draft: DnsServerDraft): Boolean = draft.type.lowercase() in needsAddress

    fun valid(draft: DnsServerDraft): Boolean = !needsAddress(draft) ||
        (app.lernet.routing.policy.PolicyDestinationAddress.normalize(draft.server.trim()) != null &&
            (draft.port.isEmpty() || draft.port.toIntOrNull() in 1..65535))

    fun primary(drafts: List<DnsServerDraft>): DnsServerDraft? =
        drafts.firstOrNull { it.primary && it.tag.isNotBlank() } ?: drafts.firstOrNull { it.tag.isNotBlank() }

    fun select(drafts: List<DnsServerDraft>, index: Int): List<DnsServerDraft> {
        val selected = drafts.singleOrNull { it.index == index && it.tag.isNotBlank() } ?: return drafts
        if (drafts.count { it.tag == selected.tag } != 1) return drafts
        return drafts.map { it.copy(primary = it.index == index) }
    }

    fun defaultPort(type: String) = when (type.lowercase()) {
        "https", "h3" -> 443
        "tls", "quic" -> 853
        else -> 53
    }

    fun add(drafts: List<DnsServerDraft>): List<DnsServerDraft> {
        val tags = drafts.mapTo(mutableSetOf()) { it.tag }
        val suffix = generateSequence(1) { it + 1 }.first { "dns-$it" !in tags }
        val id = (drafts.minOfOrNull { it.index } ?: 0).coerceAtMost(0) - 1
        return drafts + DnsServerDraft(id, "udp", "dns-$suffix", "", "")
    }

    private fun references(element: JsonElement?, tag: String): Boolean = when (element) {
        is JsonObject -> element.any { (key, value) ->
            (key in setOf("server", "domain_resolver", "address_resolver") && (value as? JsonPrimitive)?.contentOrNull == tag) ||
                references(value, tag)
        }
        is JsonArray -> element.any { references(it, tag) }
        else -> false
    }

    fun read(dnsJson: String?): List<DnsServerDraft> {
        if (dnsJson.isNullOrBlank()) return emptyList()
        val dns = DnsBlock.normalize(dnsJson)
        val servers = dns["servers"] as? JsonArray ?: return emptyList()
        return servers.mapIndexedNotNull { index, element ->
            val server = element as? JsonObject ?: return@mapIndexedNotNull null
            DnsServerDraft(
                index = index,
                type = text(server, "type"),
                tag = text(server, "tag"),
                server = text(server, "server"),
                detour = text(server, "detour"),
                port = text(server, "server_port"),
                primary = text(server, "tag").let { it.isNotBlank() && it == text(dns, "final") },
                referenced = text(server, "tag").let { tag -> tag.isNotBlank() && (references(dns["rules"], tag) ||
                    servers.any { it !== server && references(it, tag) }) },
            )
        }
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
        return JsonObject(base.toMutableMap().apply {
            put("servers", JsonArray(servers))
            val final = (get("final") as? JsonPrimitive)?.contentOrNull
            val chosen = drafts.singleOrNull { it.primary && it.tag.isNotBlank() }?.tag
            when {
                chosen != null && tags.count { it == chosen } == 1 -> put("final", JsonPrimitive(chosen))
                final !in tags && tags.isNotEmpty() -> put("final", JsonPrimitive(tags.first()))
                tags.isEmpty() -> remove("final")
            }
        }).toString()
    }

    private fun applyDraft(existing: MutableList<JsonElement>, draft: DnsServerDraft) {
        val current = existing.getOrNull(draft.index) as? JsonObject
        val next = serverObject(current, draft)
        if (draft.index in existing.indices) existing[draft.index] = next else existing += next
    }

    private fun serverObject(current: JsonObject?, draft: DnsServerDraft): JsonObject {
        val type = draft.type.ifBlank { "udp" }
        val fields = current.orEmpty().toMutableMap()
        fields["type"] = JsonPrimitive(type)
        if (draft.tag.isNotBlank()) fields["tag"] = JsonPrimitive(draft.tag)
        if (draft.detour.isNotBlank()) fields["detour"] = JsonPrimitive(draft.detour)
        if (needsAddress(draft)) {
            fields["server"] = JsonPrimitive(draft.server.trim())
            val port = draft.port.toIntOrNull()
            if (port == null) fields.remove("server_port") else fields["server_port"] = JsonPrimitive(port)
        } else if (current != null && text(current, "type") != type) {
            fields.remove("server")
            fields.remove("server_port")
        }
        return JsonObject(fields)
    }

    private fun emptyDns(): JsonObject = buildJsonObject {
        put("servers", JsonArray(emptyList()))
        put("strategy", DnsBlock.STRATEGY_IPV4_ONLY)
    }

    private fun text(obj: JsonObject, key: String): String =
        obj[key]?.jsonPrimitive?.contentOrNull.orEmpty()
}
