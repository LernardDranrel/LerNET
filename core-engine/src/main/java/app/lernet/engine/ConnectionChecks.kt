package app.lernet.engine

import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.ConnectionController.Companion.HEALTH_TICK_MS
import app.lernet.engine.ConnectionController.Companion.TAG
import app.lernet.engine.compile.LocalListeners
import app.lernet.engine.live.ChannelWatch
import app.lernet.engine.log.CrashTrail
import app.lernet.engine.net.OutboundEndpoint
import app.lernet.engine.net.ProbeTransport
import app.lernet.engine.net.VpnGuard
import app.lernet.engine.policy.FolderMeasurements
import app.lernet.engine.policy.HealthReply
import app.lernet.engine.policy.LivePathCheck
import app.lernet.engine.policy.PolicyEvent
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.redact.LerNetLog
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/** Direct dial and tunnel probes have distinct purposes. Each result is bound to the path that issued it. */
internal class ConnectionChecks(private val owner: ConnectionController) {
    private val scope = owner.scope
    private val probes = owner.probes
    private val timing = owner.timing
    private val clock = timing.clock
    private val elapsedMs get() = owner.elapsedMs
    private val diagnostics = owner.diagnostics
    private val snapshot = owner.published
    private val online = owner.underlayAvailable
    private var connectTimeoutJob: Job? = null
    private var probeJob: Job? = null
    private var tunnelHealthJob: Job? = null

    val pathCheck = LivePathCheck()

    @Volatile var probeSchedule: TunnelProbeSchedule? = null
        private set(value) {
            field = value
            pathCheck.attach(value)
        }

    fun cancelProbe() = probeJob?.cancel()

    fun cancel(cancelTimeout: Boolean = true) {
        if (cancelTimeout) cancelConnectTimeout()
        cancelProbe()
        tunnelHealthJob?.cancel()
        probeSchedule = null
    }

    private suspend fun dispatchForIntent(epoch: Long, event: PolicyEvent) = owner.mutex.withLock {
        if (owner.intentEpoch == epoch) owner.dispatchLocked(event)
    }

    private suspend fun outboundReady(epoch: Long, network: Long) = owner.mutex.withLock {
        if (owner.intentEpoch != epoch || network != diagnostics.measurements.generation) return@withLock
        if (!online() || !owner.native.ready) return@withLock
        owner.dispatchLocked(PolicyEvent.OutboundReady)
        cancelConnectTimeout()
        owner.evidence.armTrafficWatch()
        owner.evidence.armDnsHealth()
        armTunnelHealth()
    }

    fun armConnectTimeout() {
        val epoch = owner.intentEpoch
        connectTimeoutJob?.cancel()
        val timeoutMs = owner.policy.machine.reconnect.connectTimeoutMs
        connectTimeoutJob = scope.launch {
            delay(timeoutMs)
            val snap = snapshot.value
            if (snap.state == ConnectionState.CONNECTING || snap.state == ConnectionState.RECONNECTING) {
                dispatchForIntent(epoch, PolicyEvent.ConnectTimeout)
            }
        }
    }

    fun cancelConnectTimeout() {
        connectTimeoutJob?.cancel()
        connectTimeoutJob = null
    }

    fun startOutboundProbe() {
        probeJob?.cancel()
        val probe = OutboundProbe()
        probeJob = scope.launch { probe.run() }
    }

    private inner class OutboundProbe {
        private val epoch = owner.intentEpoch
        private val network = diagnostics.measurements.generation
        private val tag = owner.installed.proxyTag.orEmpty().ifBlank { "proxy" }
        private val target = owner.installed.endpoint
        private val healthUrl = owner.sessionHealthUrl

        private fun current() = owner.intentEpoch == epoch &&
            diagnostics.measurements.generation == network &&
            online() &&
            owner.native.ready

        private fun connecting(): Boolean {
            val state = snapshot.value.state
            return state == ConnectionState.CONNECTING || state == ConnectionState.RECONNECTING
        }

        suspend fun run() {
            CrashTrail.mark("probe after EngineStarted l7Gate=${probes.l7UrlTestEnabled}")
            if (target == null || target.transport == ProbeTransport.UNVERIFIABLE) {
                CrashTrail.mark("endpoint probe skipped: no independently verifiable transport")
            } else if (!dialEndpoint(target)) {
                return
            }
            if (!connecting()) return
            if (probes.l7UrlTestEnabled) {
                testUrl()
            } else {
                CrashTrail.mark("initial URLTest disabled; awaiting tunnel evidence")
                LerNetLog.i(TAG, "Core ready. Waiting for replies through the configured path")
                outboundReady(epoch, network)
            }
        }

        private suspend fun dialEndpoint(target: OutboundEndpoint): Boolean {
            val kind = target.transport
            CrashTrail.mark("before $kind probe ${target.label()}")
            val startedAt = System.nanoTime()
            val dial = runCatching { probes.outboundDialer.dial(target, probes.probeTimeoutMs) }.getOrElse { Result.failure(it) }
            currentCoroutineContext().ensureActive()
            return owner.mutex.withLock {
                if (!current()) return@withLock false
                if (dial.isSuccess && kind == ProbeTransport.TCP) {
                    val ms = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(1L)
                    snapshot.update { it.copy(serverTcpMs = ms) }
                }
                CrashTrail.mark("after $kind probe ok=${dial.isSuccess}")
                owner.evidence.channel = ChannelWatch.afterProbe(owner.hops.reachable, dial.isSuccess)
                owner.hops.reachable = dial.isSuccess
                if (dial.isFailure) {
                    val detail = dial.exceptionOrNull()?.message ?: "$kind probe failed"
                    LerNetLog.e(TAG, "$kind probe ${target.label()} failed: $detail")
                    val cause = if (VpnGuard.isRevokeMessage(detail)) {
                        ConnectionCause.ServiceRevoked
                    } else {
                        ConnectionCause.OutboundUnreachable("$kind ${target.label()}: $detail")
                    }
                    owner.dispatchLocked(PolicyEvent.EngineFailed(cause))
                    return@withLock false
                }
                LerNetLog.i(TAG, "$kind probe ${target.label()} ok")
                if (kind == ProbeTransport.TCP) owner.hops.completePathIfDialOk()
                true
            }
        }

        private suspend fun testUrl() {
            CrashTrail.mark("L7 URLTestOutbound")
            val l7 = runCatching { owner.engine.probeOutbound(tag, healthUrl, probes.probeTimeoutMs) }
                .getOrElse { Result.failure(it) }
            currentCoroutineContext().ensureActive()
            if (!current() || !connecting()) return
            if (l7.isSuccess) {
                LerNetLog.i(TAG, "L7 probe ok delayMs=${l7.getOrNull()}")
                outboundReady(epoch, network)
            } else {
                val detail = l7.exceptionOrNull()?.message ?: "L7 probe failed"
                LerNetLog.e(TAG, "L7 probe failed: $detail")
                dispatchForIntent(
                    epoch,
                    PolicyEvent.EngineFailed(
                        ConnectionCause.OutboundUnreachable("L7: $detail"),
                    ),
                )
            }
        }
    }

    /**
     * Tunnel check inside the tunnel, only when there is a reason ([TunnelProbeSchedule]): at
     * start, after a network change, or when our traffic stays unanswered. No fixed beat and no
     * retry burst; the probe reuses an open keep-alive connection (see the app's probe).
     */
    fun armTunnelHealth() {
        tunnelHealthJob?.cancel()
        owner.backups.armBackupWatch()
        val probe = probes.tunnelHealthProbe
        if (probe == null) {
            probeSchedule = null
            return
        }
        val schedule = timing.tunnelProbeSchedule()
        schedule.onStart(elapsedMs)
        probeSchedule = schedule
        val watch = TunnelWatch(schedule, probe)
        tunnelHealthJob = scope.launch { watch.run() }
    }

    private inner class TunnelWatch(
        private val schedule: TunnelProbeSchedule,
        private val probe: suspend (String, LocalProxyAccess?, Long) -> Result<HealthReply>,
    ) {
        private val profileId = snapshot.value.activeProfileId
        private val outboundId = snapshot.value.activeOutboundId
        private val healthUrl = owner.sessionHealthUrl
        private val proxy = LocalListeners.appProxy(snapshot.value.compiledJson)

        private fun current(): Boolean {
            val state = snapshot.value
            return state.state == ConnectionState.CONNECTED &&
                probeSchedule === schedule &&
                state.activeProfileId == profileId &&
                state.activeOutboundId == outboundId
        }

        suspend fun run() {
            while (true) {
                delay(HEALTH_TICK_MS)
                if (!current()) return
                if (online()) dueWithinBudget(schedule)?.let { sample(it) }
            }
        }

        private suspend fun sample(reason: TunnelProbeSchedule.Reason) {
            val checkedNetwork = diagnostics.measurements.generation
            val ticket = owner.installed.revision?.let(diagnostics::beginMeasurement)
            val result = probeSample { probe(healthUrl, proxy, checkedNetwork) }
            owner.mutex.withLock {
                if (!current()) return@withLock
                if (checkedNetwork != diagnostics.measurements.generation || !online()) return@withLock
                if (result == null) {
                    val wait = schedule.interruptedPauseMs()
                    owner.intents.running?.deferred(wait)
                    pathCheck.deferred(schedule, reason, elapsedMs, wait)
                    return@withLock
                }
                settle(reason, ticket, result)
            }
        }

        private fun settle(
            reason: TunnelProbeSchedule.Reason,
            ticket: FolderMeasurements.Ticket?,
            result: Result<HealthReply>,
        ) {
            val verdict = synchronized(schedule) { schedule.onResult(elapsedMs, result.isSuccess) }
            val reply = result.getOrNull()
            pathCheck.complete(schedule, clock(), reply?.latencyMs, httpStatus = reply?.httpStatus)
            when (verdict) {
                TunnelProbeSchedule.Verdict.HEALTHY -> {
                    ticket?.let { diagnostics.measuredPath(it, reply?.latencyMs) }
                    LerNetLog.i(TAG, "tunnel check ok reason=$reason status=${reply?.httpStatus ?: "unknown"}")
                    owner.dispatchLocked(PolicyEvent.TunnelVerified)
                    snapshot.update {
                        it.copy(
                            tunnelLatencyMs = reply?.latencyMs?.coerceAtLeast(1L), tunnelMeasuredAt = clock(),
                            tunnelHttpStatus = reply?.httpStatus,
                        )
                    }
                }
                TunnelProbeSchedule.Verdict.TRAFFIC -> {
                    // Expose the unsuccessful measurement independently. Never replace a live cassette for it.
                    LerNetLog.i(TAG, "HTTPS target missed but user traffic received primary replies")
                    if (snapshot.value.reachability != TunnelReachability.VERIFIED) {
                        owner.dispatchLocked(PolicyEvent.TunnelVerified)
                    }
                }
                TunnelProbeSchedule.Verdict.CONFIRM -> {
                    val detail = result.exceptionOrNull()?.message?.take(160) ?: "HTTPS probe failed"
                    LerNetLog.w(TAG, "tunnel check failed (1/2) reason=$reason: $detail")
                    owner.dispatchLocked(PolicyEvent.TunnelCheckMissed)
                }
                TunnelProbeSchedule.Verdict.FAILED -> {
                    ticket?.let { diagnostics.measuredPath(it, null) }
                    val detail = result.exceptionOrNull()?.message?.take(160) ?: "HTTPS probe failed"
                    LerNetLog.w(TAG, "tunnel check failed (2/2) reason=$reason: $detail")
                    // The core keeps running: the machine looks for a checked replacement or holds.
                    owner.dispatchLocked(PolicyEvent.EngineFailed(ConnectionCause.TunnelHealthFailed(detail)))
                }
            }
        }
    }

    /**
     * The reason of a tunnel check that is due now and fits the handshake budget (a check opens a
     * connection through the active server); a due check over budget is deferred until it fits.
     */
    private fun dueWithinBudget(schedule: TunnelProbeSchedule): TunnelProbeSchedule.Reason? {
        val reason = pathCheck.takeDue(schedule, elapsedMs) ?: return null
        if (diagnostics.takeActiveBudget()) return reason
        val wait = diagnostics.activeBudgetWaitMs().coerceAtLeast(HEALTH_TICK_MS)
        LerNetLog.i(TAG, "tunnel check reason=$reason deferred ${wait}ms: handshake budget")
        owner.intents.running?.deferred(wait)
        pathCheck.deferred(schedule, reason, elapsedMs, wait)
        return null
    }
}
