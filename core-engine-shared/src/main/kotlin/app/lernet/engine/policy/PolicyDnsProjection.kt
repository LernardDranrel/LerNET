package app.lernet.engine.policy

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal data class PolicyDnsCondition(val condition: JsonObject, val inexact: Boolean)

/** IP, application identity and the eventual socket are unknown at lookup. Never route on DNS's own UDP/53. */
internal object PolicyDnsProjection {
    private val addressFields = setOf("ip_cidr", "ip_is_private", "rule_set")
    val packetFields = setOf("port", "port_range", "network", "protocol", "source_port", "source_port_range")
    private val unknownFields = addressFields + packetFields + setOf("package_name", "process_name", "process_path")

    /**
     * A protected route must catch every possible matching lookup. In an ordinary rule, a
     * port-only rejection must not disable name resolution for the whole device. Retain the
     * independently testable arms of an OR. Unknown under inversion stays unknown.
     */
    fun forRoute(condition: JsonObject, protected: Boolean): PolicyDnsCondition? {
        return project(if (protected) condition else withoutPacketTests(condition) ?: return null)
    }

    private fun withoutPacketTests(condition: JsonObject): JsonObject? {
        if (condition.keys.any { it in packetFields }) return null
        val rules = condition["rules"] as? JsonArray ?: return condition
        val parts = rules.mapNotNull { withoutPacketTests(it.jsonObject) }

        return when {
            parts == rules -> condition
            parts.isEmpty() || condition["invert"] == JsonPrimitive(true) -> null
            condition["mode"] == JsonPrimitive("and") && parts.size != rules.size -> null
            parts.size == 1 -> parts.single()
            else -> JsonObject(condition + ("rules" to JsonArray(parts)))
        }
    }

    fun project(condition: JsonObject): PolicyDnsCondition {
        if (condition["type"]?.jsonPrimitive?.contentOrNull == "logical") return logical(condition)
        val inexact = condition.keys.any { it in unknownFields }
        if (inexact && condition["invert"]?.jsonPrimitive?.contentOrNull == "true") {
            return PolicyDnsCondition(JsonObject(emptyMap()), true)
        }
        val dropped = if (condition.keys.any { it in addressFields }) {
            unknownFields + setOf("domain", "domain_suffix", "domain_keyword", "domain_regex")
        } else {
            unknownFields
        }
        return PolicyDnsCondition(JsonObject(condition.filterKeys { it !in dropped }), inexact)
    }

    private fun logical(condition: JsonObject): PolicyDnsCondition {
        val parts = (condition["rules"] as? JsonArray).orEmpty().map { project(it as JsonObject) }
        if (parts.none { it.inexact }) return PolicyDnsCondition(condition, false)
        val mode = condition["mode"]?.jsonPrimitive?.contentOrNull ?: "and"
        val inverted = condition["invert"]?.jsonPrimitive?.contentOrNull == "true"
        if (inverted || mode == "or" && parts.any { it.condition.isEmpty() }) {
            return PolicyDnsCondition(JsonObject(emptyMap()), true)
        }
        val known = parts.map { it.condition }.filter { it.isNotEmpty() }
        val projected = when (known.size) {
            0 -> JsonObject(emptyMap())
            1 -> known.single()
            else -> buildJsonObject {
                put("type", "logical")
                put("mode", mode)
                put("rules", JsonArray(known))
            }
        }
        return PolicyDnsCondition(projected, true)
    }
}
