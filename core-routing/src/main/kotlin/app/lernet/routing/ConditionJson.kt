package app.lernet.routing

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Turns saved blocks into one sing-box rule object. Called from compile, not per packet.
 * Country codes become `rule_set` tags (`geoip-ru`). `invert` stays on its own sub-rule
 * so it does not flip sibling conditions.
 */
object ConditionJson {
    fun andAll(parts: List<JsonObject>): JsonObject = when {
        parts.isEmpty() -> buildJsonObject { }
        parts.size == 1 -> parts[0]
        else -> andParts(parts)
    }

    fun of(conditions: RuleConditions): JsonObject {
        val parts = conditions.blocks.mapNotNull { blockJson(it) }
        return when {
            parts.isEmpty() -> buildJsonObject { }
            parts.size == 1 -> parts[0]
            conditions.join == MatchJoin.OR -> logical("or", parts)
            else -> andParts(parts)
        }
    }

    private fun blockJson(block: ConditionBlock): JsonObject? {
        val values = block.values.map { it.trim() }.filter { it.isNotEmpty() }
        if (values.isEmpty() && block.kind != ConditionKind.CONNECTION_NETWORK) return null
        val body = when (block.kind) {
            ConditionKind.DOMAIN -> domainJson(values.map { DomainPatterns.canonical(it) ?: it })
            ConditionKind.GEOIP, ConditionKind.PRIVATE -> geoJson(values)
            ConditionKind.CIDR -> signedField(values.map(::prefixToken), "ip_cidr")
            ConditionKind.APP -> signedField(values, "package_name")
            ConditionKind.PROCESS -> processJson(values, block.processFiles)
            ConditionKind.NETWORK -> signedField(values, "network")
            ConditionKind.PORT -> portJson(values)
            ConditionKind.CONNECTION_NETWORK -> buildJsonObject {
                // Invalid imported blocks are rejected by validation. Never reduce one to an unconditional rule.
                put(ConnectionNetworkSelector.FIELD, block.connection?.runtimeJson() ?: buildJsonObject { })
            }
        }
        return body.takeIf { it.isNotEmpty() }
    }

    private fun prefixToken(value: String): String =
        AddressPrefix.parse(value)?.let { PatternSign.signed(it.token, PatternSign.negated(value)) } ?: value

    private fun processJson(values: List<String>, allowPaths: Boolean): JsonObject {
        if (!allowPaths) return signedField(values, "process_name")
        // In one block both kinds are alternatives. Two fields on a native rule would require both.
        val (paths, names) = values.partition { RoutePatterns.processPath(PatternSign.body(it)) }
        return joinOr(
            buildList {
                if (names.isNotEmpty()) add(signedField(names, "process_name"))
                if (paths.isNotEmpty()) add(signedField(paths, "process_path"))
            }
        )
    }

    private fun portJson(values: List<String>): JsonObject {
        // Reference reports can inspect an invalid draft before validation. Keep an invalid
        // condition visible there. Both executable compilers reject it before publication.
        if (values.any { DestinationPorts.parse(it) == null }) return buildJsonObject { put("port_range", stringArray(values)) }
        fun ports(tokens: List<String>) = buildJsonObject {
            val parsed = tokens.map { requireNotNull(DestinationPorts.parse(it)) }
            val single = parsed.filter { it.single }
            val ranges = parsed.filterNot { it.single }
            if (single.isNotEmpty()) put("port", JsonArray(single.map { JsonPrimitive(it.first) }))
            if (ranges.isNotEmpty()) put("port_range", stringArray(ranges.map { it.token }))
        }
        return joinOr(
            buildList {
                val positive = values.filterNot(PatternSign::negated)
                if (positive.isNotEmpty()) add(ports(positive))
                values.filter(PatternSign::negated).forEach { add(withInvert(ports(listOf(it)))) }
            }
        )
    }

    private fun domainJson(patterns: List<String>): JsonObject {
        val positive = patterns.filterNot(PatternSign::negated)
        val negative = patterns.filter(PatternSign::negated).map(PatternSign::body)
        val parts = buildList {
            positiveRule(positive)?.let(::add)
            negative.forEach { token -> negativeDomain(token)?.let(::add) }
        }
        return joinOr(parts)
    }

    private fun positiveRule(patterns: List<String>): JsonObject? {
        if (patterns.isEmpty()) return null
        val (exact, suffixes) = DomainPatterns.split(patterns)
        val parts = buildList {
            if (exact.isNotEmpty()) add(buildJsonObject { put("domain", stringArray(exact)) })
            if (suffixes.isNotEmpty()) add(buildJsonObject { put("domain_suffix", stringArray(suffixes)) })
        }
        return joinOr(parts).takeIf { it.isNotEmpty() }
    }

    private fun negativeDomain(pattern: String): JsonObject? {
        val (exact, suffixes) = DomainPatterns.split(listOf(pattern))
        val body = when {
            exact.isNotEmpty() -> buildJsonObject { put("domain", stringArray(exact)) }
            suffixes.isNotEmpty() -> buildJsonObject { put("domain_suffix", stringArray(suffixes)) }
            else -> return null
        }
        return withInvert(body)
    }

    private fun geoJson(values: List<String>): JsonObject {
        val countries = mutableListOf<String>()
        val parts = mutableListOf<JsonObject>()
        var privatePlain = false
        var privateNegated = false
        values.forEach { token ->
            val body = PatternSign.body(token)
            val negated = PatternSign.negated(token)
            when {
                body.equals("private", ignoreCase = true) && negated -> privateNegated = true
                body.equals("private", ignoreCase = true) -> privatePlain = true
                negated -> parts += countryRule(body, negated = true)
                body.isNotEmpty() -> countries += body
            }
        }
        if (countries.isNotEmpty()) parts += countryGroup(countries)
        if (privatePlain) parts += buildJsonObject { put("ip_is_private", true) }
        if (privateNegated) parts += withInvert(buildJsonObject { put("ip_is_private", true) })
        return joinOr(parts)
    }

    private fun countryGroup(codes: List<String>): JsonObject = buildJsonObject {
        put("rule_set", stringArray(codes.map(GeoRuleSets::tag)))
    }

    private fun countryRule(code: String, negated: Boolean): JsonObject {
        val body = buildJsonObject { put("rule_set", JsonPrimitive(GeoRuleSets.tag(code))) }
        return if (negated) withInvert(body) else body
    }

    private fun signedField(values: List<String>, key: String): JsonObject {
        val positive = values.filterNot(PatternSign::negated).map(PatternSign::body).filter { it.isNotEmpty() }
        val negative = values.filter(PatternSign::negated).map(PatternSign::body).filter { it.isNotEmpty() }
        val parts = buildList {
            if (positive.isNotEmpty()) add(buildJsonObject { put(key, stringArray(positive)) })
            negative.forEach { body ->
                add(withInvert(buildJsonObject { put(key, stringArray(listOf(body))) }))
            }
        }
        return joinOr(parts)
    }

    private fun withInvert(body: JsonObject): JsonObject =
        JsonObject(body.toMap() + buildJsonObject { put("invert", true) }.toMap())

    private fun joinOr(parts: List<JsonObject>): JsonObject = when (parts.size) {
        0 -> buildJsonObject { }
        1 -> parts[0]
        else -> logical("or", parts)
    }

    private fun andParts(parts: List<JsonObject>): JsonObject {
        val keys = parts.flatMap { it.keys }
        val collision = keys.size != keys.toSet().size
        val nested = parts.any { it["type"] != null || it["invert"] != null }
        // sing-box ORs destination fields inside one default rule. Distinct blocks must
        // retain AND, e.g. a domain AND an IP range, not silently become domain OR range.
        val destinationFields = setOf("domain", "domain_suffix", "domain_keyword", "domain_regex", "ip_cidr", "ip_is_private")
        val addressGroups = parts.count { part -> part.keys.any { it in destinationFields } }
        val addressCollision = addressGroups > 1 || (addressGroups > 0 && parts.any { "rule_set" in it })
        // A port list and a range in one default rule are OR. Distinct AND blocks must stay distinct.
        val portsCollide = parts.count { "port" in it || "port_range" in it } > 1
        if (collision || nested || addressCollision || portsCollide) return logical("and", parts.flatMap(::andOperands))
        return buildJsonObject {
            parts.forEach { part -> part.forEach { (key, value) -> put(key, value) } }
        }
    }

    /** Consecutive ANDs share one level. Keep inversions, alternatives and unrecognised shapes intact. */
    private fun andOperands(part: JsonObject): List<JsonElement> {
        val children = part["rules"] as? JsonArray ?: return listOf(part)
        val plain = part.keys == logicalKeys && part["type"] == JsonPrimitive("logical") && part["mode"] == JsonPrimitive("and")
        return if (plain && children.isNotEmpty() && children.all { it is JsonObject }) children else listOf(part)
    }

    private val logicalKeys = setOf("type", "mode", "rules")

    private fun logical(mode: String, rules: List<JsonElement>): JsonObject = buildJsonObject {
        put("type", "logical")
        put("mode", mode)
        put("rules", JsonArray(rules))
    }

    private fun stringArray(values: List<String>): JsonArray =
        JsonArray(values.map { JsonPrimitive(it) })
}
