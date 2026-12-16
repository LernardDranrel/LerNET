package app.lernet.engine

import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.config.net.AppTraffic
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveVia
import app.lernet.engine.net.BackupProbe
import app.lernet.engine.net.OutboundDialer
import app.lernet.engine.policy.HealthReply
import app.lernet.engine.policy.ManualFailoverGroup
import app.lernet.engine.policy.PolicyEvent
import app.lernet.engine.policy.ReconnectSettings
import app.lernet.engine.policy.TunnelProbeSchedule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import org.junit.After

@OptIn(ExperimentalCoroutinesApi::class)
abstract class SimpleControllerFixture {
    protected val dispatcher = StandardTestDispatcher()

    protected suspend fun ConnectionController.onEngineSignal(cause: ConnectionCause) = dispatch(PolicyEvent.EngineFailed(cause))

    protected suspend fun ConnectionController.onWatchdogMiss() = dispatch(PolicyEvent.WatchdogMiss)

    @After fun resetAppTraffic() = AppTraffic.set(AppTraffic.Route.Direct)

    protected fun backupProfiles(): Map<String, Profile> {
        val primary = sampleProfile()
        val others = (2..3).map { number ->
            val id = "out-$number"
            primary.copy(
                id = "p$number", name = "резерв $number", selectedOutboundId = id,
                outbounds = primary.outbounds.map {
                    it.copy(id = id, singBoxJson = it.singBoxJson.replace("example.com", "b$number.example.com"))
                },
            )
        }
        return (listOf(primary) + others).associateBy { requireNotNull(it.selectedOutboundId) }
    }

    protected fun ConnectionController.enableBackups(profiles: Map<String, Profile>, selectedAsFolder: Boolean = false) {
        updateSettings(
            ReconnectSettings(maxAttempts = 5, watchdogTimeoutMs = 600_000), true,
            ManualFailoverGroup("g", "Папка", profiles.keys.toList(), selectedAsFolder = selectedAsFolder),
        )
    }

    protected fun rulesFor(profile: Profile) = catchAllNodes().map { it.copy(profileId = profile.id) }

    protected suspend fun reachConnected(
        scope: TestScope,
        controller: ConnectionController,
        engine: RecordingBoxEngine,
    ) {
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        scope.runCurrent()
        check(controller.snapshot.value.state == ConnectionState.CONNECTED) {
            "expected CONNECTED after engine start, was ${controller.snapshot.value.state}"
        }
        engine.emit(EngineEvent.Status(64, 128, 64, 128, 1))
        scope.runCurrent()
        check(controller.snapshot.value.state == ConnectionState.CONNECTED) {
            "expected CONNECTED, was ${controller.snapshot.value.state}"
        }
    }

    protected class ProbeResponses(
        val dialer: OutboundDialer = OutboundDialer { _, _ -> Result.success(Unit) },
        val l7UrlTestEnabled: Boolean = false,
        val tunnelHealthProbe: (suspend () -> Result<Long>)? = null,
        val healthReply: (suspend (String) -> Result<HealthReply>)? = null,
        val backupProbe: BackupProbe? = null,
    )

    protected fun controller(
        scope: TestScope,
        engine: RecordingBoxEngine,
        hardStopTimeoutMs: Long,
        reconnect: ReconnectSettings = ReconnectSettings(maxAttempts = 1, watchdogTimeoutMs = 60_000),
        probes: ProbeResponses = ProbeResponses(),
        underlayAvailable: () -> Boolean = { true },
        persist: SessionPersistence = SessionPersistence.None,
    ): ConnectionController {
        val controller = ConnectionController(
            engine = engine,
            scope = scope.backgroundScope,
            platform = ConnectionPlatform(
                underlayAvailable = underlayAvailable,
                persistSessionIntent = persist,
            ),
            probes = ConnectionProbes(
                outboundDialer = probes.dialer,
                l7UrlTestEnabled = probes.l7UrlTestEnabled,
                tunnelHealthProbe = when {
                    probes.healthReply != null -> { url, _, _ -> probes.healthReply(url) }
                    probes.tunnelHealthProbe != null -> { _, _, _ -> probes.tunnelHealthProbe().map { HealthReply(it) } }
                    else -> null
                },
                pathDispatcher = dispatcher,
                backupProbe = probes.backupProbe,
            ),
            timing = ConnectionTiming(
                hardStopTimeoutMs = hardStopTimeoutMs,
                tunnelProbeSchedule = {
                    TunnelProbeSchedule(firstMs = { 5_000L }, confirmMs = { 4_000L }, cooldownMs = { 60_000L })
                },
                candidateGapMs = { 0L },
                backupDelayMs = { 1_000L },
                clock = { scope.testScheduler.currentTime },
                monotonicMs = { scope.testScheduler.currentTime },
            ),
        )
        controller.updateSettings(reconnect, failoverEnabled = false, group = null)
        return controller
    }

    protected fun proxyRow(id: String, downlink: Long): LiveConn = LiveConn(
        id = id,
        app = "app.example",
        uid = 1,
        destHost = "1.1.1.1",
        destPort = 443,
        domain = "example.com",
        outbound = "proxy",
        via = LiveVia.PROXY,
        uplink = 10,
        downlink = downlink,
    )

    protected fun sampleProfile(): Profile =
        Profile(
            id = "p1",
            name = "тест",
            createdAtEpochMs = 0,
            updatedAtEpochMs = 0,
            source = ProfileSource.JSON_PASTE,
            selectedOutboundId = "out-1",
            outbounds = listOf(
                NormalizedOutbound(
                    id = "out-1",
                    tag = "proxy",
                    type = "vless",
                    singBoxJson = """{"type":"vless","tag":"proxy","server":"example.com",""" +
                        """"server_port":443,"uuid":"11111111-1111-1111-1111-111111111111"}""",
                ),
            ),
            subscriptionUrl = null,
            lastRefreshEpochMs = null,
        )

    protected fun catchAllNodes(): List<RuleNodeRecord> =
        listOf(
            RuleNodeRecord(
                id = "root",
                profileId = "p1",
                parentId = null,
                enabled = true,
                sortIndex = 0,
                action = "proxy",
                apps = emptyList(),
                domains = emptyList(),
                domainSuffixes = emptyList(),
                ipCidrs = emptyList(),
                geoip = emptyList(),
            ),
        )
}
