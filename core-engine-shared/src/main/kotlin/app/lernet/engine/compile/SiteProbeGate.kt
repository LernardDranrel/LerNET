package app.lernet.engine.compile

import app.lernet.routing.ConditionJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** Projects the ordered ordinary route onto the decision to refuse a diagnostic connection. */
internal object SiteProbeGate {
    fun rejectRule(orderedRules: List<JsonObject>, finalViaVpn: Boolean): JsonObject? {
        val terminals = summarize(orderedRules)
        if (finalViaVpn && terminals.all { it.reject == never }) return null
        val tree = range(terminals, 0, terminals.size)
        val deny = if (finalViaVpn) tree.reject else join("or", tree.reject, tree.fallThrough)
        val scope = SiteProbeAccounts.inboundCondition
        val body = when (deny) {
            is Decision.Fixed -> if (deny.reject) scope else return null
            is Decision.Conditional -> ConditionJson.andAll(listOf(scope, deny.rule))
        }
        return JsonObject(body + ("action" to JsonPrimitive("reject")))
    }

    private fun summarize(rules: List<JsonObject>): List<Branch> = buildList {
        val domainChoices = LinkedHashMap<String, Boolean>()
        fun flushDomains() {
            if (domainChoices.isEmpty()) return
            fun domains(values: Collection<String>) =
                JsonObject(mapOf("domain" to JsonArray(values.map(::JsonPrimitive))))
            val denied = domainChoices.filterValues { it }.keys
            add(
                Branch(
                    if (denied.isEmpty()) never else Decision.Conditional(domains(denied)),
                    Decision.Conditional(complement(domains(domainChoices.keys))),
                )
            )
            domainChoices.clear()
        }
        for (rule in rules) {
            val outbound = (rule["outbound"] as? JsonPrimitive)?.content
            val action = rule["action"]
            val sendsToVpn = !outbound.isNullOrBlank() && outbound != "direct" && (action == null || action == JsonPrimitive("route"))
            val condition = JsonObject(rule - actionFields)
            val domains = exactDomains(condition)
            if (domains == null) {
                flushDomains()
                add(terminal(condition, sendsToVpn))
            } else {
                // Within this consecutive run, the first rule for each exact domain decides.
                domains.forEach { domainChoices.putIfAbsent(it, !sendsToVpn) }
            }
        }
        flushDomains()
    }

    private fun exactDomains(condition: JsonObject): List<String>? {
        if (condition.keys != domainField) return null
        val items = (condition["domain"] as? JsonArray)?.takeIf { it.isNotEmpty() } ?: return null
        return items.map {
            val domain = it as? JsonPrimitive
            if (domain == null || !domain.isString || domain.content.any(Char::isUpperCase)) return null
            domain.content
        }
    }

    private fun terminal(condition: JsonObject, sendsToVpn: Boolean): Branch {
        val match = if (condition.isEmpty()) always else Decision.Conditional(condition)
        val skip = if (condition.isEmpty()) never else Decision.Conditional(complement(condition))
        return Branch(if (sendsToVpn) never else match, skip)
    }

    // The right segment can contribute only if every earlier rule fell through. Splitting
    // into segments bounds the JSON depth even for thousands of alternating rule actions.
    private fun range(branches: List<Branch>, from: Int, until: Int): Branch {
        if (from == until) return Branch(never, always)
        if (from + 1 == until) return branches[from]
        val mid = (from + until) / 2
        val earlier = range(branches, from, mid)
        if (earlier.fallThrough == never) return earlier
        val later = range(branches, mid, until)
        return Branch(
            join("or", earlier.reject, join("and", earlier.fallThrough, later.reject)),
            join("and", earlier.fallThrough, later.fallThrough),
        )
    }

    private fun join(mode: String, left: Decision, right: Decision): Decision {
        val absorbing = mode == "or"
        if (left is Decision.Fixed) return if (left.reject == absorbing) left else right
        if (right is Decision.Fixed) return if (right.reject == absorbing) right else left
        return Decision.Conditional(
            JsonObject(
                mapOf(
                    "type" to logical, "mode" to JsonPrimitive(mode),
                    "rules" to JsonArray(listOf((left as Decision.Conditional).rule, (right as Decision.Conditional).rule))
                )
            )
        )
    }

    private fun complement(condition: JsonObject): JsonObject {
        val inverted = (condition["invert"] as? JsonPrimitive)?.booleanOrNull == true
        return JsonObject(if (inverted) condition - "invert" else condition + ("invert" to JsonPrimitive(true)))
    }

    private sealed interface Decision {
        data class Fixed(val reject: Boolean) : Decision
        data class Conditional(val rule: JsonObject) : Decision
    }

    private data class Branch(val reject: Decision, val fallThrough: Decision)
    private val always = Decision.Fixed(true)
    private val never = Decision.Fixed(false)
    private val domainField = setOf("domain")
    private val actionFields = setOf("action", "outbound")
    private val logical = JsonPrimitive("logical")
}
