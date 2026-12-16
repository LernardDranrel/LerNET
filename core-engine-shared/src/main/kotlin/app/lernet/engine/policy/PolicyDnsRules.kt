package app.lernet.engine.policy

import app.lernet.engine.policy.PolicyConfigAssembler.DNS_ACTION_FIELDS
import app.lernet.engine.policy.PolicyExits.Resolution
import app.lernet.routing.ConditionJson
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.ProgramRule
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Project program rules in their original order, then prepend Android's unknown-owner restrictions. */
internal class PolicyDnsRules(
    private val servers: PolicyDnsServers,
    private val notes: MutableSet<String>,
    private val safeUnknownDns: Boolean,
) {
    private val projected = mutableListOf<JsonObject>()
    private val unknown = mutableListOf<JsonObject>()

    fun append(rule: ProgramRule, resolution: Resolution) {
        val rules = dnsRulesFor(rule, resolution)
        projected += rules
        if (safeUnknownDns && (rule.protected || rule.target.target == PolicyTarget.Block)) {
            rules.mapTo(unknown, ::withUnknownOwner)
        }
    }

    private fun withUnknownOwner(projected: JsonObject): JsonObject {
        val condition = JsonObject(projected.filterKeys { it !in DNS_ACTION_FIELDS })
        return buildJsonObject {
            put("type", "logical")
            put("mode", "and")
            put("rules", JsonArray(listOf(unknownPackageCondition(), condition).filter { it.isNotEmpty() }))
            projected.filterKeys { it in DNS_ACTION_FIELDS }.forEach { (key, value) -> put(key, value) }
        }
    }

    fun finish(): List<JsonObject> {
        val dnsRules = if (safeUnknownDns) {
            notes += "DNS без известного владельца проходит только через защищённые выходы; остальные такие запросы блокируются."
            val reject = JsonObject(unknownPackageCondition() + ("action" to JsonPrimitive("reject")))
            unknown + listOf(reject) + projected
        } else {
            projected
        }
        if (dnsRules.any { containsField(it, setOf("ip_version", "query_type")) } &&
            dnsRules.any { containsField(it, setOf("strategy")) }
        ) {
            throw AssemblyProblem(
                "DNS: старый параметр strategy нельзя сочетать с query_type или ip_version. " +
                    "Убери strategy из настроек DNS конфига."
            )
        }
        return dnsRules
    }

    private fun dnsRulesFor(rule: ProgramRule, resolution: Resolution): List<JsonObject> {
        explainPacketLimits(rule, resolution)
        val projection = PolicyDnsProjection.forRoute(rule.condition, rule.protected) ?: return emptyList()
        if (projection.inexact && !rule.protected && rule.target.target != PolicyTarget.Block) return emptyList()
        if (projection.inexact) explainProjection(rule, resolution)
        if (resolution.rejects(rule.protected)) {
            return listOf(JsonObject(projection.condition + mapOf("action" to JsonPrimitive("reject"))))
        }
        val binding = servers.bind(resolution, rule.protected)
        return binding.rules.map { inner ->
            val actionKeys = DNS_ACTION_FIELDS
            val condition = JsonObject(inner.filterKeys { it !in actionKeys })
            val combined = ConditionJson.andAll(listOf(projection.condition, condition).filter { it.isNotEmpty() })
            JsonObject(
                combined + inner.filterKeys { it in actionKeys } + buildMap {
                    if (rule.protected && inner["action"]?.jsonPrimitive?.content in setOf("route", "evaluate", "route-options")) {
                        put("disable_cache", JsonPrimitive(true))
                    }
                }
            )
        } + buildJsonObject {
            projection.condition.forEach { (key, value) -> put(key, value) }
            put("action", "route")
            put("server", binding.final)
            binding.strategy?.let { put("strategy", it) }
            if (rule.protected) put("disable_cache", true)
        }
    }

    private fun explainPacketLimits(rule: ProgramRule, resolution: Resolution) {
        // The DNS question has no knowledge of the future connection's port or transport.
        if (containsField(rule.condition, PolicyDnsProjection.packetFields)) {
            notes += when {
                !rule.protected ->
                    "Порт и транспорт известны только при соединении. Для DNS учитываются лишь условия, которые " +
                        "можно проверить заранее."
                resolution.tag == null ->
                    "Порт и транспорт до ответа DNS неизвестны. Защищённый запрет может заблокировать DNS и для других соединений."
                else ->
                    "Порт и транспорт до ответа DNS неизвестны. Для таких имён DNS пойдёт через защищённый выход, в том числе " +
                        "для других соединений."
            }
        }
    }

    private fun explainProjection(rule: ProgramRule, resolution: Resolution) {
        if (containsField(rule.condition, setOf("ip_cidr", "ip_is_private", "rule_set"))) {
            notes += if (resolution.tag == null) {
                "До ответа DNS IP и страна неизвестны. Запрет применяется к DNS шире " +
                    "и может мешать разрешению имён других программ."
            } else {
                "Защита по IP/стране: DNS отправляется через защищённый выход до получения адреса. " +
                    "Это может затронуть больше запросов."
            }
        }
        if (ownerPredicate(rule.condition)) {
            notes += if (resolution.tag == null) {
                "DNS приложения может отправлять системная служба, и точный владелец неизвестен. " +
                    "Запрет блокирует такие DNS шире; другие программы тоже могут потерять разрешение имён."
            } else {
                "DNS приложения может отправлять системная служба. Защищённый выход применяется к DNS шире, " +
                    "чтобы запрос имени не ушёл напрямую из-за подмены владельца."
            }
        }
    }

    private fun unknownPackageCondition(): JsonObject = buildJsonObject {
        put("package_name_regex", JsonArray(listOf(JsonPrimitive(".+"))))
        put("invert", true)
    }
}
