package app.lernet.engine

import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.engine.ConnectionController.Companion.TAG
import app.lernet.engine.log.CrashTrail
import app.lernet.engine.log.HardStopReason
import app.lernet.engine.policy.PolicyCommand
import app.lernet.engine.policy.PolicyEvent
import app.lernet.engine.policy.RecheckJitter
import app.lernet.engine.policy.RestartLog
import app.lernet.engine.redact.LerNetLog
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Serializes core callbacks with policy decisions. Stop finishes before a replacement can use the listener. */
internal class NativeLifecycle(private val owner: ConnectionController) {
    private val engine = owner.engine
    private val scope = owner.scope
    private val snapshot = owner.published
    private val checks = owner.checks
    private val evidence = owner.evidence
    private val diagnostics = owner.diagnostics
    private val liveFeed = owner.liveFeed
    private val boostRuntime = owner.boostRuntime
    private val timing = owner.timing
    private val clock = owner.clock
    private val elapsedMs get() = owner.elapsedMs
    private val underlayAvailable = owner.underlayAvailable

    @Volatile var ready = false

    @Volatile var startedIntent: Long? = null
        private set

    // A user intent can survive many native retries. A callback from the previous core
    // must not claim the new session, publish its counters or retire the replacement.
    data class NativeStart(val ticket: Long, val epoch: Long)
    private var startSequence = 0L

    @Volatile var currentStart: NativeStart? = null
        private set

    var stopJob: Job? = null
        private set
    var retryJob: Job? = null
        private set

    /** A slow recheck can be shortened when the underlay returns. */
    var pendingRecheck: PolicyCommand.ScheduleRetry? = null
        private set

    private fun reserveStart(epoch: Long): NativeStart {
        evidence.beginSession()
        return NativeStart(++startSequence, epoch).also { currentStart = it }
    }

    fun observe() {
        // A fast local start may complete before the dispatcher runs its first queued task.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            engine.events.collect { signal ->
                runCatching {
                    owner.mutex.withLock {
                        val active = currentStart
                        val current = active != null && signal.intent == active.ticket && active.epoch == owner.intentEpoch
                        if (signal.intent == null || current) {
                            onEngineEventLocked(signal.event)
                        }
                    }
                }
                    .onFailure { error ->
                        currentCoroutineContext().ensureActive()
                        LerNetLog.e(TAG, "engine event handling failed: ${error.message}", error)
                    }
            }
        }
    }

    private fun onEngineEventLocked(event: EngineEvent) {
        when (event) {
            EngineEvent.Started -> started()
            is EngineEvent.Status -> evidence.onStatus(event)
            is EngineEvent.Failed -> failed(event)
            is EngineEvent.LogLine -> evidence.onLog(event)
            is EngineEvent.DnsAlive -> evidence.markDnsOk("dns path alive answers=${event.answers}")
            EngineEvent.StatusFeedLost -> evidence.statusLost()
            EngineEvent.ConnectionFeedLost -> evidence.connectionsLost()
            is EngineEvent.Connections -> evidence.onConnections(event)
        }
    }

    private fun started() {
        owner.sites.onStarted()
        startedIntent = owner.intentEpoch
        ready = true
        owner.dispatchLocked(PolicyEvent.EngineStarted)
        evidence.startBoost()
        if (underlayAvailable() && snapshot.value.state in setOf(ConnectionState.CONNECTING, ConnectionState.RECONNECTING)) {
            checks.startOutboundProbe()
        } else if (!underlayAvailable()) {
            checks.cancelConnectTimeout()
        }
    }

    private fun failed(event: EngineEvent.Failed) {
        // Native reports Failed only after abandoning the service. Unlike a failed
        // health probe, this needs a new start, including when the underlay is offline.
        ready = false
        liveFeed.endSession()
        detach()
        if (event.cause is ConnectionCause.InvalidConfig || event.cause is ConnectionCause.EngineStartFailed) {
            owner.installed.markRefusedStandby(owner.machineState.snapshot.compiledJson.orEmpty())
        }
        owner.intents.running?.refuse(event.cause.titleRu())
        owner.dispatchLocked(PolicyEvent.EngineFailed(event.cause))
    }

    fun execute(
        command: PolicyCommand,
        issued: ConnectionPolicy = owner.policy,
        reservedStart: Boolean = false,
    ) {
        LerNetLog.i(TAG, linkDecision(command))
        when (command) {
            is PolicyCommand.StartEngine -> start(command, reservedStart)
            is PolicyCommand.StopEngine -> stop(command)
            is PolicyCommand.ScheduleRetry -> retry(command)
            PolicyCommand.RequestCheck -> checks.probeSchedule?.let { schedule ->
                synchronized(schedule) { schedule.onHint(elapsedMs) }
            }
            is PolicyCommand.HoldCheck -> {
                LerNetLog.i(TAG, "hold: core and live connections kept, next look in ${command.delayMs}ms")
                checks.probeSchedule?.let { schedule -> synchronized(schedule) { schedule.planHold(elapsedMs, command.delayMs) } }
            }
            is PolicyCommand.ProbeGroup -> owner.backups.startGroupCheck(command, issued)
            is PolicyCommand.ShowBanner -> Unit
        }
    }

    private fun detach() {
        currentStart = null
        checks.cancelProbe()
        evidence.clearTraffic()
        boostRuntime?.detach()
    }

    private fun cancelWork() {
        currentStart = null
        checks.cancel()
        evidence.clearTraffic()
        boostRuntime?.detach()
        retryJob?.cancel()
        evidence.cancelWatches()
        owner.backups.cancel()
        owner.hops.invalidate()
    }

    private fun start(command: PolicyCommand.StartEngine, reservedStart: Boolean) {
        ready = false
        detach()
        val json = owner.installed.launchJson(owner.machineState.snapshot.compiledJson.orEmpty())
        val mode = owner.machineState.snapshot.mode
        CrashTrail.mark("controller StartEngine mode=$mode jsonBytes=${json.length}")
        LerNetLog.i(TAG, RestartLog.line(command.reason, owner.machineState.snapshot.attempt, 0L, "outbound=${command.outboundId}"))
        val restoreGate = owner.intents.restoreGate
        val previousStop = stopJob
        val epoch = owner.intentEpoch
        val start = reserveStart(epoch)
        scope.launch {
            previousStop?.join()
            if (currentStart != start ||
                snapshot.value.cleanup != EngineCleanup.NONE ||
                owner.intentEpoch != epoch ||
                restoreGate?.invoke() == false
            ) {
                return@launch
            }
            if (snapshot.value.state !in setOf(ConnectionState.CONNECTING, ConnectionState.RECONNECTING)) return@launch
            if (!reservedStart) diagnostics.activeKey()?.let { owner.handshakeBudget.record(it, elapsedMs) }
            checks.armConnectTimeout()
            runCatching { engine.start(json, mode, start.ticket) }
                .onFailure { error -> onStartFailed(error, json, "controller.engine.start", start) }
        }
    }

    private fun stop(command: PolicyCommand.StopEngine) {
        ready = false
        liveFeed.endSession()
        cancelWork()
        CrashTrail.mark(HardStopReason.crumb(command.reason))
        LerNetLog.i(TAG, HardStopReason.crumb(command.reason))
        if (stopJob?.isActive == true) {
            return
        }
        val stoppedEpoch = owner.intentEpoch
        stopJob = scope.launch {
            val cleanup = hardStopEngine()
            owner.mutex.withLock {
                stopJob = null
                if (cleanup == EngineCleanup.NONE && stoppedEpoch == owner.intentEpoch) boostRuntime?.retireRoutes()
                snapshot.update { it.copy(cleanup = cleanup) }
                owner.publishReading()
                owner.updateAppTraffic()
            }
        }
    }

    private fun retry(command: PolicyCommand.ScheduleRetry) {
        cancelWork()
        val restoreGate = owner.intents.restoreGate
        val epoch = owner.intentEpoch
        pendingRecheck = command.takeIf { it.delayMs >= RecheckJitter.MIN_MS }
        val start = reserveStart(epoch)
        LerNetLog.i(TAG, RestartLog.line(command.reason, command.attempt, command.delayMs, "outbound=${command.outboundId}"))
        if (pendingRecheck != null) {
            LerNetLog.i(TAG, "Конфиг недоступен: перепроверка через ${RecheckJitter.label(command.delayMs)}")
        }
        retryJob = scope.launch {
            delay(command.delayMs)
            pendingRecheck = null
            if (!awaitAutomaticSlot(start, restoreGate)) return@launch
            ready = false
            checks.armConnectTimeout()
            evidence.retry()
            val json = owner.installed.launchJson(owner.machineState.snapshot.compiledJson.orEmpty())
            val mode = owner.machineState.snapshot.mode
            CrashTrail.mark("controller ScheduleRetry mode=$mode jsonBytes=${json.length}")
            runCatching { engine.start(json, mode, start.ticket) }
                .onFailure { error -> onStartFailed(error, json, "controller.engine.retry", start) }
        }
    }

    /** A probe can spend a slot while recovery is asleep. Reserve once at admission,
     * rechecking the native owner and the physical network after every suspension. */
    private suspend fun awaitAutomaticSlot(start: NativeStart, gate: (() -> Boolean)?): Boolean {
        while (true) {
            val pause = owner.mutex.withLock {
                if (currentStart != start ||
                    owner.intentEpoch != start.epoch ||
                    snapshot.value.cleanup != EngineCleanup.NONE ||
                    gate?.invoke() == false
                ) {
                    return false
                }
                if (!underlayAvailable()) return@withLock 1_000L
                val key = diagnostics.activeKey() ?: return true
                val now = elapsedMs
                if (owner.handshakeBudget.tryTake(key, now)) return true
                val remaining = owner.handshakeBudget.waitMs(key, now).coerceAtLeast(1L)
                val dueAt = clock() + remaining
                owner.machineState = owner.machineState.copy(snapshot = owner.machineState.snapshot.copy(nextCheckAtMs = dueAt))
                snapshot.update { it.copy(nextCheckAtMs = dueAt) }
                owner.intents.running?.deferred(remaining)
                remaining
            }
            delay(pause)
        }
    }

    private suspend fun hardStopEngine(): EngineCleanup {
        val finished = withTimeoutOrNull(timing.hardStopTimeoutMs) {
            runCatching { engine.stop() }
        }
        if (finished?.isSuccess == true) return EngineCleanup.NONE
        val error = finished?.exceptionOrNull()
        LerNetLog.e(
            TAG,
            if (finished == null) {
                "engine.stop timed out after ${timing.hardStopTimeoutMs}ms, aborting"
            } else {
                "engine.stop failed: ${error?.javaClass?.simpleName}"
            },
            error
        )
        return try {
            engine.abort()
            EngineCleanup.NONE
        } catch (failure: Exception) {
            LerNetLog.e(TAG, "engine.abort failed: ${failure.javaClass.simpleName}", failure)
            CrashTrail.recordFailure("controller.engine.abort", failure)
            EngineCleanup.UNCONFIRMED
        }
    }

    private suspend fun onStartFailed(error: Throwable, json: String, crumb: String, start: NativeStart) = owner.mutex.withLock {
        currentCoroutineContext().ensureActive()
        if (owner.intentEpoch != start.epoch || currentStart != start) return@withLock
        currentStart = null
        ready = false
        LerNetLog.e(TAG, "engine.start failed: ${error.message}", error)
        CrashTrail.recordFailure(crumb, error)
        owner.installed.markRefusedStandby(json)
        val cause = ConnectionCause.EngineStartFailed(error.message ?: "unknown")
        owner.intents.running?.refuse(cause.titleRu())
        owner.dispatchLocked(PolicyEvent.EngineFailed(cause))
    }

    private fun linkDecision(command: PolicyCommand): String {
        val (outcome, code, attempt) = when (command) {
            is PolicyCommand.StartEngine -> Triple("start", command.reason, null)
            is PolicyCommand.StopEngine -> Triple("stop", command.reason.javaClass.simpleName, null)
            is PolicyCommand.ScheduleRetry -> Triple("retry", command.reason, command.attempt.toString())
            PolicyCommand.RequestCheck -> Triple("check", null, null)
            is PolicyCommand.HoldCheck -> Triple("hold", null, null)
            is PolicyCommand.ProbeGroup -> Triple("probe", null, null)
            is PolicyCommand.ShowBanner -> Triple("banner", null, null)
        }
        return DiagnosticJournal.wire(
            DiagEvent.LINK_DECISION, DiagKind.EDGE,
            "outcome" to outcome, "code" to code, "attempt" to attempt,
        )
    }
}
