package app.lernet.routing

/** An inclusive destination port range. Null is reserved for an invalid or unfinished draft. */
@ConsistentCopyVisibility
data class DestinationPorts private constructor(val first: Int, val last: Int) {
    val single: Boolean get() = first == last
    val token: String get() = if (single) "$first" else "$first:$last"
    val display: String get() = if (single) "$first" else "$first–$last"

    companion object {
        private fun number(value: String): Int? = value.takeIf { it.length in 1..5 && it.all { c -> c in '0'..'9' } }
            ?.toIntOrNull()?.takeIf { it in 1..65_535 }

        fun from(first: String, last: String): DestinationPorts? {
            val low = number(first) ?: return null
            val high = number(last) ?: return null
            return if (low <= high) DestinationPorts(low, high) else null
        }

        fun parse(value: String): DestinationPorts? {
            val body = PatternSign.body(value)
            return from(body.substringBefore(':'), body.substringAfter(':'))
        }
    }
}

/** These are sing-box network values. They are independent of Wi-Fi, Ethernet and SIM conditions. */
object TransportNetwork {
    val values = listOf("tcp", "udp", "icmp")
    fun valid(value: String): Boolean = PatternSign.body(value) in values

    fun selected(patterns: List<String>, raw: String, exclude: Boolean) = patterns.any {
        PatternSign.body(it) == raw && PatternSign.negated(it) == exclude
    }

    /** Tapping the other sign replaces it. An imported contradictory pair can be repaired one sign at a time. */
    fun toggle(patterns: List<String>, raw: String, exclude: Boolean): List<String> {
        require(raw in values)
        val remove = selected(patterns, raw, exclude)
        val rest = patterns.filterNot {
            PatternSign.body(it) == raw && (!remove || PatternSign.negated(it) == exclude)
        }
        return if (remove) rest else rest + PatternSign.signed(raw, exclude)
    }

    /** Inside one block, a matching exclusion is sufficient even with other positive values. */
    fun accepted(patterns: List<String>): List<String> {
        if (!patterns.all(::valid)) return emptyList()
        return values.filter { value ->
            patterns.any { (value == PatternSign.body(it)) != PatternSign.negated(it) }
        }
    }
}

/** Numeric, local-only CIDR parsing shared by the two rule editors. It cannot resolve a name. */
@ConsistentCopyVisibility
data class AddressPrefix private constructor(val address: String, val prefix: Int, val bits: Int, val network: String) {
    val token: String get() = "$network/$prefix"
    val wholeHost: Boolean get() = prefix == bits

    companion object {
        /** Existing saved lists may contain padded decimal digits. New input must be unambiguous. */
        fun parse(raw: String): AddressPrefix? = read(raw, saved = true)
        fun forInput(raw: String): AddressPrefix? = read(raw, saved = false)

        private fun read(raw: String, saved: Boolean): AddressPrefix? {
            val value = PatternSign.body(raw)
            val host = value.substringBefore('/')
            val parsed = (if (saved) IpLiteral.savedAddress(host) else IpLiteral.parse(host)) ?: return null
            val bits = parsed.bits
            val width = value.substringAfter('/', bits.toString())
            val prefix = (if (saved) parsed.savedPrefixLength(width) else parsed.prefixLength(width)) ?: return null
            val bytes = parsed.network(prefix)
            val net = if (bits == 128) compact(bytes) else bytes.joinToString(".") { (it.toInt() and 255).toString() }
            return AddressPrefix(host, prefix, bits, net)
        }

        private fun compact(ip: ByteArray): String {
            val parts = (0 until 8).map { ((ip[2 * it].toInt() and 255) shl 8) or (ip[2 * it + 1].toInt() and 255) }
            var start = -1
            var count = 1
            var i = 0
            while (i < parts.size) {
                if (parts[i] != 0) {
                    i++
                    continue
                }
                val from = i
                while (i < parts.size && parts[i] == 0) i++
                if (i - from > count) {
                    start = from
                    count = i - from
                }
            }
            if (start < 0) return parts.joinToString(":") { it.toString(16) }
            return parts.take(start).joinToString(":") { it.toString(16) } + "::" +
                parts.drop(start + count).joinToString(":") { it.toString(16) }
        }
    }
}
