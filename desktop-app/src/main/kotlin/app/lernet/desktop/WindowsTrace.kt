package app.lernet.desktop

import app.lernet.engine.net.LocalGeoIp
import app.lernet.engine.net.RipeStatHopDetails
import app.lernet.ui.routes.TraceReplyParser
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

data class TraceHop(
    val number: Int,
    val ip: String? = null,
    val rttMs: Int? = null,
    val country: String? = null,
    val asn: Int? = null,
    val holder: String? = null,
    val prefix: String? = null,
    val ptr: String? = null,
    val registeredTo: String? = null,
)

data class TraceSnapshot(
    val target: String = "",
    val running: Boolean = false,
    val hops: List<TraceHop> = emptyList(),
    val message: String = "",
)

class WindowsTracer : AutoCloseable {
    private val guard = Any()
    private var generation = 0L
    private var closed = false
    private val mutable = MutableStateFlow(TraceSnapshot())
    val state: StateFlow<TraceSnapshot> = mutable
    private val geo = LocalGeoIp { javaClass.getResourceAsStream("/hop-geoip.idx") ?: error("Нет индекса стран") }
    private val details = RipeStatHopDetails()
    private val enrichPool = Executors.newFixedThreadPool(4) { job -> Thread(job, "lernet-hop-info").apply { isDaemon = true } }
    private var process: Process? = null

    fun trace(host: String) {
        val ticket = synchronized(guard) {
            if (closed) return
            process?.destroy()
            process = null
            mutable.value = TraceSnapshot(target = host, running = true, message = "Определяем маршрут")
            ++generation
        }
        thread(name = "lernet-windows-trace", isDaemon = true) {
            try {
                val resolved = InetAddress.getAllByName(host)
                val address = resolved.filterIsInstance<Inet4Address>().firstOrNull() ?: resolved.filterIsInstance<Inet6Address>().firstOrNull()
                    ?: error("Адрес сервера не определён")
                val family = if (address is Inet4Address) "-4" else "-6"
                val target = address.hostAddress
                val running = synchronized(guard) {
                    if (generation != ticket || closed) return@thread
                    ProcessBuilder("tracert", family, "-d", "-h", "24", "-w", "1200", target)
                        .redirectErrorStream(true).start().also { process = it }
                }
                running.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        val hop = parseLine(line) ?: return@forEach
                        synchronized(guard) {
                            if (generation != ticket || closed) return@forEach
                            mutable.update { state ->
                                state.copy(hops = (state.hops.filterNot { it.number == hop.number } + hop).sortedBy { it.number },
                                    message = "Узел ${hop.number}")
                            }
                            if (hop.ip != null) enrichPool.submit { enrich(hop, ticket) }
                        }
                    }
                }
                if (!running.waitFor(2, TimeUnit.SECONDS)) running.destroyForcibly()
                update(ticket) { state ->
                    val reached = state.hops.any { hop -> hop.ip?.let(TraceReplyParser::literalAddress) == address }
                    val message = when {
                        reached -> "Маршрут до сервера найден"
                        state.hops.isEmpty() -> "Узлы маршрута не получены"
                        else -> "Сервер не ответил на tracert. Показаны промежуточные узлы"
                    }
                    state.copy(running = false, message = message)
                }
            } catch (error: Exception) {
                update(ticket) { it.copy(running = false,
                    message = app.lernet.engine.text.UserText.of(error, "Не удалось проверить маршрут до сервера")) }
            } finally {
                synchronized(guard) { if (generation == ticket) { process?.destroy(); process = null } }
            }
        }
    }

    private fun enrich(hop: TraceHop, ticket: Long) {
        val ip = hop.ip ?: return
        val country = runCatching { geo.country(ip) }.getOrNull()
        if (country != null) replace(hop.number, ticket) { it.copy(country = country) }
        if (!synchronized(guard) { generation == ticket && !closed }) return
        val info = details.lookup(ip) ?: return
        replace(hop.number, ticket) { it.copy(asn = info.asn, holder = info.holder, prefix = info.prefix,
            ptr = info.ptr, registeredTo = info.registeredTo) }
    }

    private fun replace(number: Int, ticket: Long, transform: (TraceHop) -> TraceHop) {
        update(ticket) { state -> state.copy(hops = state.hops.map { if (it.number == number) transform(it) else it }) }
    }

    private fun update(ticket: Long, transform: (TraceSnapshot) -> TraceSnapshot) {
        synchronized(guard) { if (generation == ticket && !closed) mutable.update(transform) }
    }

    fun cancel() {
        synchronized(guard) {
            generation++
            process?.destroy()
            process = null
            if (mutable.value.running) mutable.update { it.copy(running = false, message = "Измерение остановлено") }
        }
    }

    override fun close() {
        synchronized(guard) {
            closed = true
            cancel()
        }
        enrichPool.shutdownNow()
    }

    companion object {
        internal fun parseLine(line: String): TraceHop? = TraceReplyParser.parse(line)
            ?.takeIf { it.hop <= 24 }?.let { TraceHop(it.hop, it.address, it.millis) }
    }
}
