package app.lernet.desktop

import app.lernet.engine.policy.BackupRotation
import app.lernet.engine.policy.QuickReading
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.site.SiteProbeTraffic
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Controller actions with side effects outside the reader. Only the monitor owns the per-frame counters. */
internal class DesktopMonitorEvents(
    val scanLink: (Long, Boolean) -> Boolean,
    val started: (WindowsSimpleConnection) -> Unit,
    val failed: (WindowsSimpleConnection, TunnelSnapshot) -> Unit,
    val sampleBackup: (WindowsSimpleConnection) -> Unit,
    val updateTraffic: () -> Unit,
)

internal class DesktopMonitor(
    private val session: DesktopSession,
    private val runtime: WindowsRuntime,
    private val trafficLog: DesktopLiveTraffic,
    private val paths: DesktopPathChecks,
    private val events: DesktopMonitorEvents,
) {
    private val state = session.state
    private val tunnel = session.tunnel
    private val checks = session.checks
    private var lastStatus = TunnelStatus.STOPPED
    private var lastNativeAttempt = -1L
    private var handledFailureAttempt = -1L
    private var lastNetworkScanAt: Long? = null
    private var nextBackupAt = 0L

    fun run() {
        while (session.open) {
            val accepted = poll()
            if (accepted) events.updateTraffic()
            try {
                Thread.sleep(if (accepted) 1_200 else 100)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
        }
    }

    /** Re-read promptly if a concurrent launch retired the sample during an OS or HTTP read. */
    private fun poll(): Boolean {
        val observed = tunnel.state.value
        val sample = synchronized(session.lock) {
            session.active?.takeIf {
                it.nativeAttempt == observed.attemptId && it.intentGeneration == session.generation.get()
            }
        }
        val running = observed.status == TunnelStatus.RUNNING
        val moved = scanNetwork(running)
        if (running && sample != null) {
            if (!runningFrame(sample, observed, moved)) return false
        } else if (!idleFrame(observed, sample)) {
            return false
        }
        lastNativeAttempt = observed.attemptId
        lastStatus = observed.status
        return true
    }

    private fun scanNetwork(running: Boolean): Boolean {
        if (!running && !session.desired) return false
        val now = checks.elapsedMs()
        if (lastNetworkScanAt?.let { now - it < 3_000 } == true) return false
        lastNetworkScanAt = now
        return events.scanLink(System.currentTimeMillis(), running)
    }

    private fun idleFrame(observed: TunnelSnapshot, sample: WindowsSimpleConnection?): Boolean = synchronized(session.lock) {
        // A slow adapter read can outlive Stop and the next launch.
        if (tunnel.state.value != observed) return false
        if (observed.status != TunnelStatus.RUNNING) {
            paths.detach()
            trafficLog.sessionTrail.record(state.value.vpnStatus(observed), null)
        }
        if (trafficLog.diagnostics.value != CoreDiagnostics()) trafficLog.endObservation()
        if (observed.status == TunnelStatus.FAILED && sample != null && observed.attemptId != handledFailureAttempt) {
            handledFailureAttempt = observed.attemptId
            events.failed(sample, observed)
        }
        if (observed.status == TunnelStatus.STOPPED && lastStatus != TunnelStatus.STOPPED) {
            session.shelf.mutable.update {
                it.copy(healthMessage = "", reachability = TunnelReachability.UNCHECKED, tunnelLatencyMs = null, tried = null)
            }
        }
        true
    }

    private fun read(sample: WindowsSimpleConnection): CoreDiagnostics = runCatching {
        val activeTag = sample.profile?.selectedOutbound?.tag
        val received = runtime.readDiagnostics()
        received.copy(
            connections = received.connections
                .filterNot { SiteProbeTraffic.isConnection(it.inbound, chain = it.chains) }
                .map { it.atLaunch(sample, activeTag) }
        )
    }.getOrElse { CoreDiagnostics(error = "Нет данных от ядра") }

    private fun runningFrame(sample: WindowsSimpleConnection, observed: TunnelSnapshot, moved: Boolean): Boolean {
        val polled = read(sample)
        val now = checks.elapsedMs()
        val network = synchronized(session.lock) {
            if (!session.ownsLaunch(sample)) return false
            val starting = lastStatus != TunnelStatus.RUNNING || lastNativeAttempt != sample.nativeAttempt
            if (starting) events.started(sample)
            trafficLog.publish(polled, sample, observed)
            paths.observe(sample, polled, starting, moved, now)
            if (nextBackupAt == 0L) nextBackupAt = now + BackupRotation.nextDelayMs()
            if (!state.value.waitingForNetwork && now >= nextBackupAt) {
                nextBackupAt = now + BackupRotation.nextDelayMs()
                events.sampleBackup(sample)
            }
            session.measurements.generation
        }
        if (paths.poll(sample, network, now)) lastNetworkScanAt = null
        publishQuickStatus(sample)
        return true
    }

    private fun publishQuickStatus(sample: WindowsSimpleConnection) {
        val quick = sample.launch.quick?.takeIf { it.result.isActive } ?: return
        synchronized(session.lock) {
            if (!session.ownsLaunch(sample)) return
            val ui = state.value
            val held = ui.vpnStatus(tunnel.state.value)
            if (held in setOf(
                    VpnStatus.WAITING_NETWORK, VpnStatus.NO_CONFIG, VpnStatus.RESERVE_WAIT,
                    VpnStatus.ALL_SILENT, VpnStatus.JAMMED
                )
            ) {
                quick.observe(QuickReading(sample.profileId, held))
            }
        }
    }
}
