package app.lernet.routing

import app.lernet.routing.policy.PolicyFlowMatcher
import app.lernet.routing.policy.PolicyMatchResult
import app.lernet.routing.policy.PolicySimulationInput

data class ExclusionExample(val subject: String, val through: String)

/** Simulate this block only. Never infer a final route, look up an address or claim an observed connection. */
fun ConditionBlock.exclusionExample(): ExclusionExample? {
    if (values.size !in 2..64 || values.any { it.length > 512 }) return null
    val current = RuleConditions(blocks = listOf(this))
    val corrected = current.withAllExclusions(0)
    if (corrected == null || RouteCompiler.validateConditions("example", current).isNotEmpty()) return null
    val before = ConditionJson.of(current)
    val after = ConditionJson.of(corrected)
    val (subject, packet) = candidates().firstOrNull { (_, packet) ->
        PolicyFlowMatcher.match(before, packet).result == PolicyMatchResult.MATCH &&
            PolicyFlowMatcher.match(after, packet).result == PolicyMatchResult.NO_MATCH
    } ?: return null
    return matchingAlternative(packet)?.let { ExclusionExample(subject, it) }
}

private fun ConditionBlock.matchingAlternative(packet: PolicySimulationInput): String? {
    val through = values.indices.firstOrNull { index ->
        val part = copy(values = listOf(values[index]))
        PolicyFlowMatcher.match(ConditionJson.of(RuleConditions(blocks = listOf(part))), packet).result == PolicyMatchResult.MATCH
    } ?: return null
    val value = displayValues()[through]
    return if (PatternSign.negated(value)) "Кроме " + PatternSign.body(value) else value
}

private fun ConditionBlock.candidates(): Sequence<Pair<String, PolicySimulationInput>> {
    val excluded = values.asSequence().filter(PatternSign::negated).take(4)
    return when (kind) {
        ConditionKind.PORT -> excluded.mapNotNull(DestinationPorts::parse).flatMap {
            sequenceOf(it.first, it.last, it.first - 1, it.last + 1)
        }.filter { it in 1..65535 }.distinct().map { "Порт $it" to PolicySimulationInput(destinationPort = it) }
        ConditionKind.NETWORK -> (excluded.map(PatternSign::body) + TransportNetwork.values).distinct()
            .map { "Транспорт ${it.uppercase()}" to PolicySimulationInput(network = it) }
        else -> excluded.mapNotNull { excludedSample(kind, it) }
    }
}

private fun excludedSample(kind: ConditionKind, token: String): Pair<String, PolicySimulationInput>? {
    val body = PatternSign.body(token)
    return when (kind) {
        ConditionKind.CIDR -> AddressPrefix.parse(token)?.let {
            "Адрес ${it.network}" to PolicySimulationInput(destinationIp = it.network)
        }
        ConditionKind.DOMAIN -> DomainPatterns.canonical(token)?.let {
            val host = PatternSign.body(it).removePrefix("*.")
            "Домен $host" to PolicySimulationInput(domain = host)
        }
        ConditionKind.PROCESS -> "Процесс $body" to PolicySimulationInput().withWindowsProcess(body)
        ConditionKind.APP -> "Пакет $body" to PolicySimulationInput(packageName = body)
        ConditionKind.GEOIP -> "Код страны ${body.uppercase()}" to PolicySimulationInput(geoCountry = body)
        ConditionKind.PRIVATE, ConditionKind.CONNECTION_NETWORK, ConditionKind.PORT, ConditionKind.NETWORK -> null
    }
}
