package app.lernet.ui.home

import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.net.AppTraffic
import app.lernet.engine.AppliedRoutes
import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionState
import app.lernet.engine.EngineCleanup
import app.lernet.engine.compile.LocalListeners
import app.lernet.engine.net.OutboundEndpoint
import app.lernet.engine.net.ProbeTransport
import app.lernet.engine.net.TunnelFirstBackupProbe
import app.lernet.engine.pathOrigin
import app.lernet.engine.policy.BackupRotation
import app.lernet.engine.policy.HandshakeKey
import app.lernet.engine.policy.LinkCheck
import app.lernet.vpn.AndroidProtectedDialer
import app.lernet.vpn.expert.ExpertVpnSession
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Queue all checks through one handshake budget. Published readings belong to one cassette and network. */
internal class HomeProbes(
    private val library: HomeLibrary,
    private val controller: ConnectionController,
    private val overlay: MutableStateFlow<HomeOverlay>,
    private val notices: SendChannel<String>,
    scope: CoroutineScope,
) {
    private val requestIds = AtomicLong()
    private val queue = Mutex()

    init {
        scope.launch {
            controller.snapshot.map { it.networkGeneration }.distinctUntilChanged().drop(1).collect {
                overlay.update { old -> old.copy(probes = emptyMap(), probeTargets = emptyMap()) }
            }
        }
        // A subscription refresh can reuse the same id with a different server. Revoke both
        // completed readings and queued checks, even when the previous cassette is later restored.
        scope.launch {
            library.monitor.inventory.map { it.latest?.profiles }.distinctUntilChanged().collect { rows ->
                if (rows == null || overlay.value.probeTargets.isEmpty()) return@collect
                val indexed = rows.associateBy { it.id }
                overlay.update { old ->
                    val retired = old.probeTargets.filter { (id, original) -> !original.sameProbeTarget(indexed[id]) }.keys
                    if (retired.isEmpty()) {
                        old
                    } else {
                        old.copy(
                            probes = old.probes - retired, probeTargets = old.probeTargets - retired
                        )
                    }
                }
            }
        }
    }

    suspend fun check(ids: List<String>, full: HomeIntent.ProbeProfileFull? = null) {
        if (!approved(full)) return changed()
        val batch = Batch(full)
        val profiles = library.repository.profiles.first().associateBy { it.id }
        if (full != null && full.profile != profiles[full.profile.id]) return changed()
        val unique = ids.distinct().mapNotNull(profiles::get)
        if (unique.isNotEmpty()) batch.run(unique)
    }

    private fun approved(full: HomeIntent.ProbeProfileFull?): Boolean = full == null ||
        !ExpertVpnSession.isOwned &&
        full.current(
            controller.intentEpoch, controller.snapshot.value,
            library.monitor.inventory.value.current?.profiles?.firstOrNull { it.id == full.profile.id },
            library.monitor.preferences.value.current,
        )

    private suspend fun changed() = notices.send(SOURCE_CHANGED)

    private class Tunnel(val latency: Result<Long>, val httpStatus: Int? = null)

    private inner class Batch(private val full: HomeIntent.ProbeProfileFull?) {
        private val requestId = requestIds.incrementAndGet()
        private val snapshot = controller.snapshot.value
        private val origin = snapshot.pathOrigin(controller.intentEpoch)
        private val binding = AppTraffic.bind()
        private val connected = snapshot.state == ConnectionState.CONNECTED
        private val liveId = snapshot.activeProfileId.takeIf { connected }
        private val intensity = if (full == null) LinkCheck.Intensity.GENTLE else LinkCheck.Intensity.FULL
        private val probe = TunnelFirstBackupProbe(AndroidProtectedDialer(), timeoutMs = LinkCheck.TIMEOUT_MS)

        suspend fun run(profiles: List<Profile>) {
            val ids = profiles.map { it.id }.toSet()
            overlay.update { old ->
                old.copy(
                    probes = old.probes + ids.associateWith { id ->
                        ProfileProbe(running = true, requestId = requestId, liveGeneration = generation(id))
                    },
                    probeTargets = old.probeTargets + profiles.associateBy { it.id }
                )
            }
            try {
                queue.withLock {
                    for ((index, profile) in profiles.withIndex()) {
                        if (index > 0 && requested(profile.id)) delay(BackupRotation.buttonGapMs())
                        if (!requested(profile.id)) continue
                        if (!approved(full)) return changed()
                        val outbound = profile.selectedOutbound()
                        if (outbound != null) measure(profile, outbound)
                    }
                }
            } finally {
                overlay.update { old ->
                    old.copy(
                        probes = old.probes.mapValues { (id, reading) ->
                            if (id in ids && reading.requestId == requestId) reading.copy(running = false) else reading
                        }
                    )
                }
            }
        }

        private fun generation(id: String) = snapshot.counterGeneration.takeIf { id == liveId }

        private fun requested(id: String) = overlay.value.probes[id]?.requestId == requestId

        private fun sameSession() = origin == controller.snapshot.value.pathOrigin(controller.intentEpoch) &&
            !origin.waiting &&
            origin.session.cleanup == EngineCleanup.NONE &&
            (connected || !isSessionActive(snapshot.state))

        private suspend fun measure(profile: Profile, outbound: NormalizedOutbound) {
            val id = profile.id
            val active = liveId == id
            val source = if (active) AppliedRoutes.source(profile) else null
            fun current() = stillCurrent(id, source)

            val endpoint = OutboundEndpoint.parse(outbound.singBoxJson)
            val plan = LinkCheck.plan(active, connected, intensity)
            val ticket = controller.diagnostics.beginMeasurement(outbound)
            val server = serverReading(profile, endpoint, plan, outbound, ::current)
            if (!requested(id)) return
            if (current() && !active && server?.reachable != null) controller.diagnostics.measuredServer(ticket, server.tcpMs)

            val tunnel = when (plan) {
                LinkCheck.Plan.RUNNING_VPN -> runningTunnel(id, outbound, ::current)
                LinkCheck.Plan.DIAGNOSTIC -> diagnose(profile, outbound, ::current)
                LinkCheck.Plan.ON_SWITCH, LinkCheck.Plan.ON_CONNECT -> null
            }
            val accepted = plan != LinkCheck.Plan.RUNNING_VPN ||
                tunnel != null &&
                controller.diagnostics.recordLivePath(origin, source, ticket, tunnel.latency.getOrNull(), ::current)
            val reading = reading(id, plan, server, tunnel, accepted && current())
            update(id) { reading }
        }

        private fun stillCurrent(id: String, source: String?) = requested(id) &&
            approved(full) &&
            sameSession() &&
            (id != liveId || binding.current && controller.diagnostics.ownsLivePath(origin, source))

        private fun reading(
            id: String,
            plan: LinkCheck.Plan,
            server: ProfileProbe?,
            tunnel: Tunnel?,
            accepted: Boolean,
        ): ProfileProbe {
            val diagnostic = plan == LinkCheck.Plan.DIAGNOSTIC
            val live = plan == LinkCheck.Plan.RUNNING_VPN
            return if (server == null || !accepted) {
                ProfileProbe(
                    requestId = requestId, interrupted = true, diagnostic = diagnostic, liveGeneration = generation(id)
                )
            } else {
                server.copy(
                    liveGeneration = generation(id),
                    tunnelMs = tunnel?.latency?.getOrNull(),
                    httpStatus = tunnel?.httpStatus,
                    measuredAt = tunnel?.let { System.currentTimeMillis() },
                    tunnelChecked = tunnel != null,
                    interrupted = (diagnostic || live) && tunnel == null,
                    requestId = requestId,
                )
            }
        }

        private fun update(id: String, edit: (ProfileProbe) -> ProfileProbe) {
            overlay.update { old ->
                val probe = old.probes[id]
                if (probe?.requestId == requestId) old.copy(probes = old.probes + (id to edit(probe))) else old
            }
        }

        private suspend fun serverReading(
            profile: Profile,
            endpoint: OutboundEndpoint?,
            plan: LinkCheck.Plan,
            outbound: NormalizedOutbound,
            current: () -> Boolean,
        ): ProfileProbe? = when {
            plan == LinkCheck.Plan.DIAGNOSTIC -> ProfileProbe(diagnostic = true)
            plan == LinkCheck.Plan.RUNNING_VPN ->
                ProfileProbe(reachable = snapshot.serverTcpMs?.let { true }, tcpMs = snapshot.serverTcpMs)
            endpoint?.transport != ProbeTransport.TCP -> ProfileProbe()
            else -> {
                val route = AppTraffic.route as? AppTraffic.Route.Through
                val access = route?.access?.takeIf { connected }
                if (!awaitBudget(profile.id, outbound, current)) {
                    null
                } else {
                    val result = probe.check(endpoint, access, userAsked = true)
                    ProfileProbe(tcpMs = result?.latencyMs, reachable = result?.ok, throughTunnel = result?.throughTunnel == true)
                }
            }
        }

        private suspend fun runningTunnel(id: String, outbound: NormalizedOutbound, current: () -> Boolean): Tunnel? {
            val access = LocalListeners.appProxy(snapshot.compiledJson) ?: return null
            if ((binding.route as? AppTraffic.Route.Through)?.access != access || !awaitBudget(id, outbound, current)) return null
            val result = AndroidTunnelProbe.measure(controller.sessionHealthUrl, access, snapshot.networkGeneration)
            if (result.exceptionOrNull() is AppTraffic.PathChangedException) return null
            return Tunnel(result.map { it.latencyMs }, result.getOrNull()?.httpStatus)
        }

        private suspend fun diagnose(profile: Profile, outbound: NormalizedOutbound, current: () -> Boolean): Tunnel? {
            if (isSessionActive(snapshot.state) || !awaitBudget(profile.id, outbound, current)) return null
            val latest = library.repository.profiles.first().firstOrNull { it.id == profile.id }
            val settings = library.settingsStore.settings.first()
            if (profile != latest || full?.current(controller.intentEpoch, controller.snapshot.value, profile, settings) != true) {
                changed()
                return null
            }
            return controller.diagnostics.diagnose(profile, settings.engineDefaults, settings.healthUrl, current)?.let { Tunnel(it) }
        }

        private suspend fun awaitBudget(id: String, outbound: NormalizedOutbound, current: () -> Boolean): Boolean {
            val key = HandshakeKey.fromOutboundJson(outbound.singBoxJson)
            while (key != null && current() && !controller.diagnostics.takeBudget(key)) {
                val wait = controller.diagnostics.budgetWaitMs(key)
                update(id) { it.copy(budgetWaitMs = wait) }
                delay(wait.coerceIn(200L, 1_000L))
            }
            update(id) { it.copy(budgetWaitMs = null) }
            return current()
        }
    }
}
