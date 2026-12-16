package app.lernet.engine.policy

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

enum class DirectFamilyAvailability { AVAILABLE, LIMITED, UNAVAILABLE, UNKNOWN }

/** Local routing evidence. AVAILABLE never promises successful Internet access. */
data class ExpertDirectNetworkFacts(
    val ipv4: DirectFamilyAvailability,
    val ipv6: DirectFamilyAvailability,
    val source: String,
    val interfaceName: String?,
    val networkEpoch: Long,
    val observedAtMs: Long,
    val sourceIpv4: Boolean? = null,
    val sourceIpv6: Boolean? = null,
)

fun directNetworkFacts(body: JsonObject, observedAtMs: Long): ExpertDirectNetworkFacts? {
    val row = body["direct_families"] as? JsonObject ?: return null
    val epoch = (body["network_epoch"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
        ?.takeIf { it >= 0 } ?: return null
    return fromFamilyReport(row, epoch, observedAtMs)
}

private fun JsonObject.text(name: String): String? = (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.availability(key: String) = when (text(key)) {
    "available" -> DirectFamilyAvailability.AVAILABLE
    "limited" -> DirectFamilyAvailability.LIMITED
    "unavailable" -> DirectFamilyAvailability.UNAVAILABLE
    else -> DirectFamilyAvailability.UNKNOWN
}

private fun JsonObject.sourceAddress(key: String, status: DirectFamilyAvailability): Boolean? {
    val value = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    return when (status) {
        DirectFamilyAvailability.UNAVAILABLE -> value?.takeUnless { it }
        DirectFamilyAvailability.AVAILABLE -> value?.takeIf { it }
        else -> value
    }
}

private fun fromFamilyReport(row: JsonObject, epoch: Long, observedAtMs: Long): ExpertDirectNetworkFacts {
    val source = row.text("source")?.takeIf { it == "windows_routes" || it == "platform_underlay_addresses" } ?: "unknown"
    val addresses = (row["source_addresses"] as? JsonObject)?.takeIf { source == "platform_underlay_addresses" }
    val ipv4 = row.availability("ipv4")
    val ipv6 = row.availability("ipv6")
    val name = row.text("interface")?.takeIf { it.isNotBlank() && it.length <= 256 && it.none(Char::isISOControl) }
    return ExpertDirectNetworkFacts(
        ipv4, ipv6, source, name, epoch, observedAtMs,
        addresses?.sourceAddress("ipv4", ipv4), addresses?.sourceAddress("ipv6", ipv6),
    )
}
