package app.lernet.desktop

import app.lernet.engine.policy.BackupHealth
import app.lernet.engine.policy.BackupRotation
import app.lernet.engine.policy.LinkCheck
import app.lernet.engine.text.HomeWords
import java.util.concurrent.ExecutorService
import kotlinx.coroutines.launch

/**
 * Manual checks run on the same single worker as the backup sampler. Capture the user's selection
 * before enqueueing and reject late replies after any change of launch, network or cassette.
 */
internal class DesktopProbes(
    private val session: DesktopSession,
    private val files: DesktopCoreFiles,
    private val worker: ExecutorService,
) {
    private val tickets = DesktopProbeTickets(session)
    private val shelf = session.shelf
    private val state = session.state
    private val tunnel = session.tunnel

    fun check(profileIds: Collection<String>) = Batch(null).queue(profileIds)

    fun full(request: WindowsSelection) {
        if (canDiagnose(request)) {
            Batch(request).queue(listOf(request.profile.id))
        } else {
            shelf.showMessage("Сеанс или кассета изменились. Откройте полную проверку заново.")
        }
    }

    private fun canDiagnose(request: WindowsSelection) = session.open &&
        !request.active &&
        request.profile.id == request.before.selectedProfileId &&
        session.choiceCurrent(request) &&
        !tunnel.hasOwnedProcess()

    private inner class Batch(private val full: WindowsSelection?) {
        val saved = full?.before ?: state.value.saved
        private val intent = session.generation.get()
        val network = session.measurements.generation
        private val shown = tunnel.state.value
        val launch = session.running()
        private val running = shown.status == TunnelStatus.RUNNING
        private val intensity = if (full == null) LinkCheck.Intensity.GENTLE else LinkCheck.Intensity.FULL

        private fun sameSession(): Boolean {
            val current = tunnel.state.value
            if (!session.open || state.value.waitingForNetwork) return false
            if (intent != session.generation.get() || network != session.measurements.generation) return false
            if (current.attemptId != shown.attemptId || current.status != shown.status) return false
            return !running || launch != null && !state.value.changingConnection && session.ownsPath(launch, network)
        }

        fun valid() = sameSession() && (full == null || canDiagnose(full))

        fun queue(ids: Collection<String>) {
            val profiles = saved.profiles.filter { it.id in ids }
            if (profiles.isEmpty()) return
            val pending = synchronized(shelf) {
                if (saved != state.value.saved || !session.open) return
                if (full != null && state.value.probes[full.profile.id]?.checking == true) return
                profiles.map { profile ->
                    val active = profile.id == launch?.profileId
                    val plan = LinkCheck.plan(active, running, intensity)
                    val ticket = tickets.reserve(profile, full != null || active)
                    Request(this, profile, plan, ticket)
                }
            }
            worker.submit {
                try {
                    pending.forEachIndexed { index, request ->
                        if (!request.requested()) return@forEachIndexed
                        if (index > 0) Thread.sleep(BackupRotation.buttonGapMs())
                        request.run()
                    }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }
    }

    private inner class Request(
        private val batch: Batch,
        private val profile: StoredProfile,
        private val plan: LinkCheck.Plan,
        private val ticket: Long,
    ) {
        private val id = profile.id
        private val protocol = EndpointProbe.protocol(profile)
        private val key get() = profile.handshakeKey()

        fun requested() = tickets.requested(id, ticket)
        private fun show(probe: ProbeResult) = tickets.show(id, ticket, probe)

        private fun valid(): Boolean {
            if (!requested()) return false
            if (batch.valid()) return true
            show(ProbeResult(message = "Сеанс или кассета изменились · повторите проверку", interrupted = true))
            return false
        }

        fun run() {
            if (!valid()) return
            show(
                ProbeResult(
                    message = "Проверяем…", checking = true,
                    tunnelMessage = ProbeResult.WAITING, serverProtocol = protocol,
                    latencyIsEndToEnd = plan == LinkCheck.Plan.RUNNING_VPN || plan == LinkCheck.Plan.DIAGNOSTIC,
                    directCheckUnavailable = !EndpointProbe.isTcp(profile),
                )
            )
            when (plan) {
                LinkCheck.Plan.RUNNING_VPN -> probeRunning()
                LinkCheck.Plan.DIAGNOSTIC -> diagnose()
                LinkCheck.Plan.ON_CONNECT, LinkCheck.Plan.ON_SWITCH -> direct()
            }
        }

        private fun diagnose() {
            if (!tickets.awaitBudget(id, ticket, key, ::valid) || !valid()) return
            val check = session.beginCheck(profile)
            val result = files.diagnose(profile, batch.saved)
            if (!valid()) return
            check?.let { session.measurements.path(it, result.latencyMs, System.currentTimeMillis()) }
            show(
                ProbeResult(
                    latencyIsEndToEnd = true,
                    latencyMs = result.latencyMs,
                    noResponse = result.latencyMs == null,
                    message = if (result.latencyMs != null) "Сервер отвечает" else result.message,
                    tunnelLatencyMs = result.latencyMs,
                    tunnelMessage = if (result.latencyMs != null) {
                        "Полная проверка · работает"
                    } else {
                        result.message.ifBlank {
                            "Полная проверка не удалась"
                        }
                    },
                    serverProtocol = protocol,
                    diagnostic = true,
                )
            )
        }

        private fun matches(launch: WindowsSimpleConnection): Boolean {
            val installed = launch.desiredSnapshot.profiles.firstOrNull { it.id == launch.profileId } ?: return false
            return installed.id == id && installed.sameEndpoint(profile)
        }

        private fun interrupted() = show(ProbeResult(message = HomeWords.PATH_CHANGED, interrupted = true))

        private fun probeRunning() {
            val launch = batch.launch?.takeIf(::matches) ?: return interrupted()
            fun current() = requested() && batch.valid() && session.ownsPath(launch, batch.network)
            if (!tickets.awaitBudget(id, ticket, key, ::current) || !current() || !session.stillOnLink()) return interrupted()
            val check = session.beginCheck(profile)
            val health = measure(launch) ?: return interrupted()
            if (!current() || !session.stillOnLink()) return interrupted()
            synchronized(session.lock) {
                if (current()) {
                    if (!health.routeConflict) check?.let { session.measurements.path(it, health.latencyMs, System.currentTimeMillis()) }
                    show(health.reading(launch))
                } else {
                    interrupted()
                }
            }
        }

        private fun measure(launch: WindowsSimpleConnection): TunnelHealthResult? = try {
            session.checks.measureTunnel(launch.desiredSnapshot.healthUrl, launch.mode, state.value.localProxy)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } catch (_: Exception) {
            null
        }

        private fun TunnelHealthResult.reading(launch: WindowsSimpleConnection) =
            ProbeResult(
                liveAttempt = launch.nativeAttempt, latencyIsEndToEnd = true,
                latencyMs = latencyMs, message = "Подключён сейчас",
                noResponse = !routeConflict && latencyMs == null,
                tunnelLatencyMs = latencyMs,
                tunnelMessage = if (latencyMs != null) {
                    httpStatus?.let { "Выход отвечает · HTTP $it" } ?: "Работает"
                } else {
                    error.ifBlank { "Не удалось проверить выход" }
                },
                serverProtocol = protocol,
            )

        private fun direct() {
            val later = LinkCheck.notMeasured(plan).orEmpty()
            if (!EndpointProbe.isTcp(profile)) {
                show(
                    ProbeResult(
                        message = "UDP-конфиг заранее не проверить", tunnelMessage = later, serverProtocol = protocol,
                        directCheckUnavailable = true,
                    )
                )
                return
            }
            if (!tickets.awaitBudget(id, ticket, key, ::valid)) return
            val check = session.beginCheck(profile)
            val tcp = EndpointProbe.check(profile, timeoutMs = LinkCheck.TIMEOUT_MS, tlsHandshake = false)
            if (!valid()) return
            if (check != null && (tcp.latencyMs != null || tcp.noResponse)) {
                val health = BackupHealth(tcp.latencyMs != null, tcp.latencyMs, System.currentTimeMillis(), false)
                session.measurements.server(check, health)
            }
            show(tcp.copy(tunnelMessage = later))
        }
    }
}
