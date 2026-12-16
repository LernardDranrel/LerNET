package app.lernet.engine

import app.lernet.engine.boost.BoostProbe
import app.lernet.engine.compile.ConfigAssembler
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

class RecordingBoxEngine(
    private val hangStop: Boolean = false,
    private val hangStart: Boolean = false,
    private val hangStartNumber: Int? = null,
    private val startError: Throwable? = null,
    private val failOnStartNumber: Int? = null,
    private val probeResult: Result<Int> = Result.success(0),
    /** Result of a check through a folder backup carried in the running core; null = [probeResult]. */
    private val standbyProbe: (String) -> Result<Int>? = { null },
) : BoxEngine {
    private val _events = MutableSharedFlow<EngineSignal>(extraBufferCapacity = 16)
    var startCount: Int = 0
    var stopCount: Int = 0
    var abortCount: Int = 0
    var probeCount: Int = 0
    val probedTags = mutableListOf<String>()

    val startedConfigs = mutableListOf<String>()
    val idleConfigs = mutableListOf<String>()
    val checkedUrls = mutableListOf<String>()
    override suspend fun probeIdle(
        config: ConfigAssembler.Diagnostic,
        url: String,
        timeoutMs: Int,
        stillCurrent: () -> Boolean,
    ): Result<Int>? {
        if (!stillCurrent()) return null
        checkedUrls += url
        idleConfigs += config.json
        return probeResult
    }
    val checkedBoostJson = mutableListOf<String>()
    var acceptBoost = true
    var boostReply: BoostProbe? = null
    override suspend fun probeBoost(tag: String, url: String, timeoutMs: Int) = boostReply

    override val isNativeAvailable: Boolean = true
    override var reportsIndividualConnections = false
    override val engineVersion: String = "fake"
    override val events: Flow<EngineSignal> = _events.asSharedFlow()

    var lastIntent = 0L
        private set

    override suspend fun validateCompiledConfig(compiledJson: String): Boolean {
        checkedBoostJson += compiledJson
        return acceptBoost
    }

    override suspend fun start(compiledJson: String, mode: RunMode, intent: Long) {
        lastIntent = intent
        startCount += 1
        startedConfigs += compiledJson
        val shouldFail = when (failOnStartNumber) {
            null -> startError != null
            else -> startCount == failOnStartNumber
        }
        if (shouldFail) {
            throw startError ?: error("start failed")
        }
        if (hangStart || hangStartNumber == startCount) {
            delay(60_000)
            return
        }
        _events.emit(EngineSignal(intent, EngineEvent.Started))
    }

    override suspend fun stop() {
        stopCount += 1
        if (hangStop) {
            delay(60_000)
        }
    }

    var failAbort = false
    override fun abort() {
        abortCount += 1
        check(!failAbort) { "test host refused to stop" }
    }

    override suspend fun probeOutbound(tag: String, url: String, timeoutMs: Int): Result<Int> {
        probeCount += 1
        checkedUrls += url
        probedTags += tag
        if (tag.startsWith("standby-")) standbyProbe(tag)?.let { return it }
        return probeResult
    }

    suspend fun emit(event: EngineEvent, intent: Long = lastIntent) {
        _events.emit(EngineSignal(intent, event))
    }
}
