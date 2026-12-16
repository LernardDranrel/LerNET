package app.lernet.engine.net

import app.lernet.engine.redact.LerNetLog
import app.lernet.ui.routes.TraceReplyParser
import java.io.File
import java.io.IOException
import java.net.IDN
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlin.math.round
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * One traceroute reply. [country] is an ISO code or null.
 * [asn] and [org] come only from a real registry cache; both stay null on a miss.
 */
data class HopStop(
    val address: String?,
    val country: String?,
    val timedOut: Boolean,
    val asn: Int? = null,
    val org: String? = null,
    val rttMs: Int? = null,
    val name: String? = null,
    val prefix: String? = null,
    val registeredTo: String? = null,
    /** TCP reached the configured endpoint independently of the ICMP trace. */
    val synthetic: Boolean = false,
    val unreachable: Boolean = false,
    /** A router reported an expired TTL, even if it is the last reply in the trace. */
    val transit: Boolean = false,
)

/** Connect-path traceroute note when the channel is up. */
enum class HopSilence {
    PARTIAL,
    ALL,
}

/** Compact Connect strip: phone → country chips / `*` gaps. */
sealed class HopChip {
    data object Phone : HopChip()

    data class Country(val code: String) : HopChip()

    data object Timeout : HopChip()

    /** Answered hop without a known ISO country — never invent a flag. */
    data object Opaque : HopChip()

    /** TCP reached the server; this does not claim an ICMP hop or country. */
    data object TcpDestination : HopChip()

    /** Live probe in flight — strip pulse, not a fake hop. */
    data object Awaiting : HopChip()
}

data class HopCard(
    val index: Int,
    val title: String?,
    val country: String?,
    val rttMs: Int?,
    val address: String?,
    val timedOut: Boolean,
    val synthetic: Boolean,
    val name: String? = null,
    val asn: Int? = null,
    val org: String? = null,
    val prefix: String? = null,
    val registeredTo: String? = null,
)

object HopPath {
    const val MAX_HOPS = 30

    /**
     * Seconds for `ping -W`. Windows tracert waits several seconds on silent hops;
     * 1s was too aggressive for user trust. Documented midpoint of the 3–10s range.
     */
    const val PING_WAIT_SEC = 5

    fun countryOrNull(raw: String?): String? {
        val code = raw?.trim()?.uppercase() ?: return null
        if (code.length != 2 || code.any { it !in 'A'..'Z' }) return null
        return code
    }

    fun silence(stops: List<HopStop>, channelUp: Boolean): HopSilence? {
        if (!channelUp || stops.isEmpty()) return null
        val mapped = mapped(stops)
        if (mapped.isEmpty()) return HopSilence.ALL
        val answered = answered(mapped)
        if (answered.isEmpty()) return HopSilence.ALL
        return if (mapped.any { it.timedOut }) HopSilence.PARTIAL else null
    }

    fun mapped(stops: List<HopStop>): List<HopStop> = stops.filterNot { it.synthetic }

    fun answered(stops: List<HopStop>): List<HopStop> =
        stops.filter { !it.synthetic && !it.timedOut && !it.address.isNullOrBlank() }

    internal fun needsTcpDestination(stops: List<HopStop>): Boolean {
        val last = stops.lastOrNull() ?: return false
        return !last.unreachable && (last.timedOut || last.transit) && stops.none { it.synthetic }
    }

    fun chips(stops: List<HopStop>, awaiting: Boolean = false): List<HopChip> {
        val out = mutableListOf<HopChip>(HopChip.Phone)
        mapped(stops).forEach { stop -> out += chipOf(stop) }
        stops.lastOrNull { it.synthetic && !it.timedOut }?.let { dest ->
            val code = countryOrNull(dest.country)
            out += if (code != null) HopChip.Country(code) else HopChip.Opaque
            out += HopChip.TcpDestination
        }
        if (awaiting) out += HopChip.Awaiting
        return out
    }

    fun cards(stops: List<HopStop>): List<HopCard> =
        stops.mapIndexed { index, hop ->
            HopCard(
                index = index + 1,
                title = displayTitle(hop),
                country = countryOrNull(hop.country),
                rttMs = hop.rttMs?.takeIf { !hop.timedOut },
                address = hop.address?.takeIf { it.isNotBlank() },
                timedOut = hop.timedOut && !hop.synthetic,
                synthetic = hop.synthetic,
                name = hop.name,
                asn = hop.asn,
                org = hop.org,
                prefix = hop.prefix,
                registeredTo = hop.registeredTo,
            )
        }

    fun displayTitle(hop: HopStop): String? {
        if (hop.timedOut && !hop.synthetic) return null
        hop.name?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return asnLabel(hop.asn, hop.org)
    }

    fun flagEmoji(code: String): String? {
        val cc = countryOrNull(code) ?: return null
        val a = 0x1F1E6 + (cc[0] - 'A')
        val b = 0x1F1E6 + (cc[1] - 'A')
        return String(Character.toChars(a)) + String(Character.toChars(b))
    }

    fun line(
        phone: String,
        stops: List<HopStop>,
        unknown: String,
        timeout: String,
        star: String = "*",
        rtt: (Int) -> String = { "$it мс" },
    ): String {
        val rows = stops.mapIndexed { index, hop -> row(index + 1, hop, unknown, timeout, star, rtt) }
        return (listOf(phone) + rows).joinToString("\n")
    }

    fun row(
        index: Int,
        hop: HopStop,
        unknown: String,
        timeout: String,
        star: String,
        rtt: (Int) -> String,
    ): String {
        if (hop.synthetic) {
            val ip = hop.address?.takeIf { it.isNotBlank() } ?: return "$index  $star  $timeout"
            return answeredRow(index, ip, hop, unknown, timeout, rtt)
        }
        val ip = hop.address?.takeIf { it.isNotBlank() } ?: return "$index  $star  $timeout"
        return answeredRow(index, ip, hop, unknown, timeout, rtt)
    }

    private fun chipOf(stop: HopStop): HopChip {
        if (stop.timedOut || stop.address.isNullOrBlank()) return HopChip.Timeout
        val code = countryOrNull(stop.country) ?: return HopChip.Opaque
        return HopChip.Country(code)
    }

    private fun answeredRow(
        index: Int,
        ip: String,
        hop: HopStop,
        unknown: String,
        timeout: String,
        rtt: (Int) -> String,
    ): String {
        val who = hop.name?.trim()?.takeIf { it.isNotEmpty() && it != ip }?.let { "$it $ip" } ?: ip
        val facts = listOfNotNull(
            hop.rttMs?.let(rtt),
            countryOrNull(hop.country) ?: unknown.takeIf { !hop.synthetic },
            asnLabel(hop.asn, hop.org),
        )
        val tail = if (hop.timedOut) " → $timeout" else ""
        return "$index  $who  ${facts.joinToString(" · ")}$tail"
    }

    fun asnLabel(asn: Int?, org: String?): String? {
        val number = asn?.takeIf { it > 0 }?.let { "AS$it" }
        val name = org?.trim()?.takeIf { it.isNotEmpty() }
        if (number == null && name == null) return null
        return listOfNotNull(number, name).joinToString(" ")
    }
}

internal data class PingHop(val stop: HopStop, val terminal: Boolean)

private val from = Regex(
    """(?i)^\s*(?:\[[\d.]+\]\s*)?(?:(\d+\s+bytes)\s+)?from\s+([^\s()]+)(?:\s*\(([^()\s]+)\))?(?::?\s+|:?$)""",
)
private val pingRtt = Regex("""(?i)\btime\s*[=<]\s*([0-9]+(?:[.,][0-9]+)?)\s*ms\b""")

internal fun parsePingHop(output: String): PingHop =
    output.lineSequence().firstNotNullOfOrNull(::readReply)
        ?: PingHop(HopStop(address = null, country = null, timedOut = true), terminal = false)

private enum class ReplyKind { TRANSIT, UNREACHABLE, ECHO }

// Read the status only after the sender. A PTR such as unreachable.test is not an ICMP error.
private fun replyKind(message: String, echo: Boolean): ReplyKind? = when {
    echo -> ReplyKind.ECHO
    "time to live exceeded" in message || "time exceeded" in message || "hop limit exceeded" in message -> ReplyKind.TRANSIT
    "unreachable" in message || "administratively prohibited" in message -> ReplyKind.UNREACHABLE
    else -> null
}

private fun readReply(line: String): PingHop? {
    val match = from.find(line) ?: return null
    val (echo, source, literal) = match.destructured
    val rest = line.substring(match.range.last + 1)
    val kind = replyKind(rest.lowercase(), echo.isNotEmpty()) ?: return null
    val ip = replyAddress(literal.ifEmpty { source }) ?: return null
    val name = source.takeIf { literal.isNotEmpty() && it != ip && it.length <= 253 && TraceReplyParser.literalAddress(it) == null }
    val time = pingRtt.find(rest)?.groupValues?.get(1)?.replace(',', '.')?.toFloatOrNull()
        ?.takeIf { it.isFinite() && it >= 0f }?.let { round(it).toInt().coerceAtLeast(1) }
    val stop = HopStop(
        ip, country = null, timedOut = false, rttMs = time, name = name,
        unreachable = kind == ReplyKind.UNREACHABLE,
        transit = kind == ReplyKind.TRANSIT,
    )
    return PingHop(stop, terminal = !stop.transit)
}

private fun replyAddress(token: String): String? {
    val address = if (token.endsWith("::") && !token.endsWith(":::")) token else token.removeSuffix(":")
    val ip = address.removeSurrounding("[", "]")
    return ip.takeIf { TraceReplyParser.literalAddress(it) != null }
}

fun interface HopTracer {
    suspend fun trace(target: OutboundEndpoint, dialOk: Boolean): List<HopStop>

    /**
     * [dialOk] is sampled at the end of the walk (TCP may finish while ICMP is still walking).
     * Implementations must not block the caller’s dispatcher — hop probes stay on IO.
     */
    suspend fun traceLive(
        target: OutboundEndpoint,
        dialOk: () -> Boolean,
        onPartial: suspend (List<HopStop>) -> Unit,
    ): List<HopStop> {
        val stops = trace(target, dialOk())
        if (stops.isNotEmpty()) onPartial(stops)
        return stops
    }
}

/** Tests and the fallback: the dial target only, no extra round-trips. */
object DialOnlyHopTracer : HopTracer {
    override suspend fun trace(target: OutboundEndpoint, dialOk: Boolean): List<HopStop> =
        listOf(HopStop(address = target.host, country = null, timedOut = !dialOk, synthetic = dialOk))
}

/**
 * ICMP walk as a background map — Windows-tracert class:
 * continue past mid-path timeouts to destination / [HopPath.MAX_HOPS].
 * Each TTL is published as it returns. Never part of tunnel dial.
 */
class ShellPingTracer(
    private val ping: ((ttl: Int, host: String) -> String)? = null,
    private val maxHops: Int = HopPath.MAX_HOPS,
    private val annotate: (String) -> AsnFact? = { null },
    private val details: (String) -> HopNetworkDetails? = { null },
    private val resolve: (String) -> String = if (ping == null) ::resolveTarget else { value -> value },
) : HopTracer {
    override suspend fun trace(target: OutboundEndpoint, dialOk: Boolean): List<HopStop> =
        traceLive(target, { dialOk }) {}

    override suspend fun traceLive(
        target: OutboundEndpoint,
        dialOk: () -> Boolean,
        onPartial: suspend (List<HopStop>) -> Unit,
    ): List<HopStop> = withContext(Dispatchers.IO) {
        if (!safeHost(target.host)) {
            val missed = fallback(target.host, dialOk())
            onPartial(missed)
            return@withContext missed
        }
        // One DNS answer for the entire walk. Alternating CDN replies would splice unrelated paths.
        val targetIp = runInterruptible { resolve(target.host) }
        walkedStops(targetIp, target.host, dialOk, onPartial)
    }

    private suspend fun walkedStops(
        host: String,
        dialHost: String,
        dialOk: () -> Boolean,
        onPartial: suspend (List<HopStop>) -> Unit,
    ): List<HopStop> = coroutineScope {
        val stops = mutableListOf<HopStop>()
        val mutex = Mutex()
        val parallel = Semaphore(4)
        val detailJobs = mutableListOf<Job>()
        for (ttl in 1..maxHops) {
            coroutineContext.ensureActive()
            val step = readStep(ttl, host)
            val stop = enrich(step.stop)
            val position = mutex.withLock {
                stops += stop
                onPartial(stops.toList())
                stops.lastIndex
            }
            if (!stop.synthetic && !stop.timedOut && stop.address != null) {
                detailJobs += launch(Dispatchers.IO) {
                    val fact = parallel.withPermit { lookup(stop.address) } ?: return@launch
                    mutex.withLock {
                        stops[position] = stop.withDetails(fact)
                        onPartial(stops.toList())
                    }
                }
            }
            if (step.terminal) break
        }
        detailJobs.joinAll()
        // The socket dial resolved its own endpoint. Only an explicit literal binds it to this IP.
        val result = when {
            stops.isEmpty() -> fallback(dialHost, dialOk())
            HopPath.needsTcpDestination(stops) && dialOk() -> stops + fallback(dialHost, dialOk = true)
            else -> stops
        }
        if (result !== stops) onPartial(result)
        result
    }

    private suspend fun lookup(ip: String): HopNetworkDetails? = try {
        runInterruptible { details(ip) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Network details are optional. The measured hop is still valid.
        null
    }

    private fun HopStop.withDetails(found: HopNetworkDetails) = copy(
        asn = found.asn ?: asn,
        org = found.holder ?: org,
        prefix = found.prefix ?: prefix,
        name = found.ptr ?: name,
        registeredTo = found.registeredTo ?: registeredTo,
    )

    private suspend fun readStep(ttl: Int, host: String): PingHop {
        val output = runInterruptible { ping?.invoke(ttl, host) ?: systemPing(ttl, host) }
        return parsePingHop(output)
    }

    private fun enrich(stop: HopStop): HopStop {
        val ip = stop.address ?: return stop
        val fact = readFact(ip) ?: return stop
        return stop.copy(
            country = HopPath.countryOrNull(fact.country) ?: HopPath.countryOrNull(stop.country),
            asn = fact.asn?.takeIf { it > 0 },
            org = fact.org?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    private fun readFact(ip: String): AsnFact? = try {
        annotate(ip)
    } catch (error: IOException) {
        LerNetLog.w(TAG, "asn lookup failed: ${error.message}", error)
        null
    }

    private fun fallback(host: String, dialOk: Boolean): List<HopStop> {
        val address = host.removeSurrounding("[", "]")
        val base = HopStop(address = address, country = null, timedOut = !dialOk, synthetic = dialOk)
        val literal = TraceReplyParser.literalAddress(address) != null
        return listOf(if (dialOk && literal) enrich(base) else base)
    }
}

private const val TAG = "HopPath"

private fun safeHost(host: String): Boolean =
    host.isNotBlank() && host.length <= 253 && !host.startsWith("-") && host.none { it.isWhitespace() }

private fun resolveTarget(host: String): String {
    val name = host.removeSurrounding("[", "]")
    TraceReplyParser.literalAddress(name)?.let { return name }
    require(':' !in name && '%' !in name && '/' !in name && '@' !in name) { "Invalid trace target" }
    val ascii = IDN.toASCII(name, IDN.USE_STD3_ASCII_RULES)
    return requireNotNull(InetAddress.getByName(ascii).hostAddress)
}

private fun systemPing(ttl: Int, host: String): String {
    val command = when {
        ':' !in host -> listOf("/system/bin/ping")
        File("/system/bin/ping6").canExecute() -> listOf("/system/bin/ping6")
        else -> listOf("/system/bin/ping", "-6")
    }
    val args = listOf("-n", "-c", "1", "-W", HopPath.PING_WAIT_SEC.toString(), "-t", ttl.toString(), host)
    val process = ProcessBuilder(command + args).redirectErrorStream(true).start()
    try {
        if (!process.waitFor(HopPath.PING_WAIT_SEC + 2L, TimeUnit.SECONDS)) return ""
        val output = process.inputStream.bufferedReader().use { it.readText() }
        // Exit 1 is ordinary packet loss. A rejected option or missing capability is a tool failure.
        if (process.exitValue() > 1 && parsePingHop(output).stop.address == null) throw IOException("ping unavailable")
        return output
    } finally {
        if (process.isAlive) process.destroyForcibly()
        process.inputStream.close()
    }
}
