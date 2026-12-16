package app.lernet.engine.site

import app.lernet.config.model.BoostService
import app.lernet.routing.policy.PolicyDestinationAddress
import java.net.URI

/** An address entered in the instrument, stripped of URL paths and credentials before use. */
@ConsistentCopyVisibility
data class SiteAddress private constructor(val host: String) {
    val isDomainName: Boolean get() = ':' !in host && host.any(Char::isLetter)
    val httpsUrl: String? get() = BoostService.observedDomain(host)?.let { "https://$it/" }

    companion object {
        fun parse(value: String): SiteAddress? {
            val text = value.trim()
            if (text.isEmpty() || text.length > 1024) return null
            if (text.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
            // Brackets delimit an IPv6 literal. Never repair a malformed name into a network request.
            val bare = if (text.startsWith('[') && text.endsWith(']') && ':' in text) text.drop(1).dropLast(1) else text
            val host = PolicyDestinationAddress.normalize(bare) ?: fromUrl(text) ?: return null
            return SiteAddress(host.removeSuffix("."))
        }

        private fun fromUrl(value: String): String? {
            val uri = runCatching { URI(if ("://" in value) value else "https://$value") }.getOrNull() ?: return null
            val defaultPort = when {
                uri.scheme.equals("https", true) -> "443"
                uri.scheme.equals("http", true) -> "80"
                else -> return null
            }
            return normalizedHost(uri.rawAuthority ?: return null, defaultPort)
        }

        private fun normalizedHost(authority: String, defaultPort: String): String? {
            if (authority.any { it == '@' || it == '%' }) return null
            val addressEnd = if (authority.startsWith("[")) {
                val closing = authority.indexOf(']')
                if (closing < 0) return null
                closing + 1
            } else {
                authority.indexOf(':').takeIf { it >= 0 } ?: authority.length
            }
            if (authority.substring(addressEnd) !in setOf("", ":$defaultPort")) return null
            return PolicyDestinationAddress.normalize(authority.substring(0, addressEnd).removeSurrounding("[", "]"))
        }
    }
}
