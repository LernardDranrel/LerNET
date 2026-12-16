package app.lernet.engine

import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.policy.HandshakeKey
import app.lernet.engine.policy.HealthReply
import app.lernet.engine.policy.PathReading
import app.lernet.engine.policy.ReconnectSettings
import app.lernet.engine.policy.TunnelReachability
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionMeasurementsTest : SimpleControllerFixture() {
    @Test
    fun correctingTheDeviceClockCannotSkipOrProlongTheHandshakePause() = runTest(dispatcher) {
        var wall = 800_000L
        val controller = ConnectionController(
            RecordingBoxEngine(),
            backgroundScope,
            timing = ConnectionTiming(
                clock = { wall },
                monotonicMs = { testScheduler.currentTime },
            ),
        )
        val key = HandshakeKey("station.example", 443, "station.example")
        repeat(3) { assertThat(controller.diagnostics.takeBudget(key)).isTrue() }
        wall += 3_600_000L
        testScheduler.advanceTimeBy(9_000)
        assertThat(controller.diagnostics.budgetWaitMs(key)).isEqualTo(51_000L)
        assertThat(controller.diagnostics.takeBudget(key)).isFalse()
        wall -= 7_200_000L
        testScheduler.advanceTimeBy(50_999)
        assertThat(controller.diagnostics.budgetWaitMs(key)).isEqualTo(1L)
        testScheduler.advanceTimeBy(1)
        assertThat(controller.diagnostics.takeBudget(key)).isTrue()
    }

    @Test
    fun tunnelChecksWaitForTheHandshakeBudget() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var checks = 0
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 600_000),
            probes = ProbeResponses(
                tunnelHealthProbe = {
                    checks++
                    Result.success(40L)
                },
            ),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        val key = requireNotNull(HandshakeKey.fromOutboundJson(sampleProfile().outbounds.single().singBoxJson))
        // The start used one; two more (say, a check from the screen) fill the minute.
        controller.handshakeBudget.record(key, testScheduler.currentTime)
        controller.handshakeBudget.record(key, testScheduler.currentTime)
        testScheduler.advanceTimeBy(5_001)
        runCurrent()
        assertThat(checks).isEqualTo(0)
        // Once the minute is over the deferred check runs.
        testScheduler.advanceTimeBy(60_000)
        runCurrent()
        assertThat(checks).isEqualTo(1)
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test
    fun dnsOkAfterReconnectHoldsConnected() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 60_000, connectTimeoutMs = 45_000),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.DnsAlive(answers = 2))
        runCurrent()
        testScheduler.advanceTimeBy(8_000)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.dnsOk).isTrue()
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test fun fullDiagnosticIsASeparatePathAndCannotClaimTheRunningVpn() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(probeResult = Result.success(86))
        val controller = controller(this, engine, 2500)
        val profile = sampleProfile()
        assertThat(controller.diagnostics.diagnose(profile, EngineDefaults()) { true }?.getOrNull()).isEqualTo(86L)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        assertThat(engine.startCount).isEqualTo(0)
        assertThat(engine.idleConfigs.single()).doesNotContain("inbounds")
        assertThat(controller.diagnostics.folderReadings(listOf(profile)).paths[profile.id]?.latencyMs).isEqualTo(86L)
        assertThat(controller.diagnostics.diagnose(profile, EngineDefaults()) { false }).isNull()
        reachConnected(this, controller, engine)
        assertThat(controller.diagnostics.diagnose(profile, EngineDefaults()) { true }).isNull()
        assertThat(engine.idleConfigs).hasSize(1)
    }

    @Test fun aResourceErrorProvesThePathAndRestartRetainsTheHealthTargetAndCustomDefaults() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(probeResult = Result.success(86))
        val checked = mutableListOf<String>()
        val persisted = mutableListOf<SimpleSessionConfig>()
        val profile = sampleProfile()
        val controller = controller(
            this,
            engine,
            2500,
            persist = { record, publication -> publication.publish { record?.let(persisted::add) } },
            probes = ProbeResponses(
                healthReply = { url ->
                    checked += url
                    Result.success(HealthReply(78, 503))
                },
            ),
        )
        val target = "https://health.example/status?small=1"
        val defaults = EngineDefaults(tunMtu = 1410, bypassApps = listOf("org.mail"), directDnsServer = "9.9.9.9")
        assertThat(controller.diagnostics.diagnose(profile, defaults, target) { true }?.isSuccess).isTrue()
        assertThat(engine.checkedUrls.single()).isEqualTo(target)
        assertThat(controller.diagnostics.diagnose(profile, defaults, "http://bad.example") { true }).isNull()
        controller.connect(
            profile,
            catchAllNodes(),
            RunMode.FULL_VPN,
            settings = ConnectionSettings(logLevel = "info", defaults = defaults, healthUrl = target),
        )
        runCurrent()
        controller.checkPathNow()
        advanceTimeBy(1_500)
        runCurrent()
        assertThat(checked).containsExactly(target)
        assertThat(controller.snapshot.value.reachability).isEqualTo(TunnelReachability.VERIFIED)
        assertThat(controller.snapshot.value.tunnelHttpStatus).isEqualTo(503)
        assertThat(controller.snapshot.value.tunnelLatencyMs).isEqualTo(78L)
        val origin = controller.snapshot.value.pathOrigin(controller.intentEpoch)
        assertThat(controller.reapplyRoutes(profile, catchAllNodes(), origin)).isTrue()
        runCurrent()
        assertThat(controller.reapplyRoutes(profile, catchAllNodes(), origin)).isFalse()
        assertThat(persisted).hasSize(2)
        assertThat(persisted.last().defaults).isEqualTo(defaults)
        assertThat(persisted.last().logLevel).isEqualTo("info")
        assertThat(persisted.last().healthUrl).isEqualTo(target)
        assertThat(engine.startCount).isEqualTo(2)
        assertThat(controller.snapshot.value.tunnelHttpStatus).isNull()
        controller.disconnect()
        runCurrent()
        assertThat(
            controller.reapplyRoutes(profile, catchAllNodes(), controller.snapshot.value.pathOrigin(controller.intentEpoch))
        ).isFalse()
        assertThat(engine.startCount).isEqualTo(2)
        val restart = controller(this, engine, 2500)
        assertThat(restart.resumePersistentSession(persisted.last()) { true }).isTrue()
        assertThat(restart.sessionHealthUrl).isEqualTo(target)
        runCurrent()
        val first = restart.snapshot.value.pathOrigin(restart.intentEpoch)
        assertThat(restart.reapplyRoutes(profile.copy(dnsJson = "{}"), catchAllNodes(), first)).isFalse()
        val replaced = profile.copy(outbounds = profile.outbounds.map { it.copy(singBoxJson = "{}") })
        assertThat(restart.reapplyRoutes(replaced, catchAllNodes(), first)).isFalse()
        assertThat(restart.intentEpoch).isEqualTo(first.session.epoch)
        assertThat(restart.reapplyRoutes(profile.copy(name = "Новое имя"), catchAllNodes(), first)).isTrue()
        assertThat(persisted.last().toString()).doesNotContain("health.example")
    }

    @Test fun livePathSuppliesOneRatingAndLostNetworkDropsItImmediately() = runTest(dispatcher) {
        var online = true
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            2500,
            underlayAvailable = { online },
            probes = ProbeResponses(tunnelHealthProbe = { Result.success(64L) }),
        )
        val profile = sampleProfile()
        reachConnected(this, controller, engine)
        advanceTimeBy(6000)
        runCurrent()
        val sample = controller.diagnostics.folderReadings(listOf(profile)).paths.getValue(profile.id)
        assertThat(sample.latencyMs).isEqualTo(64L)
        assertThat(sample.consecutiveSuccesses).isEqualTo(1)
        assertThat(controller.snapshot.value.tunnelLatencyMs).isEqualTo(64L)
        online = false
        controller.onUnderlayLost()
        assertThat(controller.snapshot.value.waitingForNetwork).isTrue()
        assertThat(controller.snapshot.value.tunnelLatencyMs).isNull()
        assertThat(controller.diagnostics.folderReadings(listOf(profile)).paths).isEmpty()
        online = true
        controller.onUnderlayRestored()
        advanceTimeBy(6000)
        runCurrent()
        assertThat(controller.diagnostics.folderReadings(listOf(profile)).paths.getValue(profile.id).consecutiveSuccesses).isEqualTo(1)
        assertThat(engine.startCount).isEqualTo(1)
    }

    private fun verifyInterruptedManualCheck(returnFailure: Boolean) = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var checks = 0
        val controller = controller(
            this,
            engine,
            2_500,
            probes = ProbeResponses(
                tunnelHealthProbe = {
                    if (++checks == 1) {
                        val interrupted = CancellationException("Only the measurement was cancelled")
                        if (!returnFailure) throw interrupted
                        Result.failure(interrupted)
                    } else {
                        Result.success(71L)
                    }
                },
            ),
        )
        reachConnected(this, controller, engine)
        controller.checkPathNow()
        advanceTimeBy(1_100)
        runCurrent()
        assertThat(checks).isEqualTo(1)
        assertThat(controller.pathReading.value).isInstanceOf(PathReading.Waiting::class.java)
        assertThat(controller.snapshot.value.hold).isNull()
        assertThat(controller.snapshot.value.tunnelLatencyMs).isNull()
        assertThat(controller.snapshot.value.cause).isNull()
        repeat(5) { controller.checkPathNow() }
        advanceTimeBy(3_000)
        runCurrent()
        assertThat(checks).isEqualTo(1)
        advanceTimeBy(2_000)
        runCurrent()
        assertThat(checks).isEqualTo(2)
        assertThat(controller.snapshot.value.tunnelLatencyMs).isEqualTo(71L)
        assertThat(controller.pathReading.value?.busy).isFalse()
        assertThat(controller.snapshot.value.activeProfileId).isEqualTo("p1")
        assertThat(engine.startCount).isEqualTo(1)
        controller.disconnect()
    }

    @Test
    fun aStoppedManualProbeReleasesThePathButtonAndTriesAgainWithoutAnOutage() =
        verifyInterruptedManualCheck(returnFailure = false)

    @Test
    fun aCancellationWrappedAsAResultIsNotAMissedHealthCheck() = verifyInterruptedManualCheck(returnFailure = true)

    @Test
    fun aRealDisconnectDoesNotRescheduleAProbeThatWasRunning() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var checks = 0
        var exits = 0
        val controller = controller(
            this,
            engine,
            2_500,
            probes = ProbeResponses(
                tunnelHealthProbe = {
                    checks++
                    try {
                        awaitCancellation()
                    } finally {
                        exits++
                    }
                },
            ),
        )
        reachConnected(this, controller, engine)
        controller.checkPathNow()
        advanceTimeBy(1_100)
        runCurrent()
        assertThat(checks).isEqualTo(1)
        controller.disconnect()
        runCurrent()
        advanceTimeBy(90_000)
        runCurrent()
        assertThat(exits).isEqualTo(1)
        assertThat(checks).isEqualTo(1)
        assertThat(controller.pathReading.value).isNull()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
    }
}
