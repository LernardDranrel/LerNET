package app.lernet.engine

import app.lernet.engine.boost.BoostProbe
import app.lernet.engine.compile.ConfigAssembler
import app.lernet.engine.live.LiveConn
import app.lernet.engine.policy.PolicyControlCapabilities
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

sealed class EngineEvent {
    data object Started : EngineEvent()

    data class Failed(val cause: ConnectionCause) : EngineEvent()

    data class LogLine(val line: String) : EngineEvent()

    data class Status(
        val uplinkBps: Long,
        val downlinkBps: Long,
        val uplinkTotal: Long,
        val downlinkTotal: Long,
        val connectionsOut: Int,
    ) : EngineEvent()

    /** DoH/DNS exchange finished with answers. Status counters often omit hijack bytes. */
    data class DnsAlive(val answers: Int) : EngineEvent()

    /** Lost observation, not a tunnel failure. A new complete snapshot will follow. */
    data object ConnectionFeedLost : EngineEvent()
    data object StatusFeedLost : EngineEvent()

    data class Connections(
        val reset: Boolean,
        val rows: List<LiveConn>,
    ) : EngineEvent()
}

/** Start acknowledgements and metric callbacks retain the intent that registered the native listener. */
data class EngineSignal(val intent: Long?, val event: EngineEvent)

interface BoxEngine {
    val policyControlCapabilities: PolicyControlCapabilities
        get() = PolicyControlCapabilities.RESTART_ONLY

    val isNativeAvailable: Boolean

    /** A capable core must never use aggregate traffic as proof of a reply through the selected exit. */
    val reportsIndividualConnections: Boolean get() = false

    val engineVersion: String

    val events: Flow<EngineSignal>

    suspend fun start(compiledJson: String, mode: RunMode, intent: Long)

    suspend fun probeOutbound(tag: String, url: String, timeoutMs: Int): Result<Int> =
        Result.failure(UnsupportedOperationException("Проверка выхода недоступна"))

    /** Null means that another service owns the core or the request was superseded. */
    suspend fun probeIdle(
        config: ConfigAssembler.Diagnostic,
        url: String,
        timeoutMs: Int,
        stillCurrent: () -> Boolean,
    ): Result<Int>? = null

    suspend fun probeBoost(tag: String, url: String, timeoutMs: Int): BoostProbe? = null

    suspend fun selectBoost(selector: String, tag: String): Boolean = false

    suspend fun validateCompiledConfig(compiledJson: String): Boolean = true

    suspend fun stop()

    fun abort()
}

class UnavailableBoxEngine : BoxEngine {
    private val _events = MutableSharedFlow<EngineSignal>(extraBufferCapacity = 16)

    override val isNativeAvailable: Boolean = false

    override val engineVersion: String = "unavailable"

    override val events: Flow<EngineSignal> = _events.asSharedFlow()

    override suspend fun start(compiledJson: String, mode: RunMode, intent: Long) {
        if (compiledJson.isBlank()) {
            _events.emit(EngineSignal(intent, EngineEvent.Failed(ConnectionCause.InvalidConfig(listOf("пустой compiled JSON")))))
            return
        }
        _events.emit(EngineSignal(intent, EngineEvent.Failed(ConnectionCause.EngineUnavailable)))
    }

    override suspend fun probeOutbound(tag: String, url: String, timeoutMs: Int): Result<Int> =
        Result.failure(IllegalStateException("ядро не подключено"))

    override suspend fun stop() = Unit

    override fun abort() = Unit
}
