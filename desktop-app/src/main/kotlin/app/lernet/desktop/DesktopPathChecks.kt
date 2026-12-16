package app.lernet.desktop

import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.engine.policy.BlockingDetector
import app.lernet.engine.policy.FlowSample
import app.lernet.engine.policy.HealthReply
import app.lernet.engine.policy.LinkDecision
import app.lernet.engine.policy.LinkFailure
import app.lernet.engine.policy.LinkJudge
import app.lernet.engine.policy.LivePathCheck
import app.lernet.engine.policy.ProxiedTraffic
import app.lernet.engine.policy.QuickReading
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnStatus
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Run only on a due signal. The reader owns the schedule and never waits on the worker's HTTP request. */
internal class DesktopPathChecks(
    private val liveSession: DesktopSession,
    private val runtime: WindowsRuntime,
    private val hints: DesktopTrafficHints,
    private val silentRounds: AtomicInteger,
    private val onConfigWorks: (String) -> Unit,
    private val reportFailure: (WindowsSimpleConnection, LinkFailure, String, Long) -> Unit,
) : AutoCloseable {
    private val connectLock = liveSession.lock
    private val tunnel = liveSession.tunnel
    private val state = liveSession.state
    private val checks = liveSession.checks
    private val mutable = liveSession.shelf.mutable
    private val pathCheck = LivePathCheck()
    private val pathWorker = WindowsProbeWorker()
    private val holdRequest = AtomicLong(-1L)
    private var schedule = TunnelProbeSchedule()
    private val traffic = ProxiedTraffic()
    private var lastCheckNetwork = -1L
    private var lastReplies = 0L

    val pathReading = pathCheck.reading
    fun checkPathNow() {
        if (tunnel.state.value.status == TunnelStatus.RUNNING && !state.value.waitingForNetwork) pathCheck.request()
    }

    fun hold(delay: Long) = holdRequest.set(delay)

    fun detach() {
        pathWorker.cancel()
        pathCheck.attach(null)
    }

    fun invalidate(available: Boolean = false) {
        pathWorker.cancel()
        holdRequest.set(-1L)
        WindowsTunnelHealth.cancelActive()
        if (!available) pathCheck.attach(null)
        hints.reset()
    }

    private fun begin(now: Long) {
        pathWorker.cancel()
        holdRequest.set(-1L)
        schedule = checks.probeScheduleFactory().also { it.onStart(now) }
        pathCheck.attach(schedule.takeUnless { state.value.waitingForNetwork })
        traffic.clear()
        lastReplies = traffic.replies
        hints.reset()
        mutable.update {
            it.copy(
                message = "",
                healthMessage = "Проверяем соединение",
                reachability = TunnelReachability.UNCHECKED,
                tunnelLatencyMs = null
            )
        }
    }

    /** Called under the session lock, before completing checks so fresh user replies can supersede them. */
    fun observe(sample: WindowsSimpleConnection, polled: CoreDiagnostics, starting: Boolean, moved: Boolean, now: Long) {
        if (starting) begin(now)
        val network = liveSession.measurements.generation
        val online = !state.value.waitingForNetwork
        val networkMoved = moved || !starting && lastCheckNetwork != network
        lastCheckNetwork = network
        val flows = polled.takeIf { it.error.isEmpty() }?.let { samples(it, sample) }
        if (flows != null) {
            traffic.observe(flows, baseline = networkMoved || !online)
            schedule.onTraffic(now, traffic.uplink, traffic.replies)
        } else {
            traffic.interrupt()
            schedule.onFeedInterrupted()
        }
        hints.observe(online, flows)?.let { sign ->
            tunnel.logDiagnostic(BlockingDetector.message(sign))
            if (liveSession.desired) schedule.onHint(now)
        }
        holdRequest.getAndSet(-1L).takeIf { it >= 0L }?.let { schedule.planHold(now, it) }
        if (networkMoved) {
            pathWorker.cancel()
            lastReplies = traffic.replies
            schedule.onNetworkChanged(now)
            pathCheck.attach(schedule.takeIf { online })
        }
        observeReplies(sample, now, online)
    }

    private fun samples(polled: CoreDiagnostics, sample: WindowsSimpleConnection) =
        polled.connections.map { row ->
            // A check's own TCP/TLS exchange is not independent proof of a user's request.
            val control = sample.healthHost?.equals(row.host.removeSuffix("."), ignoreCase = true) == true
            FlowSample(row.id, row.primaryViaVpn && !control, row.upload, row.download, row.active, row.startedAt)
        }

    private fun observeReplies(sample: WindowsSimpleConnection, now: Long, online: Boolean) {
        if (!online) {
            lastReplies = traffic.replies
            mutable.update {
                it.copy(
                    healthMessage = LinkJudge.message(LinkDecision.WAIT_FOR_NETWORK),
                    reachability = TunnelReachability.UNCHECKED, tunnelLatencyMs = null
                )
            }
        }
        // Replies through the VPN exit: the config works, whatever was suspected (same as Android).
        if (online && traffic.replies > lastReplies) {
            lastReplies = traffic.replies
            schedule.onPrimaryReply(now)
            if (state.value.reachability != TunnelReachability.VERIFIED || silentRounds.get() > 0 || state.value.hold != null) {
                recordHealth(sample, TunnelReachability.VERIFIED, "Получен ответ через VPN")
            }
        }
    }

    /** Return true when the adapter must be re-read before accepting more evidence. */
    fun poll(sample: WindowsSimpleConnection, network: Long, now: Long): Boolean {
        val finished = pathWorker.take(sample, network)
        val interrupted = finished != null && (finished == WindowsProbeWorker.Interrupted || !liveSession.stillOnLink())
        synchronized(connectLock) {
            if (!liveSession.ownsPath(sample, network)) return false
            if (interrupted) {
                schedule.onNetworkChanged(now)
                pathCheck.attach(schedule)
            } else if (finished != null) {
                complete(sample, network, finished)
            }
            if (!pathWorker.busy) startDue(sample, network, now)
        }
        return interrupted
    }

    private fun startDue(sample: WindowsSimpleConnection, network: Long, now: Long) {
        val due = pathCheck.takeDue(schedule, now) ?: return
        val profile = sample.profile
        when {
            !liveSession.takeActiveBudget() -> {
                val wait = liveSession.activeBudgetWait().coerceAtLeast(1_200L)
                sample.launch.quick?.deferred(wait)
                pathCheck.deferred(schedule, due, now, wait)
            }
            profile?.selectedOutbound?.tag == null -> {
                schedule.onResult(now, ok = true)
                pathCheck.attach(null)
            }
            !startProbe(sample, network, profile) -> pathCheck.deferred(schedule, due, now, 1_200L)
        }
    }

    private fun startProbe(sample: WindowsSimpleConnection, network: Long, profile: StoredProfile): Boolean {
        val check = liveSession.beginCheck(profile)
        val proxy = state.value.localProxy
        return pathWorker.start(sample, network) {
            if (!liveSession.ownsPath(sample, network)) return@start WindowsProbeWorker.Interrupted
            val health = try {
                checks.measureTunnel(sample.desiredSnapshot.healthUrl, sample.mode, proxy)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return@start WindowsProbeWorker.Interrupted
            } catch (_: Exception) {
                TunnelHealthResult(error = "Не удалось выполнить проверку")
            }
            WindowsProbeWorker.Path(health, check, System.currentTimeMillis())
        }
    }

    private fun complete(sample: WindowsSimpleConnection, network: Long, result: WindowsProbeWorker.Result) {
        when (result) {
            is WindowsProbeWorker.Path -> completePath(sample, network, result)
            is WindowsProbeWorker.Node -> completeNode(sample, result)
            WindowsProbeWorker.Interrupted -> Unit
        }
    }

    private fun completeNode(sample: WindowsSimpleConnection, result: WindowsProbeWorker.Node) {
        if (result.proof != liveSession.proof.get()) return
        val message = if (result.reachable) {
            "Узел отвечает, но путь Windows через VPN не работает"
        } else {
            "Трафик через VPN не проходит"
        }
        val detail = "$message · ${result.error}"
        mutable.update { it.copy(healthMessage = detail) }
        val failure = if (result.reachable) LinkFailure.ENGINE_ERROR else LinkFailure.TUNNEL_DEAD
        reportFailure(sample, failure, detail, result.proof)
    }

    private fun completePath(sample: WindowsSimpleConnection, network: Long, result: WindowsProbeWorker.Path) {
        val health = result.response
        val verdict = health.updateSchedule(schedule, checks.elapsedMs())
        pathCheck.complete(schedule, result.atMs, health.latencyMs, health.routeConflict, health.httpStatus)
        when {
            verdict == TunnelProbeSchedule.Verdict.TRAFFIC -> {
                tunnel.logDiagnostic("Адрес проверки недоступен. Через основной выход получены ответы.")
            }
            health.routeConflict -> recordHealth(sample, TunnelReachability.NO_REPLY, health.error)
            health.latencyMs != null -> {
                result.reading?.let { liveSession.measurements.path(it, health.latencyMs, result.atMs) }
                recordHealth(
                    sample, TunnelReachability.VERIFIED,
                    HealthReply(health.latencyMs, health.httpStatus).detail, health.latencyMs
                )
            }
            verdict == TunnelProbeSchedule.Verdict.FAILED -> {
                result.reading?.let { liveSession.measurements.path(it, null, result.atMs) }
                recordHealth(sample, TunnelReachability.NO_REPLY, health.error)
                confirmFailure(sample, network, health.error)
            }
            else -> recordHealth(sample, TunnelReachability.RETRYING, health.error)
        }
    }

    private fun confirmFailure(sample: WindowsSimpleConnection, network: Long, detail: String) {
        val tag = sample.profile?.selectedOutbound?.tag
        val proof = liveSession.proof.get()
        if (tag == null || !liveSession.takeActiveBudget()) {
            // The primary may be out of slots. A backup has an independent budget.
            reportFailure(sample, LinkFailure.TUNNEL_DEAD, detail, proof)
            return
        }
        pathWorker.start(sample, network) {
            if (!liveSession.ownsPath(sample, network) || proof != liveSession.proof.get()) {
                return@start WindowsProbeWorker.Interrupted
            }
            val alive = try {
                runtime.coreApi.delay(
                    tag, sample.desiredSnapshot.healthUrl, TunnelProbeSchedule.CHECK_TIMEOUT_MS.toInt()
                )
                true
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return@start WindowsProbeWorker.Interrupted
            } catch (_: Exception) {
                false
            }
            WindowsProbeWorker.Node(alive, detail, proof)
        }
    }

    private fun recordHealth(
        connection: WindowsSimpleConnection,
        evidence: TunnelReachability,
        detail: String,
        latency: Long? = null
    ) = synchronized(connectLock) {
        if (!liveSession.wants(connection.intentGeneration) || tunnel.captureRunningLaunch() !== connection.launch) {
            return@synchronized
        }
        if (state.value.reachability != evidence) {
            tunnel.logDiagnostic(
                DiagnosticJournal.wire(
                    DiagEvent.PROBE_RESULT, DiagKind.EDGE,
                    "stage" to "tunnel", "outcome" to evidence.name.lowercase(), "session" to connection.intentGeneration.toString()
                )
            )
        }
        if (evidence == TunnelReachability.VERIFIED) {
            liveSession.proof.incrementAndGet()
            onConfigWorks(connection.profileId)
        }
        mutable.update {
            it.copy(
                reachability = evidence, healthMessage = detail, tunnelLatencyMs = latency,
                tried = it.tried.takeUnless { evidence == TunnelReachability.VERIFIED }
            )
        }
        connection.launch.quick?.observe(QuickReading(connection.profileId, VpnStatus.running(evidence), detail))
        Unit
    }

    override fun close() = pathWorker.close()
}
