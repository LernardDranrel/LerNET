package app.lernet.routing

import java.net.Inet6Address
import java.net.InetAddress

/** Parse bare addresses without resolving names. Keep the written family for matching and CIDR masks. */
class IpLiteral private constructor(private val octets: ByteArray) {
    val bits: Int get() = octets.size * 8

    /** Dual-stack sockets can report IPv4 peers as mapped IPv6. Only the routing or dialling caller unwraps them. */
    fun routingAddress(): IpLiteral {
        val mapped = octets.size == 16 && word(10) == 0xffff && (0 until 10).all { octets[it] == 0.toByte() }
        return if (mapped) IpLiteral(octets.copyOfRange(12, 16)) else this
    }

    /** The same prefix check is used for policy simulation and the device route table. */
    fun sharesPrefix(other: IpLiteral, width: Int): Boolean {
        if (bits != other.bits || width !in 0..bits) return false
        val whole = width / 8
        for (index in 0 until whole) if (octets[index] != other.octets[index]) return false
        val tail = width % 8
        if (tail == 0) return true
        val mask = 255 shl (8 - tail)
        return (unsigned(whole) and mask) == (other.unsigned(whole) and mask)
    }

    /** Match the prefix grammar accepted by the bundled core. */
    fun prefixLength(value: String): Int? = if (value.length > 1 && value.startsWith('0')) null else savedPrefixLength(value)

    internal fun savedPrefixLength(value: String): Int? {
        if (value.length !in 1..3 || value.any { it !in '0'..'9' }) return null
        return value.toInt().takeIf { it <= bits }
    }

    internal fun asAddress(): InetAddress = if (octets.size == 16) {
        // InetAddress.getByAddress can silently replace a mapped address with its four-byte peer.
        Inet6Address.getByAddress(null, octets, -1)
    } else {
        InetAddress.getByAddress(octets)
    }

    internal fun bytes(): ByteArray = octets.copyOf()

    internal fun network(prefix: Int): ByteArray = ByteArray(octets.size) { i ->
        val kept = (prefix - 8 * i).coerceIn(0, 8)
        (unsigned(i) and (255 shl (8 - kept))).toByte()
    }

    private fun unsigned(index: Int) = octets[index].toInt() and 255
    private fun word(index: Int) = (unsigned(index) shl 8) or unsigned(index + 1)

    companion object {
        fun parse(text: String): IpLiteral? {
            if (text.length !in 2..45) return null
            return if (':' in text) ipv6(text) else ipv4(text)
        }

        /** Older saved servers and masks used padded decimal octets. Never treat those as octal. */
        internal fun savedAddress(text: String): IpLiteral? = if (':' in text) parse(text) else ipv4(text, padded = true)

        private fun ipv4(text: String, padded: Boolean = false): IpLiteral? {
            if (text.length !in 7..15) return null
            val parts = text.split('.')
            if (parts.size != 4) return null
            val bytes = ByteArray(4)
            for ((index, part) in parts.withIndex()) {
                bytes[index] = octet(part, padded) ?: return null
            }
            return IpLiteral(bytes)
        }

        private fun octet(part: String, padded: Boolean): Byte? {
            if (part.length !in 1..3 || part.any { it !in '0'..'9' }) return null
            if (!padded && part.length > 1 && part[0] == '0') return null
            return part.toInt().takeIf { it <= 255 }?.toByte()
        }

        private fun ipv6(text: String): IpLiteral? {
            if (text.any { it !in "0123456789abcdefABCDEF:." }) return null
            val value = expandTail(text) ?: return null
            val groups = expandedWords(value) ?: return null
            return IpLiteral(
                ByteArray(16) { i ->
                    val word = groups[i / 2]
                    (if (i % 2 == 0) word ushr 8 else word).toByte()
                }
            )
        }

        private fun expandTail(text: String): String? {
            if ('.' !in text) return text
            val dotPart = text.lastIndexOf(':') + 1
            val tail = ipv4(text.substring(dotPart)) ?: return null
            return text.take(dotPart) + tail.word(0).toString(16) + ":" + tail.word(2).toString(16)
        }

        private fun expandedWords(text: String): List<Int>? {
            val compression = text.indexOf("::")
            when {
                compression == -1 -> return words(text)?.takeIf { it.size == 8 }
                compression != text.lastIndexOf("::") -> return null
            }
            return compressedWords(text.take(compression), text.drop(compression + 2))
        }

        private fun compressedWords(before: String, after: String): List<Int>? {
            val left = words(before) ?: return null
            val right = words(after) ?: return null
            val missing = 8 - left.size - right.size
            return if (missing > 0) left + List(missing) { 0 } + right else null
        }

        private fun words(part: String): List<Int>? {
            if (part.isEmpty()) return emptyList()
            return part.split(':').map { token ->
                if (token.length !in 1..4) return null
                token.toInt(16)
            }
        }
    }
}
