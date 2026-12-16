package app.lernet.desktop

import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.policy.LinkDecision
import app.lernet.engine.policy.LinkJudge
import app.lernet.engine.policy.TunnelReachability
import java.util.Locale
import kotlinx.coroutines.flow.update

/** Invalidate all evidence tied to the old physical interface in the same session transaction. */
internal class DesktopNetworkChanges(
    private val liveSession: DesktopSession,
    private val paths: DesktopPathChecks,
    private val backups: DesktopBackups,
    private val retry: DesktopRetry,
    private val trafficLog: DesktopLiveTraffic,
    private val tracer: WindowsTracer,
    private val updateAppTraffic: (Boolean) -> Unit,
) {
    private val connectLock = liveSession.lock
    private val shelf = liveSession.shelf
    private val mutable = shelf.mutable
    private val checks = liveSession.checks
    private val tunnel = liveSession.tunnel
    private val state = liveSession.state

    fun scanLink(now: Long, running: Boolean): Boolean {
        val ticket = liveSession.generation.get()
        val observed = runCatching { checks.networkSignature() }.getOrNull() ?: return false
        // A virtual switch can remain up when the physical adapter is gone. Check again
        // even if the machine gets the same IP address when the cable is plugged back in.
        val link = if (state.value.waitingForNetwork && observed.isNotBlank() && checks.physicalConnected() == false) "" else observed
        return synchronized(connectLock) {
            if (!liveSession.wants(ticket)) return@synchronized false
            val previous = liveSession.currentLink
            if (previous == link && state.value.waitingForNetwork == link.isBlank()) return@synchronized false
            liveSession.currentLink = link
            liveSession.boostNetwork = link.takeIf(String::isNotBlank)?.let {
                val identity = BoostNetwork.identify(it, "Сеть Windows")
                identity.copy(label = "Сеть Windows · ${identity.id.take(6).uppercase(Locale.ROOT)}")
            }
            if (previous == null && link.isNotBlank() && !state.value.waitingForNetwork) return@synchronized false
            onNetworkChanged(now, running, link.isNotBlank())
            true
        }
    }

    fun pauseIfOffline(ticket: Long): Boolean {
        if (!liveSession.wants(ticket) || state.value.waitingForNetwork) return true
        if (checks.physicalConnected() != false) return false
        synchronized(connectLock) {
            if (liveSession.wants(ticket) && !state.value.waitingForNetwork) {
                liveSession.currentLink = ""
                liveSession.boostNetwork = null
                onNetworkChanged(System.currentTimeMillis(), tunnel.state.value.status == TunnelStatus.RUNNING, false)
            }
        }
        return true
    }

    /** Losing the network suspends checks and retries. Its return wakes the existing session. */
    private fun onNetworkChanged(now: Long, running: Boolean, available: Boolean) {
        updateAppTraffic(available)
        paths.invalidate(available)
        liveSession.networkChangedAt = checks.elapsedMs()
        tracer.networkChanged()
        if (available) retry.penalties.onNetworkChanged(now)
        liveSession.proof.incrementAndGet()
        liveSession.measurements.clear()
        trafficLog.boostTraffic.clear()
        trafficLog.sessionTrail.interruptSample(networkChanged = true)
        shelf.probeTickets.clear()
        backups.networkChanged()
        retry.silentRounds.set(0)
        mutable.update {
            it.copy(
                hold = null, reserveNotBeforeMs = null, waitingForNetwork = !available, probes = emptyMap(),
                reachability = TunnelReachability.UNCHECKED, tunnelLatencyMs = null, tried = null,
                healthMessage = if (available) "Сеть изменилась · проверяем VPN" else LinkJudge.message(LinkDecision.WAIT_FOR_NETWORK)
            )
        }
        if (available && !running) retry.networkReturned()
    }
}
