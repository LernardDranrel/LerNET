package app.lernet.desktop

import app.lernet.engine.site.SiteContext
import app.lernet.engine.site.SiteExit
import app.lernet.engine.site.SiteExitNames
import app.lernet.engine.site.SiteProbeSession
import app.lernet.routing.ConnectionNetworkFacts
import java.nio.file.Path
import kotlinx.coroutines.launch

/** Bind each site request to its launch, network and eligible exits. */
internal class DesktopSites(private val liveSession: DesktopSession) {
    private val state = liveSession.state
    private val checks = liveSession.checks
    private val tunnel = liveSession.tunnel
    private val connectLock = liveSession.lock
    private val siteProcessName by lazy {
        runCatching { ProcessHandle.current().info().command().orElse(null)?.let { Path.of(it).fileName.toString() } }.getOrNull()
    }

    internal fun context(
        underlay: ConnectionNetworkFacts?
    ): SiteContext? = synchronized(connectLock) {
        val running = liveSession.active ?: return@synchronized null
        val state = tunnel.state.value
        if (state.status != TunnelStatus.RUNNING ||
            state.attemptId != running.nativeAttempt ||
            !liveSession.wants(running.intentGeneration)
        ) {
            return@synchronized null
        }
        val network = liveSession.boostNetwork ?: return@synchronized null
        val label = underlay?.asSelector()?.caption()?.takeIf(String::isNotBlank)
        SiteContext(
            running.nativeAttempt,
            label?.let { network.copy(label = it) } ?: network,
            liveSession.measurements.generation,
            underlay
        )
    }
    private fun capture(underlay: () -> ConnectionNetworkFacts?): Pair<WindowsSimpleConnection, SiteContext>? =
        synchronized(connectLock) {
            val active = liveSession.active ?: return null
            active to (context(underlay()) ?: return null)
        }

    internal fun probe(underlay: () -> ConnectionNetworkFacts?): SiteProbeSession? {
        val (running, bound) = capture(underlay) ?: return null
        val primary = running.profile ?: return null
        val tag = primary.selectedOutbound?.tag ?: return null
        val activePlan = running.boost
        val saved = state.value.saved
        val enabled = activePlan?.takeIf { plan ->
            liveSession.boostPauseReason(plan) == null
        }
        val labels = enabled?.candidates.orEmpty().mapNotNull { candidate ->
            saved.profiles.firstOrNull { it.id == candidate.profileId && it.groupId == enabled?.folderId }
                ?.takeIf { candidate.matches(it.selectedOutbound) }?.let { it.id to running.names.getValue(it.id) }
        }.toMap()
        val candidates = enabled?.candidates.orEmpty().associateBy { it.profileId }
        val primaryExit = SiteExit(primary.id, running.names.getValue(primary.id))
        return SiteProbeSession.installed(
            SiteProbeSession.InstalledVpn(running.launch.config, running.mode, tag, primaryExit, activePlan, labels),
            bound,
            isStillCurrent = { id ->
                context(underlay()) == bound &&
                    (
                        id == primary.id ||
                            enabled != null &&
                            state.value.saved.let { current ->
                                liveSession.boostPauseReason(enabled) == null &&
                                    candidates[id]?.matches(
                                        current.profiles.firstOrNull { it.id == id && it.groupId == enabled.folderId }?.selectedOutbound
                                    ) == true
                            }
                        )
            },
            takeBudget = { key -> checks.handshakeBudget.tryTake(key, checks.elapsedMs()) },
            processName = siteProcessName,
        )
    }

    internal fun exitNames(): SiteExitNames? = synchronized(connectLock) {
        val running = liveSession.active ?: return@synchronized null
        if (tunnel.state.value.attemptId != running.nativeAttempt || !liveSession.wants(running.intentGeneration)) return@synchronized null
        val main = running.profile ?: return@synchronized null
        val tag = main.selectedOutbound?.tag ?: return@synchronized null
        SiteExitNames(running.launchedAtMs, tag, running.names.getValue(main.id), running.boostNames)
    }
}
