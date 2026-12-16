package app.lernet.routing.policy

import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.DomainPatterns
import app.lernet.routing.GeoRuleSets
import app.lernet.routing.IpLiteral
import app.lernet.routing.RoutePatterns
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** Supplied metadata only. Null means unknown; no DNS, process discovery or GeoIP request occurs here. */
data class PolicySimulationInput(
    val domain: String? = null,
    val destinationIp: String? = null,
    val sourceIp: String? = null,
    val processName: String? = null,
    val packageName: String? = null,
    val network: String? = null,
    val protocol: String? = null,
    val destinationPort: Int? = null,
    val sourcePort: Int? = null,
    val geoCountry: String? = null,
    val ruleSetMatches: Map<String, Boolean> = emptyMap(),
    val connection: ConnectionNetworkFacts = ConnectionNetworkFacts(),
    val connectionObserved: Boolean = true,
    val processPath: String? = null,
) {
    /** process_name uses the last component, process_path the whole observed, case-sensitive string. */
    fun withWindowsProcess(text: String?): PolicySimulationInput {
        val value = text?.takeIf(String::isNotBlank)
        val path = value?.takeIf(RoutePatterns::processPath)
        return copy(processName = path?.substringAfterLast('\\') ?: value, processPath = path)
    }
}

enum class PolicyMatchResult { MATCH, NO_MATCH, UNKNOWN }
enum class PolicyPreviewConfidence { MATCHED, INCOMPLETE, NO_MATCH, INVALID }
data class PolicyConditionMatch(val result: PolicyMatchResult, val missingFacts: Set<String> = emptySet())
data class PolicyPreviewCandidate(val ruleIndex: Int, val rule: ProgramRule, val match: PolicyConditionMatch)

/** Result of one primitive comparison, before combining fields, applying inversion and walking the next rule. */
data class PolicyFieldCheck(val field: String, val result: PolicyMatchResult)
data class PolicyRuleCheck(
    val ruleIndex: Int,
    val nodeIds: List<String>,
    val result: PolicyMatchResult,
    val fields: List<PolicyFieldCheck>,
    val omittedFields: Int,
)
data class PolicyDecisionTrace(
    val checked: Int,
    val total: Int,
    val rules: List<PolicyRuleCheck>,
    val inactive: Set<String>,
) {
    val omitted: Int get() = checked - rules.size
}

data class PolicyRoutePreview(
    val confidence: PolicyPreviewConfidence,
    val selected: PolicyPreviewCandidate? = null,
    val candidates: List<PolicyPreviewCandidate> = emptyList(),
    val missingFacts: Set<String> = emptySet(),
    val errors: List<String> = emptyList(),
    val trace: PolicyDecisionTrace? = null,
    /** If present, the trace and target describe what the board would do without this earlier VPN rule. */
    val beforeBoard: VpnEntryDecision? = null,
) {
    val nodeIds: List<String> get() = selected?.rule?.nodeIds.orEmpty()
    val scopes: List<PolicyScope> get() = selected?.rule?.scopes.orEmpty()
    val target: PolicyExit? get() = selected?.rule?.target
    val protected: Boolean? get() = selected?.rule?.protected
    val redirect: DestinationRedirect? get() = selected?.rule?.redirect
}

/** Conservative preview of a compiled program, never a claim that a packet traversed a real tunnel. */
object PolicyFlowMatcher {
    fun preview(program: PolicyProgram, input: PolicySimulationInput): PolicyRoutePreview {
        if (!program.isValid) return PolicyRoutePreview(PolicyPreviewConfidence.INVALID, errors = program.errors.map { it.message })
        val candidates = mutableListOf<PolicyPreviewCandidate>()
        val missing = linkedSetOf<String>()
        val checks = mutableListOf<PolicyRuleCheck>()
        fun trace(count: Int) = PolicyDecisionTrace(count, program.rules.size, checks, program.inactiveNodeIds)
        var ambiguous = false
        program.rules.forEachIndexed { index, rule ->
            val fields = mutableListOf<PolicyFieldCheck>()
            var omittedFields = 0
            val evaluated = evaluate(rule.condition, input, 0) { field, status ->
                if (fields.size < MAX_FIELDS) fields += PolicyFieldCheck(field, status) else omittedFields++
            }
            // Reserve the last slot for the actual deciding rule even if it is far down the list.
            if (checks.size < MAX_STEPS - 1 || evaluated.result == PolicyMatchResult.MATCH || index == program.rules.lastIndex) {
                checks += PolicyRuleCheck(index, rule.nodeIds, evaluated.result, fields, omittedFields)
            }
            if (evaluated.result != PolicyMatchResult.NO_MATCH) {
                val candidate = PolicyPreviewCandidate(index, rule, evaluated)
                if (candidates.size < MAX_CANDIDATES) candidates += candidate
                missing += evaluated.missingFacts
                if (evaluated.result == PolicyMatchResult.UNKNOWN) ambiguous = true
                if (evaluated.result == PolicyMatchResult.MATCH) {
                    return PolicyRoutePreview(
                        if (ambiguous) PolicyPreviewConfidence.INCOMPLETE else PolicyPreviewConfidence.MATCHED,
                        if (ambiguous) null else candidate,
                        candidates,
                        missing,
                        trace = trace(index + 1),
                    )
                }
            }
        }
        return PolicyRoutePreview(
            if (ambiguous) PolicyPreviewConfidence.INCOMPLETE else PolicyPreviewConfidence.NO_MATCH,
            candidates = candidates,
            missingFacts = missing,
            trace = trace(program.rules.size),
        )
    }

    fun match(condition: JsonObject, input: PolicySimulationInput): PolicyConditionMatch = evaluate(condition, input, 0)

    private fun evaluate(
        condition: JsonObject,
        input: PolicySimulationInput,
        depth: Int,
        evidence: ((String, PolicyMatchResult) -> Unit)? = null
    ): PolicyConditionMatch {
        if (depth > MAX_DEPTH) return unknown("Глубина условия превышает предел предпросмотра")
        val type = condition["type"]
        val result = when {
            type == null || type.primitiveContent() == "default" -> defaultRule(condition) { key, value ->
                field(key, value, input).also { evidence?.invoke(key, it.result) }
            }
            type.primitiveContent() == "logical" -> logicalRule(condition, input, depth, evidence)
            else -> unknown("Тип условия")
        }
        val invert = (condition["invert"] as? JsonPrimitive)?.booleanOrNull
        if (condition["invert"] != null && invert == null) return unknown("Некорректная инверсия")
        return if (invert == true) {
            result.copy(
                result = when (result.result) {
                    PolicyMatchResult.MATCH -> PolicyMatchResult.NO_MATCH
                    PolicyMatchResult.NO_MATCH -> PolicyMatchResult.MATCH
                    PolicyMatchResult.UNKNOWN -> PolicyMatchResult.UNKNOWN
                }
            )
        } else {
            result
        }
    }

    private fun logicalRule(
        condition: JsonObject,
        input: PolicySimulationInput,
        depth: Int,
        evidence: ((String, PolicyMatchResult) -> Unit)?,
    ): PolicyConditionMatch {
        val rules = condition["rules"] as? JsonArray ?: return unknown("Некорректное логическое условие")
        val children = rules.map {
            (it as? JsonObject)?.let { rule -> evaluate(rule, input, depth + 1, evidence) } ?: unknown("Формат условия")
        }
        return when (condition["mode"]?.primitiveContent()) {
            "and" -> and(children)
            "or" -> or(children)
            else -> unknown("Логический оператор")
        }
    }

    private fun defaultRule(
        condition: JsonObject,
        compare: (String, JsonElement) -> PolicyConditionMatch,
    ): PolicyConditionMatch {
        val fields = condition.filterNot { (key, value) -> key in META_FIELDS || (value is JsonArray && value.isEmpty()) }
        // Native rule sets can merge their address fields into the address OR group.
        // An empty array contributes no criterion, even beside a rule set.
        val opaque = "rule_set" in fields && fields.keys.any { it in ADDRESS_FIELDS }
        val groups = mutableListOf<PolicyConditionMatch>()
        for (keys in OR_GROUPS) {
            if (opaque && keys === ADDRESS_FIELDS) continue
            val matches = fields.filterKeys { it in keys }.map { (key, value) -> compare(key, value) }
            if (matches.isNotEmpty()) groups += or(matches)
        }
        fields.forEach { (key, value) ->
            if (key !in GROUPED_FIELDS && !(opaque && key == "rule_set")) groups += compare(key, value)
        }
        if (opaque) groups += unknown("Содержимое rule-set и его объединение с адресным условием")
        return and(groups)
    }

    private fun field(key: String, value: JsonElement, input: PolicySimulationInput): PolicyConditionMatch {
        if (key == ConnectionNetworkSelector.FIELD) return networkMatch(value, input)
        val values = strings(value) ?: return unknown("Формат поля $key")
        return when (key) {
            "domain", "domain_suffix", "domain_keyword" -> domainMatch(key, values, input.domain)
            // Native RE2 and JVM regex differ. Never execute arbitrary saved regex in the preview.
            "domain_regex", "process_path_regex", "package_name_regex" -> unknown("Регулярное выражение $key проверяет только ядро")
            "ip_cidr" -> addressMatch(input.destinationIp, values, "IP назначения")
            "source_ip_cidr" -> addressMatch(input.sourceIp, values, "IP источника")
            "ip_is_private" -> privateMatch(input.destinationIp, value, "IP назначения")
            "source_ip_is_private" -> privateMatch(input.sourceIp, value, "IP источника")
            in DESTINATION_PORT_FIELDS -> portMatch(input.destinationPort, values, "Порт назначения", key == "port_range")
            in SOURCE_PORT_FIELDS -> portMatch(input.sourcePort, values, "Порт источника", key == "source_port_range")
            "rule_set" -> or(values.map { tag -> ruleSetMatch(tag, input) })
            else -> metadata(key, values, input)
        }
    }

    private fun networkMatch(value: JsonElement, input: PolicySimulationInput): PolicyConditionMatch {
        if (!input.connectionObserved) return unknown("Сеть подключения")
        val selector = (value as? JsonObject)?.let(ConnectionNetworkSelector::fromRuntime)
            ?: return unknown("Некорректное условие сети подключения")
        return booleanMatch(selector.matches(input.connection))
    }

    private fun domainMatch(key: String, values: List<String>, host: String?): PolicyConditionMatch =
        known(host, "Домен") { domain ->
            val normalized = normalizeDomain(domain)
            when (key) {
                "domain" -> normalized in values
                "domain_suffix" -> values.any { suffix ->
                    if (suffix.startsWith('.')) {
                        normalized.endsWith(suffix)
                    } else {
                        normalized == suffix || normalized.endsWith(".$suffix")
                    }
                }
                else -> values.any { normalized.contains(it) }
            }
        }

    private fun metadata(key: String, values: List<String>, input: PolicySimulationInput): PolicyConditionMatch =
        when (key) {
            "process_name" -> known(
                input.processName ?: input.processPath?.substringAfterLast('\\'),
                "Имя процесса"
            ) { it in values }
            "process_path" -> known(input.processPath, "Полный путь программы") { it in values }
            "package_name" -> known(input.packageName, "Пакет приложения Android") { app -> app in values }
            "network" -> known(input.network, "TCP/UDP/ICMP") { network -> network in values }
            "protocol" -> known(input.protocol, "Протокол после распознавания ядром") { it in values }
            else -> unknown("Поле $key не задано в модели предпросмотра")
        }

    private fun ruleSetMatch(tag: String, input: PolicySimulationInput): PolicyConditionMatch {
        input.ruleSetMatches[tag]?.let { return booleanMatch(it) }
        val country = input.geoCountry ?: return unknown("Результат rule-set $tag или страна назначения")
        val taggedCountry = tag.removePrefix("geoip-")
        return when {
            !validCountryCode(country) ->
                unknown("Для страны назначения укажите двухбуквенный код ISO, например RU или DE.")
            !tag.startsWith("geoip-") || !validCountryCode(taggedCountry) || taggedCountry != taggedCountry.lowercase(Locale.ROOT) ->
                unknown("Содержимое rule-set $tag")
            else -> booleanMatch(tag == GeoRuleSets.tag(country))
        }
    }

    private fun validCountryCode(value: String): Boolean = value.length == 2 &&
        value.all { it in 'a'..'z' || it in 'A'..'Z' } &&
        value.lowercase(Locale.ROOT) in COUNTRY_CODES

    private fun addressMatch(value: String?, cidrs: List<String>, label: String): PolicyConditionMatch {
        val address = value?.let(IpLiteral::parse) ?: return unknown(label)
        return or(
            cidrs.map { cidr ->
                val network = IpLiteral.parse(cidr.substringBefore('/')) ?: return@map unknown("Некорректный CIDR")
                val width = if ('/' in cidr) {
                    network.prefixLength(cidr.substringAfter('/')) ?: return@map unknown("Некорректный CIDR")
                } else {
                    network.bits
                }
                booleanMatch(address.sharesPrefix(network, width))
            }
        )
    }

    private fun privateMatch(value: String?, expected: JsonElement, label: String): PolicyConditionMatch {
        val flag = (expected as? JsonPrimitive)?.booleanOrNull ?: return unknown("Формат ip_is_private")
        if (!flag) return unknown("ip_is_private=false не задаёт отрицание; используйте invert у отдельного условия")
        val address = value?.let(IpLiteral::parse)?.routingAddress() ?: return unknown(label)
        return booleanMatch(nonPublic(address))
    }

    /** Mirrors sing/common/network.IsPublicAddr, including multicast and unspecified addresses. */
    private fun nonPublic(address: IpLiteral): Boolean {
        val ip = address.asAddress()
        if (ip.isLoopbackAddress || ip.isAnyLocalAddress || ip.isLinkLocalAddress || ip.isMulticastAddress) return true
        // Site-local IPv4 is RFC 1918. The corresponding Java IPv6 check covers fec0, not unique-local fc00.
        return if (address.bits == 32) ip.isSiteLocalAddress else (ip.address[0].toInt() and 0xfe) == 0xfc
    }

    private fun portMatch(port: Int?, values: List<String>, label: String, ranges: Boolean): PolicyConditionMatch {
        if (port == null || port !in 0..65535) return unknown(label)
        return or(
            values.map { token ->
                if (!ranges) {
                    portNumber(token)?.let { booleanMatch(port == it) } ?: unknown("Формат порта")
                } else {
                    val bounds = token.split(':')
                    val lowText = bounds.getOrNull(0).orEmpty()
                    val highText = bounds.getOrNull(1).orEmpty()
                    val low = if (lowText.isEmpty()) 0 else portNumber(lowText) ?: return@map unknown("Формат диапазона портов")
                    val high = if (highText.isEmpty()) 65535 else portNumber(highText) ?: return@map unknown("Формат диапазона портов")
                    if (bounds.size != 2 || high < low) {
                        unknown("Формат диапазона портов")
                    } else {
                        booleanMatch(port in low..high)
                    }
                }
            }
        )
    }

    private fun portNumber(value: String): Int? =
        value.takeIf { it.all { digit -> digit in '0'..'9' } }?.toIntOrNull()?.takeIf { it <= 65535 }

    private fun known(value: String?, label: String, predicate: (String) -> Boolean): PolicyConditionMatch =
        if (value == null) unknown(label) else booleanMatch(predicate(value))

    private fun and(matches: List<PolicyConditionMatch>): PolicyConditionMatch = combine(matches, all = true)
    private fun or(matches: List<PolicyConditionMatch>): PolicyConditionMatch = combine(matches, all = false)
    private fun combine(matches: List<PolicyConditionMatch>, all: Boolean): PolicyConditionMatch {
        val decisive = if (all) PolicyMatchResult.NO_MATCH else PolicyMatchResult.MATCH
        if (matches.any { it.result == decisive }) return PolicyConditionMatch(decisive)
        val missing = matches.filter { it.result == PolicyMatchResult.UNKNOWN }.flatMap { it.missingFacts }.toSet()
        if (missing.isNotEmpty()) return PolicyConditionMatch(PolicyMatchResult.UNKNOWN, missing)
        return booleanMatch(all)
    }

    private fun unknown(fact: String) = PolicyConditionMatch(PolicyMatchResult.UNKNOWN, setOf(fact))
    private fun booleanMatch(value: Boolean) = PolicyConditionMatch(if (value) PolicyMatchResult.MATCH else PolicyMatchResult.NO_MATCH)
    private fun normalizeDomain(value: String): String =
        DomainPatterns.canonical(value) ?: value.lowercase().removeSuffix(".")
    private fun strings(value: JsonElement): List<String>? {
        return when (value) {
            is JsonPrimitive -> value.contentOrNull?.let(::listOf)
            is JsonArray -> value.map { it.primitiveContent() ?: return null }
            is JsonObject -> null
        }
    }
    private fun JsonElement.primitiveContent(): String? = (this as? JsonPrimitive)?.contentOrNull

    private const val MAX_DEPTH = 64
    private const val MAX_CANDIDATES = 100
    private const val MAX_STEPS = 48
    private const val MAX_FIELDS = 16
    private val COUNTRY_CODES = Locale.getISOCountries().map { it.lowercase(Locale.ROOT) }.toSet() + GeoRuleSets.bundled
    private val ADDRESS_FIELDS = setOf(
        "domain", "domain_suffix", "domain_keyword", "domain_regex", "ip_cidr", "ip_is_private", "geoip", "geosite",
    )
    private val DESTINATION_PORT_FIELDS = setOf("port", "port_range")
    private val SOURCE_ADDRESS_FIELDS = setOf("source_geoip", "source_ip_cidr", "source_ip_is_private")
    private val SOURCE_PORT_FIELDS = setOf("source_port", "source_port_range")
    private val OR_GROUPS = listOf(ADDRESS_FIELDS, DESTINATION_PORT_FIELDS, SOURCE_ADDRESS_FIELDS, SOURCE_PORT_FIELDS)
    private val GROUPED_FIELDS = OR_GROUPS.flatten().toSet()
    private val META_FIELDS = setOf("type", "invert")
}
