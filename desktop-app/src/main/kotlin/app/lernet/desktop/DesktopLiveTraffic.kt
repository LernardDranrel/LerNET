package app.lernet.desktop

import app.lernet.engine.boost.BoostOmissions
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.boost.BoostTraffic
import app.lernet.engine.boost.BoostTrafficWindow
import app.lernet.engine.policy.SessionTrail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Observations belong to one accepted native frame. A failed poll ends observation without inferring a close. */
internal class DesktopLiveTraffic(
    private val liveSession: DesktopSession,
    private val boostScope: CoroutineScope,
) {
    private val connectLock = liveSession.lock
    private val state = liveSession.state
    private val mutableDiagnostics = MutableStateFlow(CoreDiagnostics())
    val diagnostics: StateFlow<CoreDiagnostics> = mutableDiagnostics
    internal val sessionTrail = SessionTrail()
    private val observedConnections = LinkedHashMap<String, LiveConnection>()
    private val mutableHistory = MutableStateFlow<List<LiveConnection>>(emptyList())
    val history: StateFlow<List<LiveConnection>> = mutableHistory
    val boostTraffic = BoostTrafficWindow()

    fun publish(polled: CoreDiagnostics, sample: WindowsSimpleConnection, observedTunnel: TunnelSnapshot) {
        mutableDiagnostics.value = polled
        val counters = polled.takeIf { it.error.isEmpty() }
        if (counters != null) {
            recordConnections(polled.connections, sample.boost)
        } else {
            boostTraffic.interrupt()
            sessionTrail.interruptSample()
            endObservation(clearDiagnostics = false)
        }
        sessionTrail.record(
            state.value.vpnStatus(observedTunnel), sample.profileId, sample.nativeAttempt,
            counters?.uploadTotal, counters?.downloadTotal, sample.meterName
        )
    }

    /** Called under connectLock. Losing a core is not a CLOSED event from a connection. */
    fun endObservation(clearDiagnostics: Boolean = true) {
        if (clearDiagnostics) mutableDiagnostics.value = CoreDiagnostics()
        if (observedConnections.values.none { it.active }) return
        observedConnections.replaceAll { _, row ->
            if (row.active) row.copy(active = false, observationEnded = true) else row
        }
        mutableHistory.value = observedConnections.values.sortedByDescending { it.lastSeenAt }
    }

    fun clear(closed: Set<LiveConnection> = mutableHistory.value.filterNot { it.active }.toSet()) {
        boostScope.launch {
            synchronized(connectLock) {
                observedConnections.entries.removeIf { !it.value.active && it.value in closed }
                mutableHistory.value = observedConnections.values.sortedByDescending { it.lastSeenAt }
            }
        }
    }

    private fun recordConnections(active: List<LiveConnection>, plan: BoostPlan?) {
        val now = System.currentTimeMillis()
        if (plan?.automatic != null && liveSession.boostPauseReason(plan) == null && liveSession.boostNetwork != null) {
            val omitted = BoostOmissions(now)
            boostTraffic.snapshot(
                active.mapNotNull { flow ->
                    BoostTraffic.userHttps(
                        flow.id, BoostTraffic.Route(flow.host, flow.port, flow.network, flow.inbound, flow.chains.singleOrNull()),
                        flow.startedAt, null, flow.upload, flow.download, omitted
                    )
                },
                now, omitted
            )
        } else {
            boostTraffic.clear()
            boostTraffic.snapshot(emptyList(), now)
        }
        val activeIds = active.mapTo(HashSet()) { it.id }
        observedConnections.replaceAll { id, row -> if (id in activeIds) row else row.copy(active = false) }
        active.forEach { row ->
            if (row.id.isNotBlank()) {
                observedConnections.remove(row.id)
                observedConnections[row.id] = row.copy(lastSeenAt = now)
            }
        }
        while (observedConnections.size > 500) {
            observedConnections.remove(observedConnections.keys.first())
        }
        mutableHistory.value = observedConnections.values.sortedByDescending { it.lastSeenAt }
    }
}
