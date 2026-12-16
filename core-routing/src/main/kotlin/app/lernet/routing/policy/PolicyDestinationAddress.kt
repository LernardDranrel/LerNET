package app.lernet.routing.policy

import app.lernet.routing.IpLiteral
import java.net.IDN

/** Accept a host, not a URL, host:port pair, scoped interface address or socket authority. */
object PolicyDestinationAddress {
    fun normalize(value: String): String? {
        val literal = IpLiteral.savedAddress(value)
        return if (literal == null) hostname(value) else literal.routingAddress().asAddress().hostAddress
    }

    internal fun hostname(value: String): String? {
        if (value.isBlank() || value.any { it.isWhitespace() || it.isISOControl() || it in ":/@[]%\\?#" }) return null
        val ascii = runCatching { IDN.toASCII(value, IDN.USE_STD3_ASCII_RULES).lowercase() }.getOrNull() ?: return null
        val host = ascii.removeSuffix(".")
        // Reject malformed numeric addresses even when IDN converted digit forms or separators.
        val numeric = host.all { it in '0'..'9' || it == '.' }
        return ascii.takeIf { !numeric && host.length in 1..253 && host.split('.').all(::validLabel) }
    }

    private fun validLabel(label: String): Boolean = label.length in 1..63 &&
        label.first() != '-' &&
        label.last() != '-' &&
        label.all { it.isLetterOrDigit() || it == '-' }
}
