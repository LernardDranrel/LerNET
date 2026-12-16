package app.lernet.engine

import app.lernet.engine.net.OutboundDialer
import app.lernet.engine.policy.HandshakeKey
import app.lernet.engine.policy.LinkHold
import app.lernet.engine.policy.ReconnectSettings
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionRecoveryTest : SimpleControllerFixture() {
    @Test fun offlineColdStartWaitsForANetworkBeforeClaimingReadiness() = runTest(dispatcher) {
        var online = false
        var dials = 0
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            2_500,
            underlayAvailable = { online },
            probes = ProbeResponses(
                dialer = OutboundDialer { _, _ ->
                    dials++
                    Result.success(Unit)
                },
            ),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        advanceTimeBy(90_000)
        runCurrent()
        assertThat(controller.snapshot.value.waitingForNetwork).isTrue()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTING)
        assertThat(dials).isEqualTo(0)
        assertThat(engine.startCount).isEqualTo(1)
        online = true
        controller.onUnderlayRestored()
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.waitingForNetwork).isFalse()
        assertThat(dials).isEqualTo(1)
        assertThat(engine.startCount).isEqualTo(1)
        controller.disconnect()
    }

    @Test fun losingNetworkDuringHandshakeReleasesMeasurementsAndDoesNotReopenAStoppedSession() = runTest(dispatcher) {
        var online = true
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            2_500,
            underlayAvailable = { online },
            probes = ProbeResponses(
                dialer = OutboundDialer { _, _ ->
                    delay(2_000)
                    Result.success(Unit)
                },
            ),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        online = false
        controller.onUnderlayLost()
        advanceTimeBy(5_000)
        runCurrent()
        assertThat(controller.snapshot.value.serverTcpMs).isNull()
        assertThat(controller.snapshot.value.waitingForNetwork).isTrue()
        controller.disconnect()
        runCurrent()
        assertThat(controller.snapshot.value.waitingForNetwork).isFalse()
        online = true
        controller.onUnderlayRestored()
        advanceTimeBy(60_000)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
    }

    @Test fun liveRouteRestartCannotRunWhenTheUnderlayWasLost() = runTest(dispatcher) {
        var online = true
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500, underlayAvailable = { online })
        reachConnected(this, controller, engine)
        val epoch = controller.intentEpoch
        val origin = controller.snapshot.value.pathOrigin(epoch)
        online = false
        controller.onUnderlayLost()
        assertThat(controller.snapshot.value.waitingForNetwork).isTrue()
        assertThat(controller.reapplyRoutes(sampleProfile(), catchAllNodes(), origin)).isFalse()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.intentEpoch).isEqualTo(epoch)
        online = true
        controller.onUnderlayRestored()
        runCurrent()
        assertThat(controller.reapplyRoutes(sampleProfile(), catchAllNodes(), origin)).isFalse()
        assertThat(engine.startCount).isEqualTo(1)
        controller.disconnect()
    }

    @Test fun automaticRestartRetiresOldCallbacksWithinTheSameUserIntent() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500, reconnect = ReconnectSettings(maxAttempts = 3))
        reachConnected(this, controller, engine)
        val old = engine.lastIntent
        val user = controller.intentEpoch
        val profile = sampleProfile()
        val origin = controller.snapshot.value.pathOrigin(user)
        val digest = AppliedRoutes.source(profile)
        val ticket = controller.diagnostics.beginMeasurement(profile.outbounds.single())
        assertThat(controller.diagnostics.ownsLivePath(origin, digest)).isTrue()
        assertThat(controller.diagnostics.ownsLivePath(origin, AppliedRoutes.source(profile.copy(dnsJson = "{}")))).isFalse()
        engine.emit(EngineEvent.Failed(ConnectionCause.DialFailure("no socket")))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertThat(controller.intentEpoch).isEqualTo(user)
        assertThat(engine.lastIntent).isNotEqualTo(old)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        val replacement = controller.snapshot.value.pathOrigin(user)
        assertThat(origin.session.attempt).isNotEqualTo(replacement.session.attempt)
        assertThat(controller.diagnostics.ownsLivePath(origin, digest)).isFalse()
        assertThat(controller.diagnostics.recordLivePath(origin, digest, ticket, 1486L) { true }).isFalse()
        assertThat(controller.reapplyRoutes(profile, catchAllNodes(), origin)).isFalse()
        assertThat(engine.startCount).isEqualTo(2)
        assertThat(controller.diagnostics.ownsLivePath(replacement, digest)).isTrue()
        val fresh = controller.diagnostics.beginMeasurement(profile.outbounds.single())
        assertThat(controller.diagnostics.recordLivePath(replacement, digest, fresh, 37L) { false }).isFalse()
        assertThat(controller.diagnostics.recordLivePath(replacement, digest, fresh, 37L) { true }).isTrue()
        engine.emit(EngineEvent.Failed(ConnectionCause.ServiceRevoked), old)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        controller.disconnect()
    }

    @Test
    fun checksDuringRecoveryCannotSpendTheAutomaticStartsLastSlotTwice() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this, engine, hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 60_000)
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.Failed(ConnectionCause.DialFailure("core exited")))
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)
        val key = requireNotNull(HandshakeKey.fromOutboundJson(sampleProfile().outbounds.single().singBoxJson))
        advanceTimeBy(1_000)
        repeat(2) { assertThat(controller.diagnostics.takeBudget(key)).isTrue() }
        advanceTimeBy(10_000)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.snapshot.value.nextCheckAtMs).isEqualTo(60_000L)
        advanceTimeBy(48_999)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        advanceTimeBy(1)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(2)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.diagnostics.takeBudget(key)).isFalse()
    }

    @Test
    fun failedOfflineStartRetriesWhenUnderlayReturns() = runTest(dispatcher) {
        var online = false
        val engine = RecordingBoxEngine(failOnStartNumber = 1)
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500, underlayAvailable = { online })
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)
        advanceTimeBy(10_000)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        online = true
        controller.onUnderlayRestored()
        advanceTimeBy(1_001)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(2)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
    }

    @Test
    fun manualStopCancelsDeferredOfflineStart() = runTest(dispatcher) {
        var online = false
        val engine = RecordingBoxEngine(failOnStartNumber = 1)
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500, underlayAvailable = { online })
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        controller.disconnect()
        runCurrent()
        online = true
        controller.onUnderlayRestored()
        advanceTimeBy(20_000)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
    }

    @Test
    fun offlineWatchdogPreservesTunAndManualDisconnectStillStopsIt() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var online = true
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500, underlayAvailable = { online })
        reachConnected(this, controller, engine)
        online = false
        repeat(8) { controller.onWatchdogMiss() }
        controller.onEngineSignal(ConnectionCause.DialFailure("network is unreachable"))
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(engine.stopCount).isEqualTo(0)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        online = true
        controller.onUnderlayRestored()
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        controller.disconnect()
        runCurrent()
        assertThat(engine.stopCount).isEqualTo(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
    }

    @Test
    fun startupProbeWaitsForSlowNetworkAndNoDirectLatencyDialFollows() = runTest(dispatcher) {
        val timeouts = mutableListOf<Int>()
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            probes = ProbeResponses(
                dialer = OutboundDialer { _, timeout ->
                    timeouts += timeout
                    Result.success(Unit)
                },
            ),
        )

        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(timeouts).contains(30_000)
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        val afterStart = timeouts.size

        // No periodic "empty" TCP connection to the server past the tunnel any more.
        repeat(20) {
            engine.emit(EngineEvent.Status(100, 100, 1_000L * (it + 1), 1_000L * (it + 1), 1))
            testScheduler.advanceTimeBy(30_000)
            runCurrent()
        }
        assertThat(timeouts.size).isEqualTo(afterStart)
    }

    @Test
    fun twoFailedTunnelChecksHoldTheCoreWhenThereIsNoBackup() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var checks = 0
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 60_000),
            probes = ProbeResponses(
                tunnelHealthProbe = {
                    checks++
                    Result.failure(IllegalStateException("HTTP 504"))
                },
            ),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()

        testScheduler.advanceTimeBy(5_001)
        runCurrent()
        assertThat(checks).isEqualTo(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)

        // The confirmation waits its jittered pause (here 4 s), not a 2 s burst.
        testScheduler.advanceTimeBy(2_000)
        runCurrent()
        assertThat(checks).isEqualTo(1)
        testScheduler.advanceTimeBy(2_000)
        runCurrent()
        assertThat(checks).isEqualTo(2)
        // Dead config, nothing to switch to: the core and its live connections stay, nothing restarts.
        val held = controller.snapshot.value
        assertThat(held.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(held.hold).isEqualTo(LinkHold.JAMMED)
        assertThat(held.nextCheckAtMs).isNotNull()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(engine.stopCount).isEqualTo(0)
        // The next look comes after the hold pause (about a minute), not at once.
        testScheduler.advanceTimeBy(40_000)
        runCurrent()
        assertThat(checks).isEqualTo(2)
        testScheduler.advanceTimeBy(40_000)
        runCurrent()
        assertThat(checks).isAtLeast(3)
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test
    fun tunnelIsCheckedOnlyWhenTrafficStaysUnanswered() = runTest(dispatcher) {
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
                    Result.success(42L)
                },
            ),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        testScheduler.advanceTimeBy(5_001)
        runCurrent()
        assertThat(checks).isEqualTo(1)

        // Answered traffic for five minutes: no checks at all.
        var up = 0L
        var down = 0L
        repeat(300) {
            up += 2_000
            down += 8_000
            engine.emit(EngineEvent.Status(2_000, 8_000, up, down, 1))
            testScheduler.advanceTimeBy(1_000)
            runCurrent()
        }
        assertThat(checks).isEqualTo(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)

        // We keep sending, nothing comes back: one check after the silence window.
        repeat(12) {
            up += 2_000
            engine.emit(EngineEvent.Status(2_000, 0, up, down, 1))
            testScheduler.advanceTimeBy(1_000)
            runCurrent()
        }
        assertThat(checks).isEqualTo(2)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
    }

    @Test fun aMissingHealthTickerCannotJoinHandshakeResetsFromDifferentMinutes() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this, engine, 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 600_000)
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        val reset = EngineEvent.LogLine("ERROR outbound/vless[proxy]: tls handshake: read: connection reset by peer")
        repeat(2) {
            engine.emit(reset)
            runCurrent()
        }
        testScheduler.advanceTimeBy(60_001)
        engine.emit(reset)
        runCurrent()
        assertThat(controller.snapshot.value.hold).isNull()
        repeat(2) {
            engine.emit(reset)
            runCurrent()
        }
        assertThat(controller.snapshot.value.hold).isEqualTo(LinkHold.JAMMED)
    }

    @Test
    fun repeatedHandshakeResetsHoldTheConnectionAndAskForACheck() = runTest(dispatcher) {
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
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        repeat(3) {
            engine.emit(
                EngineEvent.LogLine(
                    "ERROR connection: open connection to example.org:443 using " +
                        "outbound/selector[lernet-site-probe-1]: tls handshake: connection reset by peer"
                )
            )
            runCurrent()
        }
        val ordinary = proxyRow("normal", 80)
        val diagnostic = proxyRow("diagnostic", 70).copy(
            inbound = "mixed/app-in", routeChain = listOf("proxy", "lernet-site-probe-1"),
        )
        engine.emit(EngineEvent.Connections(true, listOf(ordinary, diagnostic)))
        runCurrent()
        assertThat(controller.liveFeed.rows.value.map { it.id }).containsExactly("normal")
        assertThat(controller.snapshot.value.hold).isNull()
        assertThat(checks).isEqualTo(0)
        repeat(3) {
            engine.emit(EngineEvent.LogLine("ERROR outbound/vless[proxy]: tls handshake: read: connection reset by peer"))
            runCurrent()
        }
        val snap = controller.snapshot.value
        // The detector proves nothing on its own: no restart, no switch, an honest status and one check.
        assertThat(snap.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(snap.hold).isEqualTo(LinkHold.JAMMED)
        assertThat(engine.startCount).isEqualTo(1)
        testScheduler.advanceTimeBy(1_100)
        runCurrent()
        assertThat(checks).isEqualTo(1)
        // The check passed: the hold goes away.
        assertThat(controller.snapshot.value.hold).isNull()
    }
}
