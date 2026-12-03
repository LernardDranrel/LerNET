package app.lernet.ui.routes

import java.net.Inet6Address
import java.net.InetAddress
import java.util.Locale

/** Geography is supplied by the trace. The destination of a successful TCP probe is not a trace hop. */
data class RouteMapHop(val number: Int, val ip: String?, val country: String?, val millis: Int?, val tcpOnly: Boolean = false) {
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
    if (kotlin.math.abs(delta) <= .5f) return listOf(first to second)
    val edge = if (delta > 0) 0f else 1f
    val wrap = if (delta > 0) -1f else 1f
    val ratio = (edge - first.x) / (delta + wrap)
    val y = if (ratio.isFinite()) first.y + ratio * (second.y - first.y) else first.y
    return listOf(first to MapPosition(edge, y), MapPosition(1f - edge, y) to second)
}

private fun isPublicTraceAddress(ip: String): Boolean {
    if (':' in ip) {
        if (ip.any { it !in "0123456789abcdefABCDEF:." }) return false
        val addr = runCatching { InetAddress.getByName(ip) }.getOrNull() as? Inet6Address ?: return false
        val b = addr.address
        return (b[0].toInt() and 0xE0) == 0x20 &&
            !(b[0] == 0x20.toByte() && b[1] == 1.toByte() && b[2] == 0x0d.toByte() && b[3] == 0xb8.toByte())
    }
    val octets = ip.split('.').map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return false }
    if (octets.size != 4) return false
    val (a, b, c) = octets
    return !(a in setOf(0, 10, 127) || a >= 224 || a == 100 && b in 64..127 ||
        a == 169 && b == 254 || a == 172 && b in 16..31 || a == 192 && (b == 168 || b == 0 && c in setOf(0, 2)) ||
        a == 198 && (b in 18..19 || b == 51 && c == 100) || a == 203 && b == 0 && c == 113)
}
