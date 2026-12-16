package app.lernet.engine

import app.lernet.engine.net.DialOnlyHopTracer
import app.lernet.engine.net.HopPath
import app.lernet.engine.net.HopStop
import app.lernet.engine.net.HopTracer
import app.lernet.engine.net.OutboundEndpoint
import app.lernet.engine.net.ProbeTransport
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Manual path to the configured endpoint. Preview results never inherit the live TCP dial. */
class ConnectionHops internal constructor(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val snapshot: MutableStateFlow<ConnectionSnapshot>,
    private val clock: () -> Long,
    private val endpoint: () -> OutboundEndpoint?,
) {
    @Volatile internal var reachable = false

    private var pathTraced: Boolean = false
    private var pathGeneration = 0L
    private var pathJob: Job? = null
    private val pathLock = Any()

    /** Production replaces this with the ICMP walk. Tests keep the single dial target. */
    var tracer: HopTracer = DialOnlyHopTracer

    /** Manual refresh of the Connect path. Not a per-row diagnostics traceroute. */
    fun refresh() {
        scheduleTrace()
    }

    /** Inspect the selected server without starting a VPN session. */
    fun preview(endpoint: OutboundEndpoint) {
        scheduleTrace(targetOverride = endpoint)
    }

    fun cancel() {
        synchronized(pathLock) {
            if (snapshot.value.hopRunning) invalidate()
        }
    }

    internal fun invalidate(issue: HopIssue = HopIssue.CANCELLED) = synchronized(pathLock) {
        pathGeneration++
        pathJob?.cancel()
        pathJob = null
        pathTraced = false
        snapshot.update {
            when {
                it.hopRunning -> it.copy(hopRunning = false, hopIssue = issue, hopFinishedAt = clock())
                it.hopChecked && issue == HopIssue.NETWORK_CHANGED -> it.copy(hopIssue = issue)
                else -> it
            }
        }
    }

    /** Always publish the requested host before a very fast Cancel can run. */
    private fun scheduleTrace(targetOverride: OutboundEndpoint? = null): Unit = synchronized(pathLock) {
        val target = targetOverride ?: endpoint() ?: return
        val live = targetOverride == null
        pathTraced = live
        val generation = ++pathGeneration
        pathJob?.cancel()
        rememberHops(emptyList(), running = true, host = target.host)
        pathJob = scope.launch(dispatcher) {
            Trace(generation, target, live).run()
        }
    }

    private inner class Trace(
        private val generation: Long,
        private val target: OutboundEndpoint,
        private val live: Boolean,
    ) {
        private fun dialOk() = live && reachable && target.transport == ProbeTransport.TCP

        suspend fun run() {
            try {
                val stops = tracer.traceLive(target, dialOk = ::dialOk) { partial ->
                    ifCurrent { rememberHops(partial, running = true, host = target.host) }
                }
                ifCurrent { finish(stops) }
            } catch (cancelled: CancellationException) {
                interrupted(HopIssue.CANCELLED)
                throw cancelled
            } catch (_: UnknownHostException) {
                interrupted(HopIssue.RESOLUTION_FAILED)
            } catch (_: Exception) {
                interrupted(HopIssue.UNAVAILABLE)
            }
        }

        private fun finish(stops: List<HopStop>) {
            val issue = when {
                stops.lastOrNull()?.unreachable == true -> HopIssue.UNREACHABLE
                stops.isEmpty() -> HopIssue.UNAVAILABLE
                else -> null
            }
            rememberHops(stops, running = false, host = target.host, issue = issue)
            completePathIfDialOk()
        }

        private fun interrupted(issue: HopIssue) = ifCurrent {
            pathTraced = false
            rememberHops(snapshot.value.hops, running = false, host = target.host, issue = issue)
        }

        private inline fun ifCurrent(action: () -> Unit) = synchronized(pathLock) {
            if (generation == pathGeneration) action()
        }
    }

    /** An independent TCP result may arrive after the last router or a timeout. Keep the trace timestamp. */
    internal fun completePathIfDialOk(): Unit = synchronized(pathLock) {
        val shown = snapshot.value
        if (!pathTraced || !reachable || shown.hopRunning || shown.hopIssue != null) return
        val host = endpoint()?.takeIf { it.transport == ProbeTransport.TCP }?.host ?: return
        if (!host.equals(shown.hopHost, ignoreCase = true) || !HopPath.needsTcpDestination(shown.hops)) return
        val destination = HopStop(address = host.removeSurrounding("[", "]"), country = null, timedOut = false, synthetic = true)
        snapshot.update { if (it.hops === shown.hops) it.copy(hops = it.hops + destination) else it }
    }

    private fun rememberHops(stops: List<HopStop>, running: Boolean, host: String, issue: HopIssue? = null) {
        val finished = if (running) null else clock()
        snapshot.update {
            it.copy(
                hops = stops,
                hopChecked = true,
                hopTimedOut = stops.any { stop -> stop.timedOut },
                hopRunning = running,
                hopHost = host,
                hopIssue = issue,
                hopFinishedAt = finished,
            )
        }
    }
}
