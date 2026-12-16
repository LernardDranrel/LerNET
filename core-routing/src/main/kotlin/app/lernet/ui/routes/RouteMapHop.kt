package app.lernet.ui.routes

import app.lernet.routing.IpLiteral
import java.util.Locale
import kotlin.math.abs

/** Geography is supplied by the trace. The destination of a successful TCP probe is not a trace hop. */
data class RouteMapHop(
    val number: Int,
    val ip: String?,
    val country: String?,
    val millis: Int?,
    val tcpOnly: Boolean = false,
    val measurements: List<TraceMeasurements> = emptyList(),
) {
    val region: MapRegion? = country?.uppercase(Locale.ROOT)?.let(MapRegions.all::get)
        ?.takeIf { !tcpOnly && ip != null && isPublicTraceAddress(ip) && it.longitude != null && it.latitude != null }
    val position: MapPosition? get() = region?.let {
        MapPosition((requireNotNull(it.longitude) + 180f) / 360f, (90f - requireNotNull(it.latitude)) / 180f)
    }

    fun description(): String = when {
        tcpOnly -> "Сервер ответил по TCP"
        ip == null -> "Без ответа"
        !isPublicTraceAddress(ip) -> "Локальный или служебный адрес"
        region == null -> "Страна неизвестна"
        else -> CountryNames.label(region.code).nameRu
    }
}

data class MapPosition(val x: Float, val y: Float)

/** Split a line across the date line at both edges of an equirectangular map. */
fun mapSegments(first: MapPosition, second: MapPosition): List<Pair<MapPosition, MapPosition>> {
    val delta = second.x - first.x
    if (abs(delta) <= .5f) return listOf(first to second)
    val edge = if (delta > 0) 0f else 1f
    val wrap = if (delta > 0) -1f else 1f
    val ratio = (edge - first.x) / (delta + wrap)
    val y = if (ratio.isFinite()) first.y + ratio * (second.y - first.y) else first.y
    return listOf(first to MapPosition(edge, y), MapPosition(1f - edge, y) to second)
}

/** A local, special-use or malformed hop never gets a map pin or leaves for registry enrichment. */
fun isPublicTraceAddress(ip: String): Boolean = publicTraceAddressBytes(ip) != null

/** Parse once for the offline country and network indexes. Names and scope identifiers are never resolved. */
fun publicTraceAddressBytes(ip: String): ByteArray? {
    val address = IpLiteral.parse(ip) ?: return null
    val bytes = address.bytes()
    if (address.bits == 128) return publicV6(bytes)
    fun octet(i: Int) = bytes[i].toInt() and 255
    return bytes.takeUnless { specialV4(octet(0), octet(1), octet(2)) }
}

private fun specialV4(a: Int, b: Int, c: Int): Boolean = when (a) {
    0, 10, 127 -> true
    100 -> b in 64..127
    169 -> b == 254
    172 -> b in 16..31
    192 -> special192(b, c)
    198 -> b in 18..19 || (b == 51 && c == 100)
    203 -> b == 0 && c == 113
    else -> a >= 224
}

private fun special192(b: Int, c: Int): Boolean = when (b) {
    0 -> c == 0 || c == 2
    88 -> c == 99
    else -> b == 168
}

private fun publicV6(bytes: ByteArray): ByteArray? {
    fun word(offset: Int) = ((bytes[offset].toInt() and 255) shl 8) or (bytes[offset + 1].toInt() and 255)
    val head = word(0)
    val second = word(2)
    // Keep IETF protocol assignments, transition tunnels and both documentation ranges out of public-hop lookups.
    val special = when (head) {
        0x2001 -> second < 0x0200 || second == 0x0db8
        0x2002 -> true
        0x3fff -> second < 0x1000
        else -> head !in 0x2000..0x3fff
    }
    return bytes.takeUnless { special }
}
