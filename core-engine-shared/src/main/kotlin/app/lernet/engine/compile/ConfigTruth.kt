package app.lernet.engine.compile

import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.OutboundTls
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.redact.SecretRedactor
import app.lernet.engine.RunMode
import app.lernet.engine.text.EditorWords
import app.lernet.routing.CompiledRoute
import app.lernet.routing.RouteAction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

enum class TruthFieldId {
    SERVER,
    PORT,
    TRANSPORT,
    SNI,
    FINGERPRINT,
    REALITY,
    DNS,
    TRANSPORT_MODE,
    XMUX,
    TUN_STACK,
    TUN_MTU,
    LOG_LEVEL,
    ROUTE_PREFIX,
    RUN_MODE,
    USER_RULES,
    OTHERWISE,
}

enum class FieldSource {
    PROFILE,
    GLOBAL,
    SYSTEM,
}

enum class OverrideReason {
    DNS_DROPPED_PROXIED,
    DNS_DROPPED_DIRECT_DETOUR,
    XMUX_STAMPED,
    LOG_RAISED,
}

data class FieldView(
    val id: TruthFieldId,
    val profileValue: String,
    val globalValue: String?,
    val effectiveValue: String,
    val source: FieldSource,
    val overridden: Boolean,
    val reason: OverrideReason?,
    val reasonDetail: String?,
) {
    override fun toString(): String = "FieldView(id=$id, source=$source)"
}

data class ConfigPreview(
    val fields: List<FieldView>,
    val engineJson: String,
    val errors: List<String>,
    val fullEngineJson: String = "",
    /** What LerNET changed in the user's config, plain Russian (see [ConfigNotes]). */
    val userChanges: List<String> = emptyList(),
) {
    override fun toString(): String = "ConfigPreview(fields=${fields.size}, errors=${errors.size})"
}

/** Compare two previews under the same generated credentials, never the running proxy's credentials. */
class ConfigPreviewContext(val ruleSetDirectory: String = "") {
    internal val proxy by lazy { LocalProxyAccess.random(LocalProxyAccess.USER_PORT) }
}

object ConfigTruth {
    private val json = Json { ignoreUnknownKeys = true }
    private val pretty = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }
    private val proxiedTypes = setOf("https", "tls", "tcp", "quic", "h3")

    fun preview(
        outbound: NormalizedOutbound,
        route: CompiledRoute,
        mode: RunMode,
        logLevel: String,
        dnsJson: String?,
        dnsPolicy: DnsPolicy,
        defaults: EngineDefaults = EngineDefaults(),
        context: ConfigPreviewContext = ConfigPreviewContext(),
    ): ConfigPreview {
        val effectiveLog = if (logLevel == "warn" || logLevel == "error") "info" else logLevel
        val assembled = ConfigAssembler.assemble(
            outbound = outbound,
            compiledRoute = route,
            mode = mode,
            logLevel = effectiveLog,
            dnsJson = dnsJson,
            dnsPolicy = dnsPolicy,
            defaults = defaults,
            ruleSetDirectory = context.ruleSetDirectory,
            userProxy = if (mode == RunMode.PROXY) context.proxy else null,
        )
        val input = TruthInput(
            outboundJson = outbound.singBoxJson,
            dnsJson = dnsJson,
            dnsPolicy = dnsPolicy,
            logLevel = logLevel,
            assembledJson = assembled.json,
            notes = assembled.notes,
            defaults = defaults,
            systemRoutePrefix = assembled.systemRoutePrefix,
            userRoute = assembled.userRoute,
        )
        return ConfigPreview(
            fields = fields(input),
            engineJson = redactedEngineJson(assembled.json),
            errors = assembled.errors,
            fullEngineJson = prettyEngineJson(assembled.json),
            userChanges = assembled.userChanges,
        )
    }

    fun fields(input: TruthInput): List<FieldView> {
        val owned = OutboundPatch.read(input.outboundJson)
        val config = root(input.assembledJson)
        val tun = (config?.get("inbounds") as? JsonArray)?.filterIsInstance<JsonObject>()?.firstOrNull { text(it, "type") == "tun" }
        val level = text(config?.get("log") as? JsonObject, "level")
        // The compiler places the primary exit first. Its tag belongs to the profile, it need not be "proxy".
        val assembledOutbound = (config?.get("outbounds") as? JsonArray)?.firstOrNull() as? JsonObject
        val effectiveTls = assembledOutbound?.get("tls") as? JsonObject
        val effectiveFingerprint = when {
            !OutboundTls.enabled(effectiveTls) -> ""
            OutboundTls.disabledUtls(effectiveTls) -> EditorWords.WITHOUT_UTLS
            else -> text(effectiveTls?.get("utls") as? JsonObject, "fingerprint")
        }
        val profileFingerprint = if (owned.utlsDisabled) EditorWords.WITHOUT_UTLS else owned.fingerprint
        val transport = assembledOutbound?.get("transport") as? JsonObject
        return listOfNotNull(
            input.userRoute?.let { systemPlain(TruthFieldId.RUN_MODE, if (it.mode == RunMode.FULL_VPN) "VPN" else "Прокси") },
            input.userRoute?.let { systemPlain(TruthFieldId.USER_RULES, it.conditionalRules.toString()) },
            input.userRoute?.let { systemPlain(TruthFieldId.OTHERWISE, it.otherwise.reading()) },
            textField(TruthFieldId.SERVER, owned.server, text(assembledOutbound, "server")),
            textField(TruthFieldId.PORT, owned.port, text(assembledOutbound, "server_port")),
            if (owned.hasTransport) textField(TruthFieldId.TRANSPORT, owned.transportType, text(transport, "type")) else null,
            if (owned.hasTls) textField(TruthFieldId.SNI, owned.sni, text(effectiveTls, "server_name")) else null,
            if (owned.supportsFingerprint) {
                FieldView(
                    TruthFieldId.FINGERPRINT, profileFingerprint, null, effectiveFingerprint,
                    if (profileFingerprint == effectiveFingerprint) FieldSource.PROFILE else FieldSource.SYSTEM,
                    profileFingerprint.isNotBlank() && profileFingerprint != effectiveFingerprint, null, null,
                )
            } else {
                null
            },
            realityField(owned),
            dnsField(input),
            modeField(owned, assembledOutbound),
            xmuxField(input, owned),
            systemPlain(TruthFieldId.TUN_STACK, text(tun, "stack")),
            FieldView(TruthFieldId.TUN_MTU, "", input.defaults.tunMtu.toString(), text(tun, "mtu"), FieldSource.GLOBAL, false, null, null),
            logField(input.logLevel, level),
            systemPlain(
                TruthFieldId.ROUTE_PREFIX,
                input.systemRoutePrefix.joinToString("\n") { rule ->
                    rule.entries.joinToString(" · ") { (key, value) ->
                        val printed = when (value) {
                            is JsonArray -> value.joinToString(", ") {
                                (it as? JsonPrimitive)?.contentOrNull ?: it.toString()
                            }
                            is JsonPrimitive -> value.contentOrNull.orEmpty()
                            else -> value.toString()
                        }
                        "$key $printed"
                    }
                }
            ),
        )
    }

    fun redactedEngineJson(raw: String): String {
        if (raw.isBlank()) return ""
        val element = runCatching { json.parseToJsonElement(raw) }.getOrNull()
            ?: return SecretRedactor.redact(raw)
        return SecretRedactor.redact(pretty.encodeToString(JsonElement.serializer(), element))
    }

    private fun dnsField(input: TruthInput): FieldView {
        val profileValue = profileDnsSummary(input.dnsJson)
        val effective = assembledDns(input.assembledJson)?.let { formatDns(it) }.orEmpty()
        val dropped = input.notes.firstOrNull { it.contains("dns dropped proxied resolver") }
        val directDetour = input.notes.firstOrNull { it.contains("dns dropped detour=direct") }
        val proxiedDrop = input.dnsPolicy == DnsPolicy.UNDERLAY && (dropped != null || profileLooksProxied(input.dnsJson))
        val reason = when {
            proxiedDrop -> OverrideReason.DNS_DROPPED_PROXIED
            directDetour != null -> OverrideReason.DNS_DROPPED_DIRECT_DETOUR
            else -> null
        }
        val detail = when (reason) {
            OverrideReason.DNS_DROPPED_PROXIED -> dropped?.let { "dns dropped proxied resolver" }
            OverrideReason.DNS_DROPPED_DIRECT_DETOUR -> directDetour?.let { "dns dropped detour=direct" }
            OverrideReason.XMUX_STAMPED,
            OverrideReason.LOG_RAISED,
            null,
            -> null
        }
        return FieldView(
            id = TruthFieldId.DNS,
            profileValue = profileValue,
            globalValue = if (input.dnsJson.isNullOrBlank()) input.defaults.directDnsServer else null,
            effectiveValue = effective,
            source = when {
                reason != null -> FieldSource.SYSTEM
                input.dnsJson.isNullOrBlank() -> FieldSource.GLOBAL
                else -> FieldSource.PROFILE
            },
            overridden = reason != null,
            reason = reason,
            reasonDetail = detail,
        )
    }

    private fun xmuxField(input: TruthInput, owned: OwnedOutbound): FieldView {
        val note = input.notes.firstOrNull { it.contains("xmux max_connections=") }
        val stamped = note != null
        val profileValue = owned.xmuxConcurrency
        val global = XhttpMode.channelsRange(input.defaults.xmuxChannels)
        val effective = if (stamped) global else profileValue
        return FieldView(
            id = TruthFieldId.XMUX,
            profileValue = profileValue,
            globalValue = if (stamped) global else null,
            effectiveValue = effective,
            source = if (stamped) FieldSource.GLOBAL else FieldSource.PROFILE,
            overridden = false,
            reason = if (stamped) OverrideReason.XMUX_STAMPED else null,
            reasonDetail = note,
        )
    }

    private fun logField(logLevel: String, effective: String): FieldView {
        val raised = effective == "info" && logLevel in setOf("warn", "error")
        return FieldView(
            id = TruthFieldId.LOG_LEVEL,
            profileValue = "",
            globalValue = logLevel,
            effectiveValue = effective,
            source = if (raised) FieldSource.SYSTEM else FieldSource.GLOBAL,
            overridden = raised,
            reason = if (raised) OverrideReason.LOG_RAISED else null,
            reasonDetail = null,
        )
    }

    private fun modeField(owned: OwnedOutbound, assembled: JsonObject?): FieldView {
        val transport = assembled?.get("transport") as? JsonObject
        val effective = transport?.let { text(it, "mode") }?.ifBlank { owned.mode } ?: owned.mode
        val changed = owned.mode.isNotBlank() && effective != owned.mode
        return FieldView(
            id = TruthFieldId.TRANSPORT_MODE,
            profileValue = owned.mode,
            globalValue = null,
            effectiveValue = effective,
            source = if (changed) FieldSource.SYSTEM else FieldSource.PROFILE,
            overridden = changed,
            reason = null,
            reasonDetail = null,
        )
    }

    private fun realityField(owned: OwnedOutbound): FieldView =
        textField(TruthFieldId.REALITY, owned.reality, owned.reality)

    private fun textField(id: TruthFieldId, profile: String, effectiveRaw: String): FieldView {
        val effective = effectiveRaw.ifBlank { profile }
        val changed = profile.isNotBlank() && effective != profile
        return FieldView(
            id = id,
            profileValue = profile,
            globalValue = null,
            effectiveValue = effective,
            source = if (changed) FieldSource.SYSTEM else FieldSource.PROFILE,
            overridden = changed,
            reason = null,
            reasonDetail = null,
        )
    }

    private fun RouteAction.reading() = when (this) {
        RouteAction.PROXY -> "Через выход"
        RouteAction.DIRECT -> "Напрямую"
        RouteAction.BLOCK -> "Блокировка"
    }

    private fun systemPlain(id: TruthFieldId, effective: String): FieldView =
        FieldView(
            id = id,
            profileValue = "",
            globalValue = null,
            effectiveValue = effective,
            source = FieldSource.SYSTEM,
            overridden = false,
            reason = null,
            reasonDetail = null,
        )

    fun prettyEngineJson(raw: String): String =
        runCatching { pretty.encodeToString(JsonElement.serializer(), json.parseToJsonElement(raw)) }
            .getOrDefault(raw)

    private fun profileLooksProxied(dnsJson: String?): Boolean {
        if (dnsJson.isNullOrBlank()) return false
        val servers = DnsBlock.normalize(dnsJson)["servers"] as? JsonArray ?: return false
        return servers.any { element ->
            val server = element as? JsonObject ?: return@any false
            isProxiedServer(server)
        }
    }

    private fun isProxiedServer(server: JsonObject): Boolean {
        val type = text(server, "type")
        val tag = text(server, "tag")
        val detour = text(server, "detour")
        if (tag == DnsBlock.REMOTE_TAG || tag == "remote") return true
        if (type in proxiedTypes) return true
        return detour.isNotBlank() && detour != "direct"
    }

    private fun profileDnsSummary(dnsJson: String?): String {
        if (dnsJson.isNullOrBlank()) return ""
        return serverLines(DnsBlock.normalize(dnsJson))
    }

    private fun formatDns(dns: JsonObject): String {
        val finalTag = text(dns, "final").ifBlank { "?" }
        return "final=$finalTag; ${serverLines(dns)}"
    }

    private fun serverLines(dns: JsonObject): String {
        val servers = dns["servers"] as? JsonArray ?: return ""
        return servers.mapNotNull { it as? JsonObject }.joinToString("; ") { serverLine(it) }
    }

    private fun serverLine(server: JsonObject): String {
        val type = text(server, "type").ifBlank { "?" }
        val tag = text(server, "tag")
        val host = text(server, "server")
        val detour = text(server, "detour")
        return buildString {
            append(type)
            if (tag.isNotBlank()) append(' ').append(tag)
            if (host.isNotBlank()) append(' ').append(host)
            text(server, "server_port").takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
            if (detour.isNotBlank()) append(if (detour == "direct") " detour=direct" else " · через выход")
        }
    }

    private fun assembledDns(raw: String): JsonObject? = root(raw)?.get("dns") as? JsonObject

    private fun root(raw: String): JsonObject? {
        if (raw.isBlank()) return null
        return runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
    }

    private fun text(obj: JsonObject?, key: String): String =
        (obj?.get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
}

data class TruthInput(
    val outboundJson: String,
    val dnsJson: String?,
    val dnsPolicy: DnsPolicy,
    val logLevel: String,
    val assembledJson: String,
    val notes: List<String>,
    val defaults: EngineDefaults = EngineDefaults(),
    val systemRoutePrefix: List<JsonObject> = emptyList(),
    val userRoute: AssemblyRoute? = null,
) {
    override fun toString(): String = "TruthInput(…)"
}
