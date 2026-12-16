package app.lernet.engine.policy

import app.lernet.config.model.DnsPolicy
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.compile.DnsBlock
import app.lernet.engine.compile.DnsDependency
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.EnginePlatform
import app.lernet.engine.policy.PolicyConfigAssembler.BOOTSTRAP_DNS_TAG
import app.lernet.engine.policy.PolicyConfigAssembler.DIRECT_DNS_TAG
import app.lernet.engine.policy.PolicyConfigAssembler.DIRECT_TAG
import app.lernet.engine.policy.PolicyExits.Resolution
import app.lernet.routing.policy.PolicyDnsMode
import app.lernet.routing.policy.PolicyDnsSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Bind each DNS profile once per exit and protection mode. Only this registry adds DNS servers. */
internal class PolicyDnsServers(
    private val platform: EnginePlatform,
    private val defaults: EngineDefaults,
    private val exits: PolicyExits,
    directDns: PolicyDnsSettings,
    private val notes: MutableSet<String>,
) {
    class Binding(val final: String, val rules: List<JsonObject> = emptyList(), val strategy: JsonElement? = null)

    private val dnsServers = linkedMapOf<String, JsonObject>()
    private val bindings = mutableMapOf<String, Binding>()
    val servers: JsonArray get() = JsonArray(dnsServers.values.toList())

    init {
        dnsServers[BOOTSTRAP_DNS_TAG] = buildJsonObject {
            put("type", "local")
            put("tag", BOOTSTRAP_DNS_TAG)
            if (platform == EnginePlatform.WINDOWS) put("lernet_preserve_destination", true)
        }
        dnsServers[DIRECT_DNS_TAG] = buildJsonObject {
            put("tag", DIRECT_DNS_TAG)
            if (directDns.mode == PolicyDnsMode.CUSTOM) {
                put("type", "udp")
                put("server", directDns.server)
                if (platform == EnginePlatform.WINDOWS) put("lernet_system_route", true)
            } else {
                put("type", "local")
                if (platform == EnginePlatform.WINDOWS) put("lernet_preserve_destination", true)
            }
        }
        notes += if (directDns.mode == PolicyDnsMode.SYSTEM) {
            "DNS прямого трафика: исходная сеть; публичный сервер автоматически не подставляется."
        } else {
            "DNS прямого трафика: ${directDns.server}, выбран в настройках Expert. Резервная подмена отключена."
        }
        notes += "Адреса VPN-серверов разрешаются через исходную сеть; защищённые ветки используют DNS своего выхода."
    }

    fun bind(resolution: Resolution, protected: Boolean): Binding {
        val tag = resolution.tag
        if (tag == null || tag == DIRECT_TAG) return Binding(DIRECT_DNS_TAG)
        val profile = requireNotNull(resolution.profile)
        val policy = DnsPolicy.fromStorage(profile.dnsPolicy)
        if (resolution.folder) validateFolder(tag)
        if (!protected && policy == DnsPolicy.UNDERLAY) return Binding(DIRECT_DNS_TAG)
        val prefix = "dns-$tag-${if (protected) "protected" else "profile"}"
        return bindings.getOrPut(prefix) {
            Registration(tag, protected, resolution.folder, policy, profile, prefix).register()
        }
    }

    private fun validateFolder(tag: String) {
        val settings = exits.folderMembers(tag).map { member ->
            DnsPolicy.fromStorage(member.dnsPolicy) to preparedDns(member).toString()
        }
        if (settings.distinct().size > 1) {
            throw AssemblyProblem(
                "DNS: у выходов папки разные настройки DNS. " +
                    "Задай одинаковые настройки для динамического выбора."
            )
        }
    }

    private fun preparedDns(profile: TransferProfile): JsonObject =
        DnsPolicy.fromStorage(profile.dnsPolicy).let { policy ->
            DnsBlock.prepare(
                profile.dnsJson.takeIf { policy == DnsPolicy.PROFILE },
                "proxy", if (policy == DnsPolicy.TUNNEL) DnsPolicy.TUNNEL else DnsPolicy.PROFILE, defaults.directDnsServer,
            ).dns
        }

    private inner class Registration(
        private val tag: String,
        private val protected: Boolean,
        private val folder: Boolean,
        private val policy: DnsPolicy,
        profile: TransferProfile,
        prefix: String,
    ) {
        private val prepared = preparedDns(profile)
        private val original = profile.dnsJson?.takeIf { policy == DnsPolicy.PROFILE && it.isNotBlank() }
            ?.let { Json.parseToJsonElement(it) as? JsonObject }
        private val explicit = original?.let(DnsDependency::dnsServers)?.mapNotNull(DnsDependency::tagOf).orEmpty().toSet()
        private val names = PolicyDnsNamespace(prefix, prepared)
        private val tcpOnly = exits.isTcpOnly(tag)
        private val windowsLocal = !protected && platform == EnginePlatform.WINDOWS

        fun register(): Binding {
            if (windowsLocal && original != null) rejectActiveDhcp(original)
            PolicyDnsGraph.validate(names.sources)
            val reachable = PolicyDnsGraph.reachable(prepared)
            for (source in names.sources) {
                val id = DnsDependency.tagOf(source) ?: throw AssemblyProblem("DNS: сервер конфига без идентификатора")
                dnsServers[names.server(id)] = server(source, id, id in reachable)
            }
            // Normalization can supply ipv4_only. Only an explicit legacy strategy belongs in a route action.
            return Binding(names.final, names.rules(prepared), original?.get("strategy"))
        }

        private fun rejectActiveDhcp(dns: JsonObject) {
            val used = PolicyDnsGraph.reachable(dns)
            val active = DnsDependency.dnsServers(dns).any {
                it["type"]?.jsonPrimitive?.contentOrNull == "dhcp" && DnsDependency.tagOf(it) in used
            }
            if (active) unsupportedDhcp()
        }

        private fun unsupportedDhcp(): Nothing =
            throw AssemblyProblem("DNS: для DHCP DNS конфига Windows укажи адрес сервера явно или выбери DNS исходной сети")

        private fun server(source: JsonObject, id: String, reachable: Boolean): JsonObject {
            val type = (source["type"] as? JsonPrimitive)?.contentOrNull
            return when {
                windowsLocal && type in setOf("local", "dhcp") -> {
                    if (type == "dhcp" && id in explicit && reachable) unsupportedDhcp()
                    if (reachable) notes += "Имя DNS-сервера разрешается через DNS исходной сети, без публичной подмены."
                    buildJsonObject {
                        put("type", "local")
                        put("tag", names.server(id))
                        put("lernet_preserve_destination", true)
                    }
                }
                protected && type in setOf("local", "dhcp", "fakeip") -> protectedServer(id)
                protected && type !in setOf("udp", "tcp", "tls", "https", "quic", "h3", "group") ->
                    throw AssemblyProblem(
                        "DNS: этот тип сервера не подтверждает защищённый удалённый путь. " +
                            "Используй UDP, TCP, TLS или HTTPS сервер для защищённой ветки."
                    )
                else -> rewrite(source, id, type)
            }
        }

        private fun protectedServer(id: String): JsonObject {
            notes += "Локальный DNS конфига заменён DNS через туннель для защищённых веток."
            return buildJsonObject {
                put("type", if (tcpOnly) "tcp" else "udp")
                put("tag", names.server(id))
                put("server", defaults.directDnsServer)
                put("detour", tag)
            }
        }

        private fun rewrite(source: JsonObject, id: String, type: String?): JsonObject {
            val fields = source.toMutableMap()
            fields["tag"] = JsonPrimitive(names.server(id))
            if (type == "group") fields["servers"] = names.group(source)
            DnsDependency.resolverRef(source)?.let { fields["domain_resolver"] = JsonPrimitive(names.resolver(it)) }
            fields.remove("address_resolver")
            val detour = DnsDependency.detourOf(source)
            if (tcpOnly && (protected || detour != null) && type in setOf("udp", "quic", "h3")) {
                requireTcp(id, type)
                fields["type"] = JsonPrimitive("tcp")
            }
            when {
                type == "group" -> {
                    // A group names its members. Only the members carry detours.
                    fields.remove("detour")
                    fields.remove("domain_resolver")
                }
                protected -> {
                    fields["detour"] = JsonPrimitive(tag)
                    fields["domain_resolver"] = JsonPrimitive(BOOTSTRAP_DNS_TAG)
                }
                detour != null -> fields["detour"] = JsonPrimitive(mappedDetour(detour))
            }
            return JsonObject(fields)
        }

        private fun requireTcp(id: String, type: String?) {
            if (id in explicit || type != "udp") {
                throw AssemblyProblem(
                    "DNS: этот выход передаёт только TCP. " +
                        "Выбери TCP, TLS или HTTPS вместо UDP/QUIC DNS в конфиге."
                )
            }
            notes += "Выход передаёт только TCP: DNS по умолчанию отправляется через него по TCP."
        }

        private fun mappedDetour(detour: String): String {
            // Generated tunnel DNS is already scoped. PROFILE references user-defined tags.
            if (folder || policy == DnsPolicy.TUNNEL) return tag
            return exits.mappedTag(tag, detour) ?: throw AssemblyProblem("DNS: выход DNS конфига отсутствует")
        }
    }
}
