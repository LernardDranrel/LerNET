package app.lernet.engine.site

import app.lernet.routing.policy.PolicyDestinationAddress

/** A packet destination is distinct from the domain observed on that connection.
 * A bare IPv6 literal never implies a port, even when its last group is decimal. */
data class RequestEndpoint(val host: String, val port: Int) {
    val display: String get() = format(host, port)

    /** Parsing a journal must stay cheap. Validate and normalise a destination only on explicit use. */
    fun tcpTarget(): Pair<String, Int>? {
        if (port !in 1..65535) return null
        return (PolicyDestinationAddress.normalize(host) ?: return null) to port
    }

    companion object {
        fun format(host: String, port: Int): String {
            val value = host.trim().removeSurrounding("[", "]").ifBlank { "—" }
            if (port !in 1..65535) return value
            return if (':' in value) "[$value]:$port" else "$value:$port"
        }

        fun fromCore(raw: String): RequestEndpoint {
            val text = raw.trim()
            fun withoutPort() = RequestEndpoint(text.removeSurrounding("[", "]").ifBlank { "—" }, 0)
            val split = text.lastIndexOf(':')
            if (split <= 0 || split == text.lastIndex) return withoutPort()
            val name = text.substring(0, split)
            val host = parseHost(name) ?: return withoutPort()
            val token = text.substring(split + 1)
            if (token.any { it !in '0'..'9' }) return withoutPort()
            return RequestEndpoint(host, token.toIntOrNull()?.takeIf { it in 1..65535 } ?: 0)
        }

        private fun parseHost(name: String): String? {
            val bracketed = name.startsWith('[') && name.endsWith(']')
            if ((':' in name) != bracketed) return null
            return name.removeSurrounding("[", "]").takeUnless { host -> host.isBlank() || host.any { it == '[' || it == ']' } }
        }
    }
}
