package app.lernet.desktop

import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.RunMode
import app.lernet.engine.policy.HandshakeBudget
import app.lernet.engine.policy.TunnelProbeSchedule

/** Platform observations and the clock shared by the monitor, manual probes and fallback. */
internal class WindowsLinkChecks(
    val measureTunnel: (String, RunMode, LocalProxyAccess?) -> TunnelHealthResult =
        { url, mode, proxy -> WindowsTunnelHealth.check(url, mode, proxyAccess = proxy) },
    val networkSignature: () -> String = WindowsTunnelHealth::networkSignature,
    val physicalConnected: () -> Boolean? = WindowsPhysicalNetwork::connected,
    val probeScheduleFactory: () -> TunnelProbeSchedule = { TunnelProbeSchedule() },
    val diagnosticCheck: ((StoredProfile, StoredState) -> OutboundProbeResult)? = null,
    val handshakeBudget: HandshakeBudget = HandshakeBudget(),
    /** Keep live deadlines independent of corrections to the system date and time. */
    val elapsedMs: () -> Long = { System.nanoTime() / 1_000_000L },
)
