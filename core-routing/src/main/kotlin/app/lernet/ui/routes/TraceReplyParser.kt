package app.lernet.ui.routes

import java.net.InetAddress
import kotlin.math.roundToInt

data class TraceReply(val hop: Int, val address: String?, val millis: Int?)

object TraceReplyParser {
    private val hopLine = Regex("^\\s*(\\d{1,3})\\s+(.+)$")
    private val ipToken = Regex("(?<![0-9a-zA-Z_.:-])([0-9a-fA-F:.]+(?:%\\d+)?)(?![0-9a-zA-Z_.:-])")
    private val delay = Regex("(?:<\\s*)?(\\d+(?:[.,]\\d+)?)\\s*(?:ms|мс)", RegexOption.IGNORE_CASE)

    fun parse(line: String): TraceReply? {
        val matched = hopLine.find(line) ?: return null
        val number = matched.groupValues[1].toIntOrNull()?.takeIf { it in 1..255 } ?: return null
        val reply = matched.groupValues[2]
        val addresses = ipToken.findAll(reply).filter { literalAddress(it.value) != null }.take(2).toList()
        val first = addresses.firstOrNull() ?: return TraceReply(number, null, null).takeIf { '*' in reply }
        val before = reply.substring(0, first.range.first)
        val after = reply.substring(first.range.last + 1, addresses.getOrNull(1)?.range?.first ?: reply.length)
        val latency = (delay.find(before) ?: delay.find(after))?.groupValues?.get(1)
            ?.replace(',', '.')?.toDoubleOrNull()?.takeIf(Double::isFinite)?.roundToInt()
        return TraceReply(number, first.value, latency)
    }

    fun read(text: String): List<TraceReply> = text.lineSequence().mapNotNull(::parse).distinctBy(TraceReply::hop).sortedBy(TraceReply::hop).toList()

    /** A literal check that never resolves a host name. */
    fun literalAddress(candidate: String): InetAddress? {
        val value = candidate.substringBefore('%')
        val ipv4 = value.split('.')
        val ipv6 = value.count { it == ':' } >= 2 && value.all { it in "0123456789abcdefABCDEF:." }
        if (!ipv6 && (ipv4.size != 4 || ipv4.any { octet -> octet.isEmpty() || octet.any { it !in '0'..'9' } ||
                octet.toIntOrNull() !in 0..255 })) return null
        return runCatching { InetAddress.getByName(value) }.getOrNull()
    }
}
