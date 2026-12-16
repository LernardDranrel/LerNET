package app.lernet.engine

import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.boost.BoostRequest
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.net.BackupProbe
import app.lernet.engine.net.ImmediateSuccessDialer
import app.lernet.engine.net.OutboundDialer
import app.lernet.engine.policy.BackupRotation
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.engine.policy.HealthReply
import app.lernet.engine.policy.LinkJudge
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.routing.ConnectionNetworkFacts
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** Platform-owned state and persistence. The underlay excludes the app's own VPN. */
class ConnectionPlatform(
    val ruleSetDirectory: String = "",
    val underlayAvailable: () -> Boolean = { true },
    val persistSessionIntent: SessionPersistence = SessionPersistence.None,
    val siteNetworkRevision: () -> Long? = { null },
    val siteUnderlay: () -> ConnectionNetworkFacts? = { null },
    val sitePackageName: String? = null,
)

/** A tunnel measurement runs through the active internal listener. Backup checks have their own route. */
class ConnectionProbes(
    val outboundDialer: OutboundDialer = ImmediateSuccessDialer,
    val probeTimeoutMs: Int = ConnectionController.PROBE_TIMEOUT_MS,
    val l7UrlTestEnabled: Boolean = ConnectionController.DEFAULT_L7_URL_TEST_ENABLED,
    val tunnelHealthProbe: (suspend (String, LocalProxyAccess?, Long) -> Result<HealthReply>)? = null,
    val backupProbe: BackupProbe? = null,
    val pathDispatcher: CoroutineDispatcher = Dispatchers.IO,
)

/** Persist wall time, measure live deadlines with a monotonic clock. */
class ConnectionTiming(
    val hardStopTimeoutMs: Long = ConnectionController.HARD_STOP_TIMEOUT_MS,
    val clock: () -> Long = System::currentTimeMillis,
    val monotonicMs: () -> Long = { System.nanoTime() / 1_000_000L },
    val tunnelProbeSchedule: () -> TunnelProbeSchedule = { TunnelProbeSchedule() },
    val candidateGapMs: () -> Long = { LinkJudge.candidateGapMs() },
    val backupDelayMs: () -> Long = { BackupRotation.nextDelayMs() },
)

/** The source follows the selected folder. Installed routes stay tied to the launch that supplied them. */
class ConnectionBoost(
    val runtime: BoostRuntime? = null,
    val forProfile: suspend (String) -> BoostRequest? = { null },
    val enabled: (String) -> Boolean = { false },
    val network: () -> BoostNetwork? = { null },
    val pauseReason: (BoostPlan) -> String? = { null },
    val labels: (BoostPlan) -> Map<String, String> = { emptyMap() },
)

/** Values kept across a route-only restart and recorded in the private session journal. */
class ConnectionSettings(
    val logLevel: String = "warn",
    val defaults: EngineDefaults = EngineDefaults(),
    val healthUrl: String = HealthEndpoint.DEFAULT,
)
