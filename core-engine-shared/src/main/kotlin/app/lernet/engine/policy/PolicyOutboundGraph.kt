package app.lernet.engine.policy

import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.TlsHandshake
import app.lernet.engine.compile.XhttpMode
import app.lernet.engine.policy.PolicyConfigAssembler.BOOTSTRAP_DNS_TAG
import app.lernet.engine.policy.PolicyConfigAssembler.digest
import app.lernet.routing.policy.normalized
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/**
 * Compile only the selected outbound and its dependencies. Children are completed first,
 * so shared subgraphs are parsed once and capability checks never recurse through a selector twice.
 */
internal class PolicyOutboundGraph(
    profile: TransferProfile,
    tag: String,
    private val defaults: EngineDefaults,
    private val notes: MutableSet<String>,
) {
    private val sources = profile.outbounds.associateBy { it.tag }
    private val selected = profile.outbounds.firstOrNull { it.id == profile.selectedOutboundId }
    private val walking = linkedSetOf<String>()
    private val capabilities = mutableMapOf<String, Capabilities>()
    private val compiled = linkedMapOf<String, JsonObject>()

    val tags: Map<String, String>
    val outbounds: Map<String, JsonObject> get() = compiled
    val canDialDirect: Boolean
    val tcpOnly: Boolean

    init {
        if (sources.size != profile.outbounds.size) throw AssemblyProblem("У конфига повторяются теги внутренних выходов")
        val main = selected ?: throw AssemblyProblem("У конфига не выбран выход")
        tags = sources.mapValues { (_, source) -> if (source.id == main.id) tag else "$tag-dep-${digest(source.id)}" }
        val root = compile(main.tag)
        canDialDirect = root.canDialDirect
        tcpOnly = root.tcpOnly
    }

    private class Capabilities(val canDialDirect: Boolean, val tcpOnly: Boolean)

    private fun compile(sourceTag: String): Capabilities {
        capabilities[sourceTag]?.let { return it }
        if (walking.size >= 64) throw AssemblyProblem("Слишком большая глубина внутренних выходов конфига")
        if (!walking.add(sourceTag)) throw AssemblyProblem("У конфига цикл внутренних выходов")
        val raw = source(sourceTag)
        val type = raw.getValue("type").jsonPrimitive.content
        val detour = (raw["detour"] as? JsonPrimitive)?.contentOrNull?.let(::compile)
        val members = (raw["outbounds"] as? JsonArray).orEmpty().map { compile(it.jsonPrimitive.content) }
        val rewritten = rewrite(sourceTag, raw, type)
        val normalized = XhttpMode.normalize(TlsHandshake.apply(rewritten, defaults), defaults.xmuxChannels)
        normalized.note?.let(notes::add)
        compiled[tags.getValue(sourceTag)] = normalized.outbound
        walking.remove(sourceTag)
        return classify(type, raw, detour, members).also { capabilities[sourceTag] = it }
    }

    private fun source(sourceTag: String): JsonObject {
        val source = sources[sourceTag] ?: throw AssemblyProblem("Внутренний выход конфига отсутствует")
        val raw = Json.parseToJsonElement(source.singBoxJson) as? JsonObject
            ?: throw AssemblyProblem("Некорректный формат выхода конфига")

        val type = (raw["type"] as? JsonPrimitive)?.contentOrNull
        if (type.isNullOrBlank() || type in setOf("block", "dns", "wireguard", "urltest")) {
            throw AssemblyProblem("Тип внутреннего выхода не поддерживается Экспертом в этом ядре")
        }
        return raw
    }

    private fun rewrite(sourceTag: String, raw: JsonObject, type: String): JsonObject {
        val fields = raw.toMutableMap()
        fields["tag"] = JsonPrimitive(tags.getValue(sourceTag))
        raw["detour"]?.let { fields["detour"] = JsonPrimitive(tags.getValue(it.jsonPrimitive.content)) }
        raw["outbounds"]?.let { members ->
            fields["outbounds"] = JsonArray(members.jsonArray.map { JsonPrimitive(tags.getValue(it.jsonPrimitive.content)) })
            (raw["default"] as? JsonPrimitive)?.contentOrNull?.let { fields["default"] = JsonPrimitive(tags.getValue(it)) }
        }
        // Proxy hostnames resolve using bootstrap DNS, never recursively through this exit.
        if (type != "selector") {
            fields["domain_resolver"] = JsonPrimitive(BOOTSTRAP_DNS_TAG)
            if ("connect_timeout" !in raw) fields["connect_timeout"] = JsonPrimitive("30s")
        }
        return JsonObject(fields)
    }

    private fun classify(
        type: String,
        raw: JsonObject,
        detour: Capabilities?,
        members: List<Capabilities>,
    ): Capabilities {
        val direct = when (type) {
            "direct" -> ExternalExitProfiles.binding(raw) == null && (detour?.canDialDirect ?: true)
            "selector" -> members.any { it.canDialDirect }
            else -> false // A direct underlay does not remove the proxy protocol above it.
        }
        val tcpOnly = (raw["network"] as? JsonPrimitive)?.contentOrNull == "tcp" ||
            when (type) {
                "http" -> true
                "socks" -> (raw["version"] as? JsonPrimitive)?.contentOrNull in setOf("4", "4a")
                "selector" -> members.any { it.tcpOnly }
                "direct" -> detour?.tcpOnly == true
                else -> false
            }
        return Capabilities(direct, tcpOnly)
    }
}
