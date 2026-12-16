package app.lernet.ui.routes

import app.lernet.routing.IpLiteral
import java.net.InetAddress
import kotlin.math.roundToInt

data class TraceReply(val hop: Int, val address: String?, val millis: Int?)

/** Only numeric readings survive import. A null sample is a standalone asterisk in the captured line. */
data class TraceMeasurements(val ip: String?, val timesMs: List<String?>) {
    val firstTime: String? get() = timesMs.firstOrNull { it != null }
}

object TraceReplyParser {
    const val MAX_CAPTURE = 131_072
    enum class Problem { TOO_LARGE, MORE_THAN_ONE, EMPTY }
    data class Document(
        val rows: List<TraceReply>,
        val problem: Problem? = null,
        val measurements: Map<Int, List<TraceMeasurements>> = emptyMap(),
    )

    private data class Line(val reply: TraceReply, val groups: List<TraceMeasurements>)

    // Keep malformed numeric runs bounded and never interpret footnotes as missing ICMP replies.
    private val timeout = Regex("^\\s*\\*(?:\\s|$)")
    private val header = Regex(
        "^\\s*(?:traceroute6?\\s+to|tracing\\s+route\\s+to|трассировка\\s+маршрута\\s+к)\\s",
        RegexOption.IGNORE_CASE
    )
    private val hopLine = Regex("^\\s*(\\d{1,3})\\s+(.+)$")
    private val ipToken = Regex("(?<![\\p{L}\\p{N}_.:%-])([0-9a-fA-F:.]+(?:%[0-9a-zA-Z_.-]{1,32})?)(?![\\p{L}\\p{N}_.:%-])")
    private val zone = Regex("[0-9a-zA-Z_.-]{1,32}")
    private val sample = Regex(
        "(?<!\\S)(?:(<\\s*)?([0-9]{1,7}(?:[.,][0-9]{1,9})?)\\s*(?:ms|мс)(?![\\p{L}\\p{N}_])|\\*(?!\\S))",
        RegexOption.IGNORE_CASE
    )

    private fun times(text: String): List<String?> = sample.findAll(text).map { match ->
        if (match.value == "*") {
            null
        } else {
            val bound = if (match.groups[1] == null) "" else "<"
            bound + match.groupValues[2].replace(',', '.')
        }
    }.toList()

    fun parse(line: String): TraceReply? = capture(line)?.reply

    private fun capture(line: String): Line? {
        if (line.length > 4_096) return null
        val matched = hopLine.find(line) ?: return null
        val number = matched.groupValues[1].toIntOrNull()?.takeIf { it in 1..255 } ?: return null
        return captureReply(number, matched.groupValues[2])
    }

    private fun captureReply(number: Int, reply: String): Line? {
        val addresses = ipToken.findAll(reply).filter { literalAddress(it.value) != null }.toList()
        if (addresses.isEmpty()) {
            if (!timeout.containsMatchIn(reply)) return null
            val misses = reply.trim().split(Regex("\\s+")).takeWhile { it == "*" }.size
            return Line(TraceReply(number, null, null), listOf(TraceMeasurements(null, List(misses) { null })))
        }
        val first = addresses.first()
        // tracert gives the times before its address. traceroute can give multiple addresses on one line.
        val before = times(reply.substring(0, first.range.first))
        val groups = addresses.mapIndexed { index, address ->
            val end = addresses.getOrNull(index + 1)?.range?.first ?: reply.length
            val after = times(reply.substring(address.range.last + 1, end))
            TraceMeasurements(address.value, if (index == 0) before + after else after)
        }
        val latency = groups.first().firstTime?.removePrefix("<")?.toDoubleOrNull()?.roundToInt()
        return Line(TraceReply(number, first.value, latency), groups)
    }

    fun read(text: String): List<TraceReply> = document(text).rows

    /** A later line must never fill a hole from another trace pasted above it. */
    fun document(text: String): Document {
        if (text.length > MAX_CAPTURE) return Document(emptyList(), Problem.TOO_LARGE)
        val rows = mutableListOf<TraceReply>()
        val measurements = mutableMapOf<Int, List<TraceMeasurements>>()
        var between = false
        for (line in text.lineSequence()) {
            if (line.length > 4_096) return Document(emptyList(), Problem.TOO_LARGE)
            if (rows.isNotEmpty() && header.containsMatchIn(line)) between = true
            val (row, groups) = capture(line) ?: continue
            if (between || row.hop <= (rows.lastOrNull()?.hop ?: 0)) return Document(emptyList(), Problem.MORE_THAN_ONE)
            rows += row
            measurements[row.hop] = groups
        }
        return if (rows.isEmpty()) Document(emptyList(), Problem.EMPTY) else Document(rows, measurements = measurements)
    }

    /** A literal check that never resolves a host name. */
    fun literalAddress(candidate: String): InetAddress? {
        if (candidate.isEmpty() || candidate.length > 78) return null
        val value = candidate.substringBefore('%')
        if ('%' in candidate && (':' !in value || !zone.matches(candidate.substringAfter('%')))) return null
        return IpLiteral.parse(value)?.asAddress()
    }
}
