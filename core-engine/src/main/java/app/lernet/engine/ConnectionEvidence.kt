package app.lernet.engine

import app.lernet.engine.ConnectionController.Companion.STATUS_LOG_EVERY
import app.lernet.engine.ConnectionController.Companion.TAG
import app.lernet.engine.compile.SniffRematch
import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.live.LiveReplyTracker
import app.lernet.engine.live.LiveReplyWindow
import app.lernet.engine.live.ProxiedReplies
import app.lernet.engine.live.trafficSample
import app.lernet.engine.log.CrashTrail
import app.lernet.engine.policy.BlockingDetector
import app.lernet.engine.policy.BlockingSign
import app.lernet.engine.policy.ByteGrowthGate
import app.lernet.engine.policy.DnsHealthAction
import app.lernet.engine.policy.DnsHealthGate
import app.lernet.engine.policy.DnsHealthPhase
import app.lernet.engine.policy.PolicyEvent
import app.lernet.engine.redact.LerNetLog
import app.lernet.engine.site.SiteProbeTraffic
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/** Tracks replies from the primary exit. The status feed may recover independently of connection rows. */
internal class ConnectionEvidence(private val owner: ConnectionController) {
    private val liveFeed = owner.liveFeed
    private val scope = owner.scope
    private val timing = owner.timing
    private val elapsedMs get() = owner.elapsedMs
    private val boostTraffic = ConnectionBoostTraffic(owner)

    /** Replies through the VPN exit only; direct sites never reset the failure counter. */
    private val proxiedReplies = ProxiedReplies()

    @Volatile private var connectionFeedSeen = false
    private var healthJob: Job? = null
    private var dnsHealthJob: Job? = null
    private val dnsHealth = DnsHealthGate()
    private val byteGrowth = ByteGrowthGate()
    private val rateSampler = RateSampler()

    private val blockingDetector = BlockingDetector()

    private var loggedTunBytes: Boolean = false
    private var dnsOkInWindow: Boolean = false
    private var dnsOkSession: Boolean = false
    private var watchdogMisses: Int = 0
    private var statusTicks: Int = 0
    var channel: ChannelHealth = ChannelHealth.UNKNOWN

    private var sawDeadline: Boolean = false
    private var lastConnectionsOut: Int = 0

    private val liveReplies = LiveReplyTracker()
    var shownReplies: LiveReplyWindow? = null
        private set

    fun beginSession() {
        // A new native core owns both sides of the comparison. Otherwise its first
        // status could replay the last reply from a different profile as proof of health.
        proxiedReplies.newSession()
        liveReplies.clear()
        shownReplies = null
        channel = ChannelHealth.UNKNOWN
        owner.machineState = owner.machineState.copy(proxiedReplies = 0)
        connectionFeedSeen = owner.engine.reportsIndividualConnections
        boostTraffic.beginSession()
        lastConnectionsOut = 0
        liveFeed.beginSession()
    }

    fun clearTraffic() = boostTraffic.clear()
    fun startBoost() = boostTraffic.start()

    fun cancelWatches() {
        healthJob?.cancel()
        dnsHealthJob?.cancel()
    }

    fun interrupted() {
        dnsHealth.resetPhaseForReload()
        dnsOkInWindow = false
        dnsOkSession = false
        resetReplyEvidence()
        channel = ChannelHealth.UNKNOWN
        sawDeadline = false
    }

    fun networkChanged() {
        // Consume any delta from the old network before the first status on the new path.
        owner.machineState = owner.machineState.copy(proxiedReplies = proxiedReplies.total)
        dnsOkInWindow = false
        dnsOkSession = false
        sawDeadline = false
        rateSampler.reset()
        owner.sessionTrail.interruptSample(networkChanged = true)
        byteGrowth.reset()
        blockingDetector.reset()
    }

    fun retry() {
        loggedTunBytes = false
        dnsOkInWindow = false
        dnsOkSession = false
        dnsHealth.resetPhaseForReload()
        byteGrowth.reset()
        rateSampler.reset()
        watchdogMisses = 0
    }

    fun reset() {
        blockingDetector.reset()
        loggedTunBytes = false
        dnsOkInWindow = false
        dnsOkSession = false
        dnsHealth.resetForConnect()
        byteGrowth.reset()
        rateSampler.reset()
        watchdogMisses = 0
        statusTicks = 0
        channel = ChannelHealth.UNKNOWN
        liveReplies.clear()
        shownReplies = null
        sawDeadline = false
        lastConnectionsOut = 0
    }

    fun onLog(event: EngineEvent.LogLine) {
        LerNetLog.i(TAG, event.line)
        if (SiteProbeTraffic.isLogLine(event.line)) return
        SniffRematch.fromLibboxLine(event.line)?.let { LerNetLog.i(TAG, it) }
        noteBlocking(blockingDetector.onLogLine(elapsedMs, event.line))
        when {
            event.line.contains("dns query ok") -> markDnsOk(event.line)
            event.line.contains("dns query fail") -> dnsHealth.onDnsFail()
            event.line.contains("context deadline exceeded") -> sawDeadline = true
        }
    }

    fun statusLost() {
        if (!owner.native.ready) return
        owner.checks.probeSchedule?.let { schedule -> synchronized(schedule) { schedule.onFeedInterrupted() } }
        lastConnectionsOut = 0
        owner.sessionTrail.interruptSample()
        rateSampler.reset()
        byteGrowth.reset()
        resetReplyEvidence()
        owner.published.update {
            it.copy(
                restoringCounters = true, uplinkBps = 0, downlinkBps = 0,
                channel = channel, liveReplies = null, pipeSilentCount = 0, pipeTunnelCount = 0
            )
        }
        owner.recordSession()
    }

    fun connectionsLost() {
        if (!owner.native.ready) return
        connectionFeedSeen = true
        liveFeed.interrupt()
        owner.checks.probeSchedule?.let { schedule -> synchronized(schedule) { schedule.onFeedInterrupted() } }
        boostTraffic.interrupt()
        blockingDetector.interruptFlows()
        liveReplies.clear()
        resetReplyEvidence()
        owner.published.update { it.copy(channel = channel, liveReplies = null, pipeSilentCount = 0, pipeTunnelCount = 0) }
        owner.recordSession()
    }

    fun onConnections(event: EngineEvent.Connections) {
        if (liveFeed.recovering.value && !event.reset) return
        connectionFeedSeen = true
        val session = owner.installed
        val labels = session.resolveLabels(owner.boost)
        val name = owner.machineState.snapshot.activeProfileId?.let { owner.names.launchName(it, session) }
        val batch = ConnectionTraffic(session.proxyTag, name, labels)
        val traffic = event.rows.mapNotNull(batch::describe)
        val baseline = liveFeed.recovering.value || !owner.underlayAvailable()
        val samples = batch.main.map { it.trafficSample() }
        if (proxiedReplies.observeSamples(event.reset, samples, baseline)) {
            owner.checks.probeSchedule?.let { schedule -> synchronized(schedule) { schedule.onPrimaryReply(elapsedMs) } }
        }
        liveFeed.apply(event.reset, traffic)
        boostTraffic.observe(session.boost, traffic, event.reset)
        noteTunnelSilence(baseline || owner.published.value.restoringCounters)
        noteBlocking(blockingDetector.onFlows(elapsedMs, samples, complete = event.reset))
    }

    fun onStatus(event: EngineEvent.Status) {
        if (!loggedTunBytes && (event.uplinkTotal > 0L || event.downlinkTotal > 0L)) {
            loggedTunBytes = true
            LerNetLog.i(
                TAG,
                "tun-in first bytes up=${event.uplinkTotal} down=${event.downlinkTotal} conns=${event.connectionsOut}",
            )
        }
        val rate = rateSampler.sample(
            reportedUpBps = event.uplinkBps,
            reportedDownBps = event.downlinkBps,
            uplinkTotal = event.uplinkTotal,
            downlinkTotal = event.downlinkTotal,
            nowMs = timing.monotonicMs(),
        )
        statusTicks += 1
        lastConnectionsOut = event.connectionsOut
        if (statusTicks % STATUS_LOG_EVERY == 0) {
            LerNetLog.i(
                TAG,
                "status up=${rate.uplinkBps}B/s down=${rate.downlinkBps}B/s " +
                    "upTotal=${event.uplinkTotal} downTotal=${event.downlinkTotal} " +
                    "conns=${event.connectionsOut} dnsOk=$dnsOkInWindow " +
                    "libboxUp=${event.uplinkBps} libboxDown=${event.downlinkBps}",
            )
        }
        owner.checks.probeSchedule?.let { schedule ->
            val replies = if (connectionFeedSeen) proxiedReplies.total else event.downlinkTotal
            val sent = if (connectionFeedSeen) proxiedReplies.uplinkTotal else event.uplinkTotal
            if (!liveFeed.recovering.value) synchronized(schedule) { schedule.onTraffic(elapsedMs, sent, replies) }
        }
        if (shownReplies != null) shownReplies = liveReplies.reading(timing.monotonicMs())
        owner.dispatchLocked(
            PolicyEvent.EngineStatus(
                uplinkBps = rate.uplinkBps,
                downlinkBps = rate.downlinkBps,
                uplinkTotal = event.uplinkTotal,
                downlinkTotal = event.downlinkTotal,
                connectionsOut = event.connectionsOut,
                dnsOk = dnsOkSession,
                proxiedReplies = if (connectionFeedSeen) proxiedReplies.total else null,
            ),
        )
    }

    private fun noteBlocking(sign: BlockingSign?) {
        sign ?: return
        val state = owner.published.value.state
        if (state != ConnectionState.CONNECTED &&
            state != ConnectionState.CONNECTING &&
            state != ConnectionState.RECONNECTING
        ) {
            return
        }
        LerNetLog.w(TAG, "blocking suspected: $sign")
        owner.dispatchLocked(PolicyEvent.EngineFailed(ConnectionCause.BlockingSuspected(sign)))
    }

    fun markDnsOk(detail: String) {
        dnsOkInWindow = true
        dnsOkSession = true
        dnsHealth.onDnsOk()
        LerNetLog.i(TAG, detail)
        owner.dispatchLocked(PolicyEvent.DnsPathOk)
    }

    fun armDnsHealth() {
        dnsHealthJob?.cancel()
        dnsHealthJob = scope.launch {
            while (true) {
                delay(dnsHealth.deadlineMs)
                if (owner.published.value.state != ConnectionState.CONNECTED) {
                    return@launch
                }
                val phase = dnsHealth.phase
                val held = dnsHealth.onDeadline() == DnsHealthAction.Hold
                // Never a restart. Only real DNS failures after a working start ask for a tunnel check;
                // no DNS at all (idle phone, screen off) proves nothing.
                if (!held && phase == DnsHealthPhase.RecoveringFromFail) {
                    CrashTrail.mark("dns health hint phase=$phase")
                    LerNetLog.w(TAG, "dns health: dns failed and no dns query ok for ${dnsHealth.deadlineMs}ms: asking for a tunnel check")
                    owner.dispatch(PolicyEvent.DnsHealthTimeout)
                }
            }
        }
    }

    fun armTrafficWatch() {
        healthJob?.cancel()
        healthJob = scope.launch {
            while (true) {
                val timeoutMs = owner.policy.machine.reconnect.watchdogWindowMs(watchdogMisses)
                delay(timeoutMs)
                val snap = owner.published.value
                if (snap.state != ConnectionState.CONNECTED) {
                    return@launch
                }
                if (!settleQuietWindow(timeoutMs)) return@launch
            }
        }
    }

    private suspend fun settleQuietWindow(timeoutMs: Long): Boolean = owner.mutex.withLock {
        val snap = owner.published.value
        if (!owner.native.ready || snap.state != ConnectionState.CONNECTED) return@withLock false
        // Missing telemetry, an offline device and an idle handset warrant no network traffic.
        if (snap.restoringCounters || liveFeed.recovering.value || !owner.underlayAvailable()) return@withLock true
        val grew = byteGrowth.observed(
            uplinkBps = snap.uplinkBps,
            downlinkBps = snap.downlinkBps,
            uplinkTotal = snap.uplinkTotal,
            downlinkTotal = snap.downlinkTotal,
        )
        val deadline = sawDeadline
        sawDeadline = false
        val dnsOk = dnsOkInWindow
        dnsOkInWindow = false
        if (grew) {
            watchdogMisses = 0
            return@withLock true
        }
        val delayed = liveReplies.reading(timing.monotonicMs()).delayed
        val pending = deadline || if (connectionFeedSeen) delayed > 0 else lastConnectionsOut > 0
        if (!pending) {
            watchdogMisses = 0
            return@withLock true
        }
        // Use the budgeted tunnel check. A separate direct socket here would neither prove the
        // tunnel works nor respect its cooldown, and a late answer could belong to another path.
        watchdogMisses += 1
        LerNetLog.w(TAG, "watchdog: no growth for ${timeoutMs}ms, late=$delayed deadline=$deadline dnsOk=$dnsOk")
        if (!dnsOk || owner.checks.probeSchedule != null) owner.dispatchLocked(PolicyEvent.WatchdogMiss)
        true
    }

    fun resetReplyEvidence() {
        liveReplies.rebase()
        shownReplies = null
        if (isSilence(channel)) channel = if (owner.hops.reachable) ChannelHealth.HOP_UP else ChannelHealth.UNKNOWN
    }

    private fun noteTunnelSilence(baseline: Boolean) {
        // A callback is only a delta. A direct download, an empty reset or NEW+CLOSED in one
        // callback must not erase a sibling, leave a phantom wait, or count one stream twice.
        val open = liveFeed.rows.value.filter { it.usesPrimary(owner.installed.proxyTag) }
        val reading = liveReplies.observe(open, timing.monotonicMs(), baseline)
        shownReplies = reading
        channel = when {
            reading.unanswered == 0 && !isSilence(channel) -> channel
            reading.unanswered == 0 -> if (owner.hops.reachable) ChannelHealth.HOP_UP else ChannelHealth.UNKNOWN
            reading.unanswered == reading.active -> ChannelHealth.TUNNEL_DEAD
            else -> ChannelHealth.PIPE_SILENT
        }
        owner.published.update {
            it.copy(
                channel = channel, liveReplies = reading,
                pipeSilentCount = reading.unanswered, pipeTunnelCount = reading.active,
            )
        }
        owner.recordSession()
    }

    private fun isSilence(health: ChannelHealth): Boolean =
        health == ChannelHealth.PIPE_SILENT || health == ChannelHealth.TUNNEL_DEAD
}
