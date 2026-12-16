package app.lernet.vpn

import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.redact.JournalRedactor
import app.lernet.engine.EngineEvent
import app.lernet.engine.LocalStream
import app.lernet.engine.LocalSubscription
import app.lernet.engine.compile.DnsQueryLog
import app.lernet.engine.compile.DnsQueryRecord
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveConnStatus
import app.lernet.engine.live.LiveConnTracker
import app.lernet.engine.log.CrashTrail
import app.lernet.engine.redact.LerNetLog
import io.nekohasekai.libbox.CommandClient
import io.nekohasekai.libbox.CommandClientHandler
import io.nekohasekai.libbox.CommandClientOptions
import io.nekohasekai.libbox.ConnectionEvents
import io.nekohasekai.libbox.DnsQuery
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LogIterator
import io.nekohasekai.libbox.OutboundGroupItemIterator
import io.nekohasekai.libbox.OutboundGroupIterator
import io.nekohasekai.libbox.StatusMessage
import io.nekohasekai.libbox.StringIterator

internal class LibboxStatusClient private constructor(
    private val stream: LocalStream,
    private val retry: Boolean,
    private val emit: (EngineEvent) -> Unit,
    private val lost: () -> Unit,
) : CommandClientHandler, AutoCloseable {
    @Volatile private var client: CommandClient? = null
    private val tracker = LiveConnTracker()
    private var skipReplay = retry
    private val messages = JournalRedactor()

    private fun start(): LibboxStatusClient? = runCatching {
        val options = CommandClientOptions()
        if (stream == LocalStream.CONNECTIONS) {
            options.addCommand(Libbox.CommandConnections)
        } else {
            options.addCommand(Libbox.CommandStatus)
            options.addCommand(Libbox.CommandLog)
            options.addCommand(Libbox.CommandDNS)
            options.dnsIncludeAnswers = true
        }
        options.statusInterval = STATUS_INTERVAL_NS
        CrashTrail.mark("before newCommandClient stream=$stream")
        val next = Libbox.newCommandClient(this, options)
        client = next
        CrashTrail.mark("before status client.connect")
        next.connect()
        this
    }.onFailure { error ->
        LerNetLog.w(TAG, "status client start failed ($stream): ${error.message}", error)
        close()
    }.getOrNull()

    @Synchronized override fun close() {
        val running = client
        client = null
        if (running == null) return
        CrashTrail.mark("before status client.disconnect")
        runCatching { running.disconnect() }
            .onFailure { LerNetLog.w(TAG, "status client disconnect: ${it.message}", it) }
    }

    override fun writeStatus(message: StatusMessage?) {
        runCatching {
            if (message == null) return
            emit(
                EngineEvent.Status(
                    uplinkBps = message.uplink,
                    downlinkBps = message.downlink,
                    uplinkTotal = message.uplinkTotal,
                    downlinkTotal = message.downlinkTotal,
                    connectionsOut = message.connectionsOut,
                ),
            )
        }.onFailure { LerNetLog.w(TAG, "writeStatus failed: ${it.message}", it) }
    }

    override fun connected() {
        runCatching { LerNetLog.i(TAG, "status client connected") }
            .onFailure { LerNetLog.w(TAG, "connected callback failed: ${it.message}", it) }
    }

    override fun disconnected(message: String?) {
        lost()
        if (client == null) return
        runCatching {
            if (!message.isNullOrBlank()) {
                LerNetLog.w(TAG, "status client disconnected: $message")
            }
        }.onFailure { LerNetLog.w(TAG, "disconnected callback failed: ${it.message}", it) }
    }

    override fun clearLogs() = Unit

    override fun initializeClashMode(modes: StringIterator?, current: String?) = Unit

    override fun setDefaultLogLevel(level: Int) = Unit

    override fun updateClashMode(mode: String?) = Unit

    override fun writeConnectionEvents(events: ConnectionEvents?) {
        if (events == null) return lost()
        runCatching {
            val iterator = events.iterator()
            val rows = mutableListOf<LiveConn>()
            if (events.reset) tracker.reset()
            while (iterator != null && iterator.hasNext()) {
                val event = iterator.next()
                val connection = event.connection
                val id = event.id.orEmpty()
                // Updates carry only the id and byte deltas: rebuild the row from the last full one,
                // so a connection that stalls half-way is visible before it closes.
                val row = when {
                    connection != null -> tracker.onRow(
                        LiveConnMapper.from(connection).let { row ->
                            row.copy(closedAt = row.closedAt ?: event.closedAt.takeIf { it > 0L })
                        },
                        closed = connection.closedAt > 0L || event.type.toLong() == Libbox.ConnectionEventClosed,
                    )
                    event.type.toLong() == Libbox.ConnectionEventUpdate -> tracker.onUpdate(id, event.uplinkDelta, event.downlinkDelta)
                    event.type.toLong() == Libbox.ConnectionEventClosed -> tracker.onClosed(id, event.closedAt.takeIf { it > 0L })
                    else -> null
                } ?: continue
                // The initial daemon snapshot includes the core's ring of closed connections.
                // Replaying it could restore cleared history and claim old replies as new ones.
                if (retry && events.reset && row.status != LiveConnStatus.OPEN) continue
                rows += row
            }
            if (rows.isEmpty() && !events.reset) return
            emit(EngineEvent.Connections(reset = events.reset, rows = rows))
        }.onFailure {
            lost()
            LerNetLog.w(TAG, "writeConnectionEvents failed: ${it.message}", it)
        }
    }

    override fun writeDNSQuery(query: DnsQuery?) {
        if (query == null) return
        runCatching {
            val answers = answerCount(query)
            val line = DnsQueryLog.format(
                DnsQueryRecord(
                    domain = query.domain.orEmpty(),
                    queryType = query.queryType,
                    failed = query.failed,
                    error = query.error,
                    rcode = query.rcode,
                    answerCount = answers,
                    serverType = query.dnsServerType,
                    server = query.dnsServer,
                ),
            )
            val failed = query.failed || !query.error.isNullOrBlank()
            val outcome = when {
                failed -> "fail"
                query.rcode == 3 -> "absent"
                else -> "ok"
            }
            LerNetLog.i(
                TAG,
                DiagnosticJournal.wire(
                    DiagEvent.DNS_DECISION,
                    if (outcome == "ok") DiagKind.STATE else DiagKind.EDGE,
                    "outcome" to outcome,
                    "code" to query.rcode.toString(),
                    "domain" to query.domain,
                ),
            )
            emit(EngineEvent.LogLine(line))
            if (!query.failed && query.error.isNullOrBlank()) {
                emit(EngineEvent.DnsAlive(answers))
            }
        }.onFailure { LerNetLog.w(TAG, "writeDNSQuery failed: ${it.message}", it) }
    }

    override fun writeGroups(groups: OutboundGroupIterator?) = Unit

    override fun writeLogs(logs: LogIterator?) {
        // SubscribeLog first sends a reset with its saved ring. Do not feed old
        // deadlines and handshake errors into the health detector on a retry.
        val replay = skipReplay
        skipReplay = false
        if (logs == null) return
        runCatching {
            while (logs.hasNext()) {
                val entry = logs.next()
                val message = entry.message.orEmpty()
                if (message.isBlank()) continue
                // The first new record can still be inside a secret opened in the saved ring.
                val safe = messages.record(message)
                if (replay) continue
                LerNetLog.i(TAG, safe)
                emit(EngineEvent.LogLine(safe))
            }
        }.onFailure { LerNetLog.w(TAG, "writeLogs failed: ${it.message}", it) }
    }

    override fun writeOutbounds(outbounds: OutboundGroupItemIterator?) = Unit

    private fun answerCount(query: DnsQuery): Int {
        val answers = query.answers() ?: return 0
        var count = 0
        while (answers.hasNext()) {
            answers.next()
            count += 1
        }
        return count
    }

    companion object : LocalSubscription {
        override fun open(stream: LocalStream, retry: Boolean, send: (EngineEvent) -> Unit, disconnected: () -> Unit) =
            LibboxStatusClient(stream, retry, send, disconnected).start()

        private const val TAG = "LerNet.Libbox"
        private const val STATUS_INTERVAL_NS = 1_000_000_000L
    }
}
