package app.lernet.desktop

import app.lernet.engine.net.LocalGeoIp
import app.lernet.ui.routes.TraceReplyParser
import java.net.IDN
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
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

enum class TraceOutcome { IDLE, RUNNING, REACHED, PARTIAL, SILENT, FAILED, CANCELLED, NETWORK_CHANGED, TIMEOUT }

data class TraceSnapshot(
    val target: String = "",
    val running: Boolean = false,
    val hops: List<TraceHop> = emptyList(),
    val message: String = "",
    val outcome: TraceOutcome = TraceOutcome.IDLE,
    val finishedAt: Long? = null,
    val resolvedAddress: String? = null,
)

/** Only the explicit path button runs tracert. Country lookup is local. Slow DNS and stdout
 * reads have a common deadline and each worker can publish only to the generation it owns. */
class WindowsTracer internal constructor(
    private val resolve: (String) -> InetAddress = ::resolveTraceTarget,
    private val start: (InetAddress) -> Process = ::startTrace,
    private val country: (String) -> String? = localTraceIndex::country,
    private val limitMs: Long = 100_000,
) : AutoCloseable {
    private val guard = Any()
    private var generation = 0L
    private var closed = false
    private val mutable = MutableStateFlow(TraceSnapshot())
    val state: StateFlow<TraceSnapshot> = mutable
    private val workers = Executors.newFixedThreadPool(2) { task -> Thread(task, "lernet-windows-trace").apply { isDaemon = true } }
    private val timer = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "lernet-trace-deadline").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    private var process: Process? = null
    private var task: Future<*>? = null
    private var deadline: Future<*>? = null

    fun trace(host: String) {
        synchronized(guard) {
            if (closed) return
            stopLocked()
            val ticket = generation
            mutable.value = TraceSnapshot(
                target = host, running = true,
                outcome = TraceOutcome.RUNNING, message = "Определяем маршрут"
            )
            deadline = timer.schedule({
                synchronized(guard) {
                    if (ticket == generation && mutable.value.running && !closed) {
                        stopLocked()
                        complete(TraceOutcome.TIMEOUT, "Истекло время проверки. Показаны полученные ответы.")
                    }
                }
            }, limitMs, TimeUnit.MILLISECONDS)
            task = workers.submit { walk(host, ticket) }
        }
    }

    private fun walk(host: String, ticket: Long) {
        var owned: Process? = null
        try {
            val address = resolve(host)
            synchronized(guard) {
                if (ticket != generation || closed) return
                mutable.update { it.copy(resolvedAddress = address.hostAddress) }
            }
            val running = start(address)
            owned = running
            synchronized(guard) {
                if (ticket != generation || closed) return
                process = running
            }
            if (!readHops(running, ticket)) return
            val exited = running.waitFor(2, TimeUnit.SECONDS)
            synchronized(guard) {
                if (ticket != generation || closed) return
                completeTrace(running, address, exited)
            }
        } catch (_: UnknownHostException) {
            fail(ticket, "Не удалось получить IP сервера. Проверьте адрес и DNS.")
        } catch (_: Exception) {
            fail(ticket, "Не удалось проверить маршрут. Проверьте адрес и доступность tracert в Windows.")
        } finally {
            release(ticket, owned)
        }
    }

    private fun fail(ticket: Long, reason: String) {
        synchronized(guard) {
            if (ticket == generation && !closed) complete(TraceOutcome.FAILED, reason)
        }
    }

    private fun release(ticket: Long, owned: Process?) {
        synchronized(guard) {
            if (ticket == generation) {
                process = null
                task = null
                deadline?.cancel(false)
                deadline = null
            }
        }
        owned?.let { if (it.isAlive) it.destroyForcibly() }
    }

    private fun completeTrace(running: Process, address: InetAddress, exited: Boolean) {
        val hops = mutable.value.hops
        when {
            !exited -> complete(TraceOutcome.TIMEOUT, "Завершение проверки задержалось. Показаны полученные ответы.")
            running.exitValue() != 0 -> complete(TraceOutcome.FAILED, "Windows не завершила проверку пути.")
            hops.any { hop -> hop.ip?.let(TraceReplyParser::literalAddress) == address } ->
                complete(TraceOutcome.REACHED, "Маршрут до сервера найден")
            hops.none { it.ip != null } -> complete(TraceOutcome.SILENT, "Ответов ICMP нет. Это не доказывает сбой VPN.")
            else -> complete(TraceOutcome.PARTIAL, "Сервер не ответил на tracert. Показаны промежуточные узлы.")
        }
    }

    private fun readHops(running: Process, ticket: Long): Boolean {
        running.inputStream.bufferedReader(Charsets.ISO_8859_1).useLines { lines ->
            for (line in lines) {
                val hop = parseLine(decodeTraceLine(line)) ?: continue
                val region = hop.ip?.let { ip -> runCatching { country(ip) }.getOrNull() }
                synchronized(guard) {
                    if (ticket != generation || closed) return false
                    mutable.update { state ->
                        state.copy(
                            hops = (
                                state.hops.filterNot { it.number == hop.number } +
                                    hop.copy(country = region)
                                ).sortedBy { it.number },
                            message = "Узел ${hop.number}"
                        )
                    }
                }
            }
        }
        return true
    }

    private fun complete(outcome: TraceOutcome, note: String) {
        mutable.update { it.copy(running = false, outcome = outcome, message = note, finishedAt = System.currentTimeMillis()) }
    }

    private fun stopLocked() {
        generation++
        deadline?.cancel(false)
        deadline = null
        task?.cancel(true)
        task = null
        process?.destroyForcibly()
        process = null
    }

    fun cancel() {
        synchronized(guard) {
            stopLocked()
            if (mutable.value.running) complete(TraceOutcome.CANCELLED, "Измерение остановлено")
        }
    }

    fun networkChanged() {
        synchronized(guard) {
            if (closed || mutable.value.target.isBlank()) return
            stopLocked()
            mutable.update {
                it.copy(
                    running = false, outcome = TraceOutcome.NETWORK_CHANGED,
                    finishedAt = it.finishedAt ?: System.currentTimeMillis(),
                    message = "Сеть изменилась. Показаны данные прежнего пути. Повторите проверку."
                )
            }
        }
    }

    override fun close() {
        synchronized(guard) {
            closed = true
            cancel()
        }
        timer.shutdownNow()
        workers.shutdownNow()
    }

    companion object {
        internal fun parseLine(line: String): TraceHop? = TraceReplyParser.parse(line)
            ?.takeIf { it.hop <= 24 }?.let { TraceHop(it.hop, it.address, it.millis) }
    }
}

private val localTraceIndex = LocalGeoIp {
    requireNotNull(WindowsTracer::class.java.getResourceAsStream("/hop-geoip.idx"))
}

private fun resolveTraceTarget(host: String): InetAddress {
    val name = host.removeSurrounding("[", "]")
    TraceReplyParser.literalAddress(name)?.let { return it }
    require(name.length in 1..253 && !name.startsWith("-") && name.none { it.isWhitespace() || it in ":/@%" })
    val addresses = InetAddress.getAllByName(IDN.toASCII(name, IDN.USE_STD3_ASCII_RULES))
    return addresses.filterIsInstance<Inet4Address>().firstOrNull()
        ?: addresses.filterIsInstance<Inet6Address>().firstOrNull() ?: throw UnknownHostException()
}

private fun startTrace(address: InetAddress): Process {
    val family = if (address is Inet4Address) "-4" else "-6"
    val command = Path.of(requireNotNull(System.getenv("SystemRoot")), "System32", "tracert.exe")
    return ProcessBuilder(command.toString(), family, "-d", "-h", "24", "-w", "1200", address.hostAddress)
        .redirectErrorStream(true).start()
}

// IPs, times and ordinal numbers are ASCII. Recognize local millisecond units without
// depending on the GUI's code page, including a Russian OEM console and UTF-8 output.
private val traceUnits = listOf("IBM866", "windows-1251", "UTF-8").mapNotNull { name ->
    runCatching { String("мс".toByteArray(charset(name)), Charsets.ISO_8859_1) }.getOrNull()
}
private fun decodeTraceLine(raw: String) = traceUnits.fold(raw) { line, unit -> line.replace(unit, "ms") }
