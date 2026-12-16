package app.lernet.engine.compile

import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.engine.RunMode
import app.lernet.engine.boost.BoostPause
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.boost.BoostRequest
import app.lernet.engine.policy.HandshakeKey
import app.lernet.routing.CompiledRoute
import app.lernet.routing.GeoRuleSets
import app.lernet.routing.RouteAction
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RoutePlatformRules
import app.lernet.routing.policy.VpnEntryRules
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Computed before service rules and the final reject are lowered into sing-box JSON. */
data class AssemblyRoute(val mode: RunMode, val conditionalRules: Int, val otherwise: RouteAction)

data class AssembledConfig(
    val json: String,
    val proxyTag: String,
    val errors: List<String>,
    val notes: List<String> = emptyList(),
    /** Proxy mode: the only login/password the 127.0.0.1:2080 listener accepts. */
    val userProxy: LocalProxyAccess? = null,
    /** The main login/password for LerNET's own requests through the internal app-in listener. */
    val appProxy: LocalProxyAccess? = null,
    /** Folder backups carried only to be checked through this core: outbound id → tag. No rule routes to them. */
    val standbyTags: Map<String, String> = emptyMap(),
    val systemRoutePrefix: List<JsonObject> = emptyList(),
    val boost: BoostPlan? = null,
    val boostNote: String? = null,
    val boostPause: BoostPause? = null,
    val guardedSiteJson: String? = null,
    val userRoute: AssemblyRoute? = null,
) {
    override fun toString(): String = "AssembledConfig(valid=$isValid, errors=${errors.size})"

    val isValid: Boolean get() = errors.isEmpty()

    /** What LerNET changed in the user's config, for the screen (see [ConfigNotes]). */
    val userChanges: List<String> get() = ConfigNotes.userVisible(notes)

    inline fun checkOptionalBoost(accept: (String) -> Boolean, ordinary: () -> AssembledConfig): AssembledConfig {
        val plan = boost ?: return this
        if (!isValid || accept(json)) return this
        val reason = "Ядро не приняло конфигурацию с резервами. Для этого сеанса используется основной конфиг."
        return ordinary().copy(boostNote = "Boost приостановлен. $reason", boostPause = BoostPause(plan.folderId, reason))
    }

    inline fun checkOptionalSite(accept: (String) -> Boolean): AssembledConfig {
        val candidate = guardedSiteJson ?: return this
        return if (isValid && accept(candidate)) {
            copy(json = candidate, guardedSiteJson = null)
        } else {
            copy(guardedSiteJson = null)
        }
    }

    inline fun checkOptionalRoutes(
        prepareBoost: () -> Boolean,
        accept: (String) -> Boolean,
        ordinary: () -> AssembledConfig,
    ): AssembledConfig {
        if (!isValid) return this
        if (boost == null) {
            val preferred = checkOptionalSite(accept)
            if (standbyTags.isEmpty() || preferred.json != json || accept(json)) return preferred
            // A malformed optional backup must not cost a valid primary at cold start.
            val basic = ordinary().checkOptionalSite(accept)
            return basic.copy(
                boostNote = boostNote, boostPause = boostPause,
                notes = basic.notes + "Ядро не приняло дополнительные выходы. Проверка резервов в этом сеансе ограничена.",
            )
        }
        val prepared = prepareBoost()
        val preferred = if (prepared) checkOptionalSite(accept) else this
        return preferred.checkOptionalBoost({ prepared && (preferred.json != json || accept(it)) }) {
            ordinary().checkOptionalSite(accept)
        }
    }
}

/** Resolver policy travels with its source. A preview and a running session must see the same pair. */
class ProfileDns(val json: String? = null, val policy: DnsPolicy = DnsPolicy.DEFAULT)

/** Platform resources and optional capabilities supplied by the session owner. */
class AssemblyOptions(
    val ruleSetDirectory: String = "",
    val defaults: EngineDefaults = EngineDefaults(),
    val platform: EnginePlatform = EnginePlatform.ANDROID,
    /** Proxy mode only. Null asks for a fresh random login and password. */
    val userProxy: LocalProxyAccess? = null,
    /**
     * LerNET's own requests while the connection is on. They always go to the VPN server,
     * whatever the user's rules say. Null: no internal listener at all.
     */
    val appProxy: LocalProxyAccess? = null,
    /**
     * Folder backups to carry as extra outbounds, so a backup is checked by a real request through it
     * (a full handshake with its server) while the running connection stays up. Nothing routes to them.
     */
    val standby: List<NormalizedOutbound> = emptyList(),
    val boost: BoostRequest? = null,
)

object ConfigAssembler {
    const val SNIFF_TIMEOUT = "300ms"
    const val TUN_MTU = 1500
    const val TUN_ADDRESS = "172.19.0.1/30"
    const val WINDOWS_TUN_INTERFACE = "LerNET"
    const val TUN_STACK = "gvisor"

    /** Internal listener for LerNET's own requests (updates, subscriptions, checks). Never without a password. */
    const val APP_PROXY_PORT = 2081
    internal const val STANDARD_ACTION_COUNT = 3

    // Keep an unusually expensive diagnostic graph out of ordinary VPN startup.
    private const val SITE_GUARD_LIMIT = 512 * 1024
    const val ANDROID_PROBE_URL = "https://cp.cloudflare.com/generate_204"
    const val TUN_ADDRESS_V6 = "fdfe:dcba:9876::1/126"

    /** Same prefix as [app.lernet.engine.live.LiveVia]: standby checks never count as replies of the active config. */
    const val STANDBY_TAG_PREFIX = "standby-"
    const val MAX_STANDBY = 4

    /** Plain proxy outbounds only: nothing that brings its own interface, chain or endpoint. */
    private val STANDBY_TYPES = setOf(
        "vless", "vmess", "trojan", "shadowsocks", "hysteria2", "tuic", "anytls",
        "socks", "http", "ssh", "hysteria", "naive"
    )

    private val json = Json { ignoreUnknownKeys = true }

    /** A single outbound and its resolvers. No listener, TUN, OS routes or user traffic. */
    class Diagnostic internal constructor(val json: String, val tag: String)

    fun diagnostic(
        outbound: NormalizedOutbound,
        dnsJson: String? = null,
        dnsPolicy: DnsPolicy = DnsPolicy.DEFAULT,
        defaults: EngineDefaults = EngineDefaults(),
    ): Diagnostic {
        val source = json.parseToJsonElement(outbound.singBoxJson).jsonObject
        val type = source["type"]?.jsonPrimitive?.content
        require(type in STANDBY_TYPES && ExternalExitProfiles.INTERFACE_FIELD !in source && "detour" !in source) {
            "Этот выход нельзя проверить отдельно"
        }
        val tag = outbound.tag
        require(tag.isNotBlank() && tag != "direct")
        val stamped = stamp(source, tag, defaults)
        val dns = DnsBlock.prepare(dnsJson, tag, dnsPolicy, defaults.directDnsServer).dns
        val root = buildJsonObject {
            putJsonObject("log") { put("level", "error") }
            put("dns", dns)
            put("outbounds", outboundArray(stamped, emptyList()))
            put("route", routeBlock(emptyList(), tag, dns, emptyList()))
        }
        require(DnsDependency.dangling(root).isEmpty()) { "Не удалось собрать DNS для проверки" }
        return Diagnostic(root.toString(), tag)
    }

    /** Also works after restoring a saved launch. A reused id cannot point at a different server. */
    fun installedStandby(compiled: String, outbound: NormalizedOutbound, defaults: EngineDefaults): String? =
        runCatching {
            val source = json.parseToJsonElement(outbound.singBoxJson).jsonObject
            val entries = json.parseToJsonElement(compiled).jsonObject["outbounds"] as? JsonArray
            entries?.drop(1)?.firstNotNullOfOrNull { entry ->
                val tag = entry.jsonObject["tag"]?.jsonPrimitive?.content ?: return@firstNotNullOfOrNull null
                tag.takeIf { standbyTag.matches(it) && entry == stamp(source, it, defaults) }
            }
        }.getOrNull()

    private fun stamp(source: JsonObject, tag: String, defaults: EngineDefaults): JsonObject {
        val stamped = TlsHandshake.apply(JsonObject(source + ("tag" to JsonPrimitive(tag))), defaults)
        return XhttpMode.normalize(stamped, defaults.xmuxChannels).outbound
    }

    fun assemble(
        outbound: NormalizedOutbound,
        compiledRoute: CompiledRoute,
        mode: RunMode,
        logLevel: String,
        dns: ProfileDns = ProfileDns(),
        options: AssemblyOptions = AssemblyOptions(),
    ): AssembledConfig {
        if (!compiledRoute.isValid) {
            return AssembledConfig("", outbound.tag, compiledRoute.errors.map { "${it.field}: ${it.message}" })
        }
        val source = runCatching { json.parseToJsonElement(outbound.singBoxJson).jsonObject }.getOrNull()
            ?: return AssembledConfig("", outbound.tag, listOf("outbound: повреждённый JSON узла"))
        if (ExternalExitProfiles.INTERFACE_FIELD in source) return expertOnly(outbound.tag)
        val platform = when (options.platform) {
            EnginePlatform.WINDOWS -> RoutePlatform.WINDOWS
            EnginePlatform.ANDROID -> RoutePlatform.ANDROID
        }
        // Also protect callers that supplied a route compiled without a platform.
        val unsupported = compiledRoute.rules.filter { RoutePlatformRules.unsupported(it.match, platform) }
        val active = compiledRoute.copy(rules = compiledRoute.rules - unsupported.toSet())
        val ruleSets = ruleSetEntries(active, options.ruleSetDirectory)
        val inactive = (compiledRoute.inactiveNodeIds + unsupported.map { it.nodeId }).size
        return if (ruleSets.error != null) {
            AssembledConfig("", outbound.tag, listOf(ruleSets.error))
        } else {
            VpnPlan(outbound, source, active, mode, dns, options, platform, ruleSets).build(logLevel, inactive)
        }
    }

    private fun expertOnly(tag: String) = AssembledConfig(
        "", tag,
        listOf(
            "Подтверждённый интерфейс Windows используется только в Эксперте. " +
                "Выберите его целью правила в «Эксперте»; обычный VPN этот выход не запускает.",
        )
    )

    /** Validated inputs for a single call. Both JSON variants share tags, credentials and route order. */
    private class VpnPlan(
        private val outbound: NormalizedOutbound,
        source: JsonObject,
        private val activeRoute: CompiledRoute,
        private val mode: RunMode,
        profileDns: ProfileDns,
        options: AssemblyOptions,
        routingPlatform: RoutePlatform,
        private val ruleSets: RuleSetAttach,
    ) {
        private val defaults = options.defaults
        private val boost = options.boost
        private val appProxy = options.appProxy
        private val taggedRaw = TlsHandshake.apply(JsonObject(source + ("tag" to JsonPrimitive(outbound.tag))), defaults)
        private val xhttp = XhttpMode.normalize(taggedRaw, defaults.xmuxChannels)
        private val tagged = xhttp.outbound
        private val pipeNames = activeRoute.rules.map { it.pipeName.trim() }.filter { it.isNotEmpty() }.distinct()
        private val pipeTags = PipeAffinity.tags(pipeNames, setOf(outbound.tag, "direct"))
        private val clones = pipeNames.map { name -> PipeAffinity.clone(taggedRaw, pipeTags.getValue(name), defaults.xmuxChannels) }
        private val standbyOutbounds = standbyEntries(options.standby, outbound, defaults)
        private val boostConfig = BoostConfig.build(boost, outbound, defaults)
        private val proxyAccess = if (mode == RunMode.PROXY) {
            options.userProxy ?: LocalProxyAccess.random(LocalProxyAccess.USER_PORT)
        } else {
            null
        }
        private val entry = VpnEntryRules(routingPlatform, defaults.bypassApps)
        private val inbound = inboundFor(mode, defaults, options.platform, proxyAccess, entry)
        private val preparedDns = DnsBlock.prepare(profileDns.json, outbound.tag, profileDns.policy, defaults.directDnsServer)
        private val userRules = RouteCompiler.toSingBoxRules(activeRoute, outbound.tag, pipeTags)
        private val networkAware = userRules.any(ConnectionNetworkDns::usesUplink)
        private val dns =
            if (networkAware) ConnectionNetworkDns.apply(preparedDns.dns, userRules, activeRoute.finalAction) else preparedDns.dns
        private val system = platformRules(mode, networkAware, entry)
        private val prefix = listOfNotNull(appProxy?.let { SiteProbeAccounts.route(outbound.tag) }) + system
        private val userRoutes = boostConfig.route(userRules, outbound.tag, activeRoute.finalAction) + finalReject(activeRoute)
        private val finalTag = when (activeRoute.finalAction) {
            RouteAction.PROXY -> outbound.tag
            RouteAction.DIRECT,
            RouteAction.BLOCK,
            -> "direct"
        }
        private val outbounds =
            outboundArray(tagged, clones.map { it.outbound } + standbyOutbounds.map { it.second } + boostConfig.outbounds)
        private val attached = ruleSets.entries + boostConfig.ruleSets

        fun build(logLevel: String, inactiveCount: Int): AssembledConfig {
            val root = configuration(logLevel)
            val siteConfig = guardedSite(root)
            val notes = notes(inactiveCount)
            val graphProblems = DnsDependency.dangling(root)
            return AssembledConfig(
                json = root.toString(),
                proxyTag = outbound.tag,
                errors = graphProblems,
                notes = notes,
                userProxy = proxyAccess,
                appProxy = appProxy,
                systemRoutePrefix = prefix,
                standbyTags = standbyOutbounds.associate { (id, obj) -> id to obj.getValue("tag").jsonPrimitive.content },
                boost = boostConfig.plan,
                boostNote = boostConfig.note,
                boostPause = boost?.takeIf { boostConfig.plan == null }?.let { request ->
                    boostConfig.note?.let { BoostPause(request.folderId, it) }
                },
                guardedSiteJson = siteConfig,
                userRoute = AssemblyRoute(mode, activeRoute.rules.size, activeRoute.finalAction),
            )
        }

        private fun configuration(logLevel: String): JsonObject = buildJsonObject {
            putJsonObject("log") {
                put("level", logLevel)
                put("timestamp", true)
            }
            put("dns", dns)
            put(
                "inbounds",
                buildJsonArray {
                    add(inbound)
                    if (appProxy != null) add(localListener(LocalListeners.APP_PROXY_TAG, appProxy))
                }
            )
            put("outbounds", outbounds)
            put("route", routeBlock(prefix + userRoutes, finalTag, dns, attached))
        }

        private fun guardedSite(root: JsonObject): String? {
            val access = appProxy ?: return null
            if (HandshakeKey.fromOutbound(tagged) == null) return null
            val platformConditions = system.drop(STANDARD_ACTION_COUNT)
            val guard = SiteProbeGate.rejectRule(platformConditions + userRules, activeRoute.finalAction == RouteAction.PROXY)
            if (guard != null && guard.toString().length > SITE_GUARD_LIMIT) return null
            val accounts = SiteProbeAccounts.create(access, outbound.tag, boostConfig.plan, outbounds)
            val augmented = listOf(SiteProbeAccounts.route(outbound.tag, access.username)) + system.take(STANDARD_ACTION_COUNT) +
                accounts.routes(guard) + platformConditions + userRoutes
            return JsonObject(
                root + mapOf(
                    "inbounds" to JsonArray(listOf(inbound, localListener(LocalListeners.APP_PROXY_TAG, access, accounts.users))),
                    "outbounds" to JsonArray(outbounds + accounts.outbounds),
                    "route" to routeBlock(augmented, finalTag, dns, attached),
                )
            ).toString()
        }

        private fun notes(inactiveCount: Int): List<String> = buildList {
            if (inactiveCount > 0) {
                add(
                    "На этом устройстве неактивны ветки другой платформы: $inactiveCount. Они сохранены для редактирования и экспорта."
                )
            }
            xhttp.note?.let(::add)
            clones.mapNotNull { it.note }.forEach(::add)
            addAll(preparedDns.notes)
            add(SniffRematch.note(finalTag))
            add("stack=$TUN_STACK")
            if (ruleSets.entries.isNotEmpty()) add("rule-set=${ruleSets.entries.size}")
        }
    }

    private val standbyTag = Regex("""$STANDBY_TAG_PREFIX[1-9][0-9]*""")

    private fun standbyIndexes(outbounds: JsonArray): Set<Int> =
        outbounds.indices.filterTo(hashSetOf()) { index ->
            // The first outbound is the active cassette. It may have a user-supplied tag.
            index > 0 &&
                ((outbounds[index] as? JsonObject)?.get("tag") as? JsonPrimitive)
                    ?.content?.let(standbyTag::matches) == true
        }

    /** True when [json] carries folder backups for checks ([STANDBY_TAG_PREFIX]). */
    fun hasStandby(json: String): Boolean = json.contains("\"$STANDBY_TAG_PREFIX") &&
        runCatching {
            val entries = this.json.parseToJsonElement(json).jsonObject["outbounds"] as? JsonArray
            entries != null && standbyIndexes(entries).isNotEmpty()
        }.getOrDefault(false)

    /** [json] without the standby outbounds; nothing routes to them, so nothing else changes. */
    fun withoutStandby(json: String): String {
        if (!json.contains("\"$STANDBY_TAG_PREFIX")) return json
        val root = runCatching { this.json.parseToJsonElement(json).jsonObject }.getOrNull()
        val outbounds = root?.get("outbounds") as? JsonArray ?: return json
        val standby = standbyIndexes(outbounds)
        if (standby.isEmpty()) return json
        val kept = outbounds.filterIndexed { index, _ -> index !in standby }
        return JsonObject(root.toMutableMap().apply { put("outbounds", JsonArray(kept)) }).toString()
    }

    fun canStandBy(outbound: NormalizedOutbound): Boolean = standbyOptions(outbound) != null

    private fun standbyOptions(candidate: NormalizedOutbound): JsonObject? {
        if (candidate.type.lowercase() !in STANDBY_TYPES) return null
        val options = runCatching { json.parseToJsonElement(candidate.singBoxJson).jsonObject }.getOrNull() ?: return null
        if (ExternalExitProfiles.INTERFACE_FIELD in options ||
            "detour" in options ||
            (options["type"] as? JsonPrimitive)?.content !in STANDBY_TYPES
        ) {
            return null
        }
        return options
    }

    private fun standbyEntries(
        standby: List<NormalizedOutbound>,
        active: NormalizedOutbound,
        defaults: EngineDefaults,
    ): List<Pair<String, JsonObject>> = standby
        .asSequence()
        .filter { it.id != active.id }
        .mapNotNull { candidate -> standbyOptions(candidate)?.let { candidate.id to it } }
        .distinctBy { it.first }
        .take(MAX_STANDBY)
        .mapIndexed { index, (id, obj) ->
            val tag = if (active.tag == "$STANDBY_TAG_PREFIX${index + 1}") {
                "$STANDBY_TAG_PREFIX${MAX_STANDBY + 1}"
            } else {
                "$STANDBY_TAG_PREFIX${index + 1}"
            }
            id to stamp(obj, tag, defaults)
        }.toList()

    private fun ruleSetEntries(route: CompiledRoute, directory: String): RuleSetAttach {
        val tags = GeoRuleSets.tags(route.rules.flatMap { it.match.geoip })
        val missing = GeoRuleSets.missing(route.rules.flatMap { it.match.geoip })
        if (missing.isNotEmpty()) {
            return RuleSetAttach(emptyList(), "Нет набора адресов для страны: ${missing.joinToString()}")
        }
        if (tags.isEmpty()) return RuleSetAttach(emptyList(), null)
        if (directory.isBlank()) return RuleSetAttach(emptyList(), "Каталог наборов стран не задан")
        val root = File(directory)
        val entries = tags.map { tag ->
            buildJsonObject {
                put("type", "local")
                put("tag", tag)
                put("format", "binary")
                put("path", File(root, "$tag.srs").path.replace('\\', '/'))
            }
        }
        return RuleSetAttach(entries, null)
    }

    private fun outboundArray(tagged: JsonObject, pipes: List<JsonObject>): JsonArray =
        buildJsonArray {
            add(tagged)
            pipes.forEach { add(it) }
            // Empty direct (type+tag only). Route rules may select it.
            // DNS servers must not set detour to this tag: lx.8 IsEmpty() rejects it.
            add(
                buildJsonObject {
                    put("type", "direct")
                    put("tag", "direct")
                },
            )
        }

    private fun platformRules(mode: RunMode, networkAware: Boolean, entry: VpnEntryRules): List<JsonObject> =
        buildList {
            // Canonical: sniff without inbound so TCP rematches after timeout.
            // Hijack port 53 then protocol=dns (sing-box#3878). Never mixed.
            add(
                buildJsonObject {
                    put("action", "sniff")
                    put("timeout", SNIFF_TIMEOUT)
                },
            )
            entry.ordered(fullVpn = mode == RunMode.FULL_VPN, networkAware = networkAware).mapTo(this) { it.toNative() }
        }

    private fun finalReject(compiledRoute: CompiledRoute): List<JsonObject> =
        if (compiledRoute.finalAction == RouteAction.BLOCK) {
            listOf(buildJsonObject { put("action", "reject") })
        } else {
            emptyList()
        }

    private fun routeBlock(
        rules: List<JsonObject>,
        finalTag: String,
        dns: JsonObject,
        ruleSets: List<JsonObject>,
    ): JsonObject = buildJsonObject {
        put("auto_detect_interface", true)
        DnsBlock.preferredResolverTag(dns)?.let { put("default_domain_resolver", it) }
        if (ruleSets.isNotEmpty()) {
            put("rule_set", buildJsonArray { ruleSets.forEach { add(it) } })
        }
        put("rules", buildJsonArray { rules.forEach { add(it) } })
        put("final", finalTag)
    }

    private fun inboundFor(
        mode: RunMode,
        defaults: EngineDefaults,
        platform: EnginePlatform,
        proxyAccess: LocalProxyAccess?,
        entry: VpnEntryRules,
    ): JsonObject =
        when (mode) {
            RunMode.FULL_VPN -> buildJsonObject {
                put("type", "tun")
                put("tag", LocalListeners.USER_TUN_TAG)
                // Android supplies an existing fd; Windows needs sing-box to create the adapter.
                if (platform == EnginePlatform.WINDOWS) put("interface_name", WINDOWS_TUN_INTERFACE)
                put(
                    "address",
                    buildJsonArray {
                        add(JsonPrimitive(TUN_ADDRESS))
                        // IPv6 goes into the VPN on both platforms (Android used to drop it, Windows tunnelled it).
                        // DNS stays ipv4_only, so sites are still reached over IPv4; nothing leaks either way.
                        add(JsonPrimitive(TUN_ADDRESS_V6))
                    },
                )
                put("mtu", defaults.tunMtu.coerceIn(1280, 9000))
                // Explicit gvisor. Omit defaults mixed (system TCP + gvisor UDP):
                // QUIC/packet alive, TCP dials dead. Never emit mixed.
                put("stack", TUN_STACK)
                put("auto_route", true)
                // Windows: without it DNS can leave through the physical adapter. Android has no use for it.
                put("strict_route", platform == EnginePlatform.WINDOWS && defaults.strictRoute)
                // Audit R3: Android takes these apps out of the VPN itself (TunEstablisher → addDisallowedApplication).
                val bypass = entry.applications
                if (platform == EnginePlatform.ANDROID && bypass.isNotEmpty()) {
                    put("exclude_package", buildJsonArray { bypass.forEach { add(JsonPrimitive(it)) } })
                }
            }
            RunMode.PROXY -> localListener(LocalListeners.USER_PROXY_TAG, checkNotNull(proxyAccess))
        }

    /** Loopback SOCKS/HTTP listener that refuses everyone without the login and password. */
    private fun localListener(
        tag: String,
        access: LocalProxyAccess,
        additionalUsers: Collection<LocalProxyAccess> = emptyList(),
    ): JsonObject = buildJsonObject {
        put("type", "mixed")
        put("tag", tag)
        put("listen", LocalProxyAccess.HOST)
        put("listen_port", access.port)
        put(
            "users",
            buildJsonArray {
                (listOf(access) + additionalUsers).forEach { user ->
                    add(
                        buildJsonObject {
                            put("username", user.username)
                            put("password", user.password)
                        }
                    )
                }
            }
        )
    }

    private data class RuleSetAttach(val entries: List<JsonObject>, val error: String?)
}
