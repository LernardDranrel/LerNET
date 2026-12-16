package app.lernet.desktop

import app.lernet.config.net.AppTraffic
import app.lernet.config.net.LocalProxyAccess
import app.lernet.desktop.protection.SimpleGuardStatus
import app.lernet.desktop.protection.SimpleTunnelGuard
import app.lernet.engine.RunMode
import java.nio.file.Path
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.update

/** One boundary for the Windows guard and the application's authenticated internal listener. */
internal class DesktopAccess(
    private val liveSession: DesktopSession,
    private val simpleGuard: SimpleTunnelGuard,
) : TunnelLifecycle {
    private val tunnel = liveSession.tunnel
    private val mutable = liveSession.shelf.mutable

    /** Login/password of the internal listener for LerNET's own requests in the running launch. */
    @Volatile private var activeAppProxy: LocalProxyAccess? = null

    override fun coreRunning() {
        WindowsTunnelHealth.cancelActive()
        if (!simpleGuard.isEngaged()) return
        thread(name = "lernet-windows-guard", isDaemon = true) { showGuard(simpleGuard.permitAdapter()) }
    }

    // Only a terminal failure gives the network back; otherwise it stays closed until the retry or Stop.
    override fun tunnelFailed() {
        if (SimpleRecovery.releasesGuard(tunnel.state.value.failure)) releaseGuard()
    }

    /** LerNET's own requests use the active listener while connected and stay closed through restarts. */
    fun updateAppTraffic(linkAvailable: Boolean? = null) = synchronized(liveSession.lock) {
        // A monitor poll can complete after close and even after another controller has started.
        if (!liveSession.open) return@synchronized
        val access = activeAppProxy
        val available = linkAvailable ?: !liveSession.state.value.waitingForNetwork
        AppTraffic.set(
            when {
                liveSession.desired && !available -> AppTraffic.Route.Closed
                access != null && tunnel.state.value.status == TunnelStatus.RUNNING -> AppTraffic.Route.Through(access)
                liveSession.desired ||
                    tunnel.state.value.status == TunnelStatus.STOPPING ||
                    tunnel.state.value.failure == TunnelFailure.STOP_UNCONFIRMED -> AppTraffic.Route.Closed
                else -> AppTraffic.Route.Direct
            },
            networkChanged = linkAvailable != null,
        )
    }

    /** Apply exactly the same guard and listener policy before every launch, including a handover rollback. */
    fun prepare(
        path: Path,
        mode: RunMode,
        guard: Boolean,
        userProxy: LocalProxyAccess?,
        appProxy: LocalProxyAccess?
    ) {
        if (mode == RunMode.FULL_VPN && guard) {
            showGuard(simpleGuard.engage(path.toAbsolutePath().toString()))
        } else {
            releaseGuard()
        }
        mutable.update { it.copy(localProxy = userProxy.takeIf { mode == RunMode.PROXY }) }
        activeAppProxy = appProxy
        updateAppTraffic()
    }

    fun clear() {
        activeAppProxy = null
        releaseGuard()
        updateAppTraffic()
    }

    fun releaseGuard() {
        simpleGuard.release()
        mutable.update { it.copy(guardProblem = null, localProxy = null) }
    }

    private fun showGuard(status: SimpleGuardStatus) {
        guardProblemText(status)?.let { shown ->
            // The technical reason goes only to the journal; the screen gets a plain sentence.
            tunnel.logDiagnostic(SecurityTexts.GUARD_JOURNAL_PREFIX + (status as SimpleGuardStatus.Unavailable).reason)
            mutable.update { it.copy(guardProblem = shown) }
        } ?: mutable.update { it.copy(guardProblem = null) }
    }
}

/** What the main screen says about the leak guard; null while it simply works. */
internal fun guardProblemText(status: SimpleGuardStatus): String? = when (status) {
    is SimpleGuardStatus.Unavailable ->
        if (status.networkClosed) SecurityTexts.GUARD_NETWORK_CLOSED else SecurityTexts.GUARD_PROBLEM
    else -> null
}
