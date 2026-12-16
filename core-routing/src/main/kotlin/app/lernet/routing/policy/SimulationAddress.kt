package app.lernet.routing.policy

import app.lernet.routing.IpLiteral

/** A typed, local input. A pasted URL contributes just its host and port. */
object SimulationAddress {
    fun literal(value: String?): Boolean {
        val token = value?.trim().orEmpty()
        return token.isEmpty() || IpLiteral.parse(token) != null
    }

    fun domain(value: String?): Boolean {
        val token = value?.trim().orEmpty()
        return token.isEmpty() || PolicyDestinationAddress.hostname(token) != null
    }

    fun port(value: String): Boolean = value.isBlank() ||
        value.length <= 5 &&
        value.all { it in '0'..'9' } &&
        value.toIntOrNull()?.let { it in 1..65535 } == true

    private val url = Regex("""(?i)^(https?)://([^/?#]+)(?:[/?#].*)?$""")

    private fun invalidAuthority(address: String): Boolean {
        val bareV6 = !address.startsWith('[') && address.count { it == ':' } > 1
        return bareV6 || '=' in address || '@' in address
    }

    fun pasted(value: String): PolicySimulationInput? {
        if (value.length > RouteTestSeries.MAX_CHARS || value.any(Char::isISOControl)) return null
        val raw = value.trim().takeIf(String::isNotEmpty) ?: return null
        val web = url.matchEntire(raw)
        val address = web?.groupValues?.get(2) ?: raw
        if (web != null && invalidAuthority(address)) return null
        val implicit = when (web?.groupValues?.get(1)?.lowercase()) {
            "http" -> 80
            "https" -> 443
            else -> null
        }
        val parsed = RouteTestSeries.parse(address, PolicySimulationInput(destinationPort = implicit))
        return parsed.rows.singleOrNull()?.input?.takeIf { it.domain != null || it.destinationIp != null }
    }
}
