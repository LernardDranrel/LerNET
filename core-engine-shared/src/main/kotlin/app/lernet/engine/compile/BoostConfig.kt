package app.lernet.engine.compile

import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.policy.ExternalExitProfiles
import app.lernet.engine.boost.BoostAutoExit
import app.lernet.engine.boost.BoostAutoPlan
import app.lernet.engine.boost.BoostCandidate
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.boost.BoostRequest
import app.lernet.engine.boost.BoostServiceRoute
import app.lernet.engine.boost.boostFingerprint
import app.lernet.engine.policy.HandshakeKey
import app.lernet.routing.RouteAction
import java.io.File
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal class BoostConfig private constructor(
    val plan: BoostPlan?,
    val outbounds: List<JsonObject>,
    val note: String?,
) {
    private val pinned = plan?.routes.orEmpty().flatMap { route ->
        route.service.domains.map { it to route.selector }
    }.sortedByDescending { (domain, _) -> domain.length }
        .map { (domain, selector) ->
            buildJsonObject { put("domain_suffix", buildJsonArray { add(JsonPrimitive(domain)) }) } to selector
        }
    private val automatic = plan?.automatic?.exits.orEmpty()
    private val selections = pinned + automatic.map { exit ->
        buildJsonObject {
            put("rule_set", buildJsonArray { add(JsonPrimitive(exit.ruleSet)) })
            put("port", 443)
            put("network", "tcp")
        } to exit.outboundTag
    }
    val ruleSets = automatic.map { exit ->
        buildJsonObject {
            put("tag", exit.ruleSet)
            put("type", "local")
            put("format", "source")
            put("path", exit.file)
        }
    }

    fun route(userRules: List<JsonObject>, proxyTag: String, finalAction: RouteAction): List<JsonObject> {
        if (selections.isEmpty()) return userRules
        return buildList {
            for (rule in userRules) {
                if (rule["outbound"]?.jsonPrimitive?.content == proxyTag) {
                    addAll(selections.map { (test, exit) -> scoped(test, exit, JsonObject(rule - "outbound")) })
                }
                add(rule)
            }
            if (finalAction == RouteAction.PROXY) {
                addAll(selections.map { (test, exit) -> scoped(test, exit, JsonObject(emptyMap())) })
            }
        }
    }

    private fun scoped(test: JsonObject, exit: String, match: JsonObject): JsonObject {
        val body = if (match.isEmpty()) test else buildJsonObject {
            put("type", "logical")
            put("mode", "and")
            put("rules", buildJsonArray { add(match); add(test) })
        }
        return JsonObject(body + ("outbound" to JsonPrimitive(exit)))
    }

    companion object {
        private val eligibleTypes = setOf("vless", "vmess", "trojan", "shadowsocks", "hysteria2", "tuic", "anytls", "socks", "http")

        fun build(request: BoostRequest?, primary: NormalizedOutbound, defaults: EngineDefaults): BoostConfig {
            if (request?.settings?.enabled != true) return inactive()
            request.settings.validationError()?.let { return inactive(it) }
            if (candidate(primary) == null) return inactive("Основному конфигу нужен самостоятельный прокси-выход.")
            val prefix = "boost-${UUID.randomUUID()}"
            val primaryCandidate = measurement(request, request.primaryId, primary, "$prefix-primary")
            val backups = request.members.filter { it.profileId != request.primaryId }
                .distinctBy { it.profileId }.mapNotNull { member ->
                    val candidate = candidate(member.outbound) ?: return@mapNotNull null
                    member to candidate
                }
            if (backups.isEmpty()) return inactive("В папке нет второго подходящего прокси-выхода.")
            val tags = mutableListOf(primaryCandidate)
            val outbounds = backups.mapIndexed { index, (member, options) ->
                val tag = "$prefix-exit-${index + 1}"
                tags += measurement(request, member.profileId, member.outbound, tag)
                val stamped = TlsHandshake.apply(JsonObject(options + ("tag" to JsonPrimitive(tag))), defaults)
                XhttpMode.normalize(stamped, defaults.xmuxChannels).outbound
            }
            val blocked = "$prefix-block"
            val routes = request.settings.services.mapIndexed { index, service -> BoostServiceRoute(service, "$prefix-service-$index") }
            val directory = request.automaticRuleDirectory?.takeIf(String::isNotBlank)?.takeIf { request.settings.discoversDomains }
            val auto = directory?.let {
                BoostAutoPlan(primary.tag, tags.drop(1).mapIndexed { index, candidate ->
                    val name = "$prefix-auto-$index"
                    BoostAutoExit(candidate.tag, name, File(directory, "$name.json").absolutePath.replace('\\', '/'))
                })
            }
            if (routes.isEmpty() && auto == null) return inactive("Недоступен каталог автоматических маршрутов.")
            val primarySelector = selector(primaryCandidate.tag, listOf(primary.tag), primary.tag)
            val selectors = routes.map { route ->
                selector(route.selector, tags.map { it.tag } + blocked, primaryCandidate.tag)
            }
            // The pinned lx core retains block as a selector leaf. Route rules still use reject.
            val block = buildJsonObject { put("type", "block"); put("tag", blocked) }
            val notEligible = (request.members.map { it.profileId }.distinct() - tags.map { it.profileId }.toSet()).size
            val discovery = if (auto != null) " · автоопределение доменов" else ""
            val note = "Boost: ${routes.size} заданных сервисов, ${tags.size} выходов$discovery" +
                if (notEligible > 0) " · неподходящих выходов $notEligible" else ""
            return BoostConfig(BoostPlan(request.folderId, routes, tags, blocked, request.settings.preferSameCountry, auto),
                outbounds + listOf(block, primarySelector) + selectors, note)
        }

        private fun selector(tag: String, candidates: List<String>, default: String) = buildJsonObject {
            put("type", "selector")
            put("tag", tag)
            put("outbounds", buildJsonArray { candidates.forEach { add(JsonPrimitive(it)) } })
            put("default", default)
            put("interrupt_exist_connections", false)
        }

        private fun candidate(member: NormalizedOutbound): JsonObject? {
            if (member.type.lowercase() !in eligibleTypes) return null
            val options = runCatching { Json.parseToJsonElement(member.singBoxJson) as JsonObject }.getOrNull() ?: return null
            if ((options["type"] as? JsonPrimitive)?.content != member.type.lowercase() || options["detour"] != null ||
                ExternalExitProfiles.INTERFACE_FIELD in options || HandshakeKey.fromOutboundJson(member.singBoxJson) == null) return null
            return options
        }

        private fun measurement(request: BoostRequest, id: String, member: NormalizedOutbound, tag: String): BoostCandidate =
            BoostCandidate(id, tag, request.countries[id], boostFingerprint(member.singBoxJson), HandshakeKey.fromOutboundJson(member.singBoxJson))

        private fun inactive(reason: String? = null) = BoostConfig(null, emptyList(), reason?.let { "Boost приостановлен. $it" })
    }
}
