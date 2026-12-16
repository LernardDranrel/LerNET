package app.lernet.engine

import app.lernet.engine.log.CrashTrail
import app.lernet.engine.log.CrashTrailSink
import app.lernet.engine.net.OutboundDialer
import app.lernet.engine.net.VpnGuard
import app.lernet.engine.policy.LinkHold
import app.lernet.engine.policy.ReconnectSettings
import app.lernet.engine.policy.VpnStatus
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionControllerTest : SimpleControllerFixture() {
    @Test
    fun disconnectFromConnectedReachesDisconnectedWithinHardStopTimeout() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(hangStop = true)
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)

        controller.disconnect()
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.STOPPING)
        assertThat(engine.stopCount).isEqualTo(1)
        assertThat(engine.abortCount).isEqualTo(0)

        testScheduler.advanceTimeBy(2_500)
        runCurrent()
        assertThat(engine.abortCount).isEqualTo(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.OFF)
    }

    @Test
    fun newSessionWaitsUntilTheOldStopFinishes() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(hangStop = true)
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        controller.disconnect()
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.STOPPING)
        testScheduler.advanceTimeBy(2_500)
        runCurrent()
        assertThat(engine.abortCount).isEqualTo(1)
        assertThat(engine.startCount).isEqualTo(2)
        assertThat(controller.snapshot.value.cleanup).isEqualTo(EngineCleanup.NONE)
    }

    @Test
    fun stopFailureAllowsAnotherStopAndNoOverlappingStart() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(hangStop = true).apply { failAbort = true }
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        controller.disconnect()
        testScheduler.advanceTimeBy(2_501)
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.STOP_FAILED)
        engine.failAbort = false
        controller.disconnect()
        testScheduler.advanceTimeBy(2_501)
        assertThat(engine.abortCount).isEqualTo(2)
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.OFF)
    }

    @Test
    fun secondDisconnectWhileStoppingIsIgnoredSafely() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(hangStop = true)
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        controller.disconnect()
        controller.disconnect()
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        assertThat(engine.stopCount).isEqualTo(1)
    }

    @Test
    fun engineReadyWithZeroBytesBecomesConnected() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 20_000, connectTimeoutMs = 15_000),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        engine.emit(EngineEvent.Status(0, 0, 0, 0, 0))
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(engine.startCount).isEqualTo(1)

        testScheduler.advanceTimeBy(14_999)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test
    fun probingUsesTheFullPrivateTagWithoutRepeatingItInTheConnectionReport() = runTest(dispatcher) {
        val tag = "account-ember\nSTATUS injected"
        val profile = sampleProfile().let { it.copy(outbounds = listOf(it.outbounds.single().copy(tag = tag))) }
        val engine = RecordingBoxEngine(probeResult = Result.failure(IllegalStateException("certificate verification failed")))
        val controller = controller(this, engine, 2_500, probes = ProbeResponses(l7UrlTestEnabled = true))
        val previous = CrashTrail.persistCrumb
        val crumbs = mutableListOf<String>()
        try {
            CrashTrail.persistCrumb = CrashTrailSink { crumbs += it }
            controller.connect(profile, catchAllNodes(), RunMode.FULL_VPN)
            runCurrent()
            assertThat(engine.probedTags).containsExactly(tag)
            val detail = requireNotNull(controller.snapshot.value.cause?.technicalDetail())
            assertThat(detail).contains("certificate verification failed")
            assertThat(detail).doesNotContain("account-ember")
            assertThat(crumbs.joinToString("\n")).doesNotContain("STATUS injected")
        } finally {
            CrashTrail.persistCrumb = previous
        }
    }

    @Test
    fun probeFailureRetriesWithoutClaimingConnected() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(probeResult = Result.failure(IllegalStateException("reality handshake timeout")))
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 20_000, connectTimeoutMs = 15_000),
            probes = ProbeResponses(l7UrlTestEnabled = true),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)
        assertThat(controller.snapshot.value.cause).isInstanceOf(ConnectionCause.OutboundUnreachable::class.java)
        assertThat(controller.snapshot.value.cause?.technicalDetail()).contains("L7")
        assertThat(engine.startCount).isEqualTo(1)
        // No 1 s burst: the first retry waits 5–6.25 s.
        testScheduler.advanceTimeBy(4_900)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        testScheduler.advanceTimeBy(1_400)
        runCurrent()
        assertThat(engine.startCount).isAtLeast(2)
    }

    @Test
    fun idleSilenceAfterConnectedChangesNothing() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 3_000, connectTimeoutMs = 15_000),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.Status(0, 0, 0, 0, 0))
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        // A phone with the screen off sends nothing and gets nothing: that is not a failure.
        testScheduler.advanceTimeBy(600_000)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.hold).isNull()
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test
    fun watchdogDoesNotFireWhenDnsQueryOkDespiteZeroBytes() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 3_000, connectTimeoutMs = 15_000),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.Status(0, 0, 0, 0, 0))
        engine.emit(EngineEvent.DnsAlive(answers = 3))
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)

        testScheduler.advanceTimeBy(3_000)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test
    fun unansweredRequestsHoldWithoutRestart() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(
                maxAttempts = 5,
                initialBackoffMs = 1_000,
                backoffCapMs = 30_000,
                watchdogTimeoutMs = 3_000,
                connectTimeoutMs = 15_000,
            ),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.Status(0, 0, 10_861, 13_202, 3))
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        repeat(20) {
            engine.emit(EngineEvent.Status(0, 0, 10_861, 13_202, 3))
            runCurrent()
            testScheduler.advanceTimeBy(3_000)
            runCurrent()
        }
        // Three open connections, nothing moves: «связь глушат», the core and its connections stay.
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.hold).isEqualTo(LinkHold.JAMMED)
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(engine.stopCount).isEqualTo(0)
    }

    @Test
    fun l7GateOffConnectsOnTcpWithoutCallingUrlTest() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(probeResult = Result.failure(IllegalStateException("must not run L7")))
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 20_000, connectTimeoutMs = 15_000),
            probes = ProbeResponses(l7UrlTestEnabled = false),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(engine.probeCount).isEqualTo(0)
    }

    @Test
    fun tcpFailureRetriesWithoutCallingL7() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 20_000, connectTimeoutMs = 15_000),
            probes = ProbeResponses(
                dialer = OutboundDialer { _, _ -> Result.failure(IllegalStateException("protected dial refused")) },
                l7UrlTestEnabled = false,
            ),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)
        assertThat(controller.snapshot.value.cause).isInstanceOf(ConnectionCause.OutboundUnreachable::class.java)
        assertThat(controller.snapshot.value.cause?.technicalDetail()).contains("TCP")
        assertThat(engine.probeCount).isEqualTo(0)
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test
    fun protectFalseOnTcpProbeIsServiceRevoked() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 20_000, connectTimeoutMs = 15_000),
            probes = ProbeResponses(
                dialer = OutboundDialer { _, _ ->
                    Result.failure(Exception(VpnGuard.PROTECT_FALSE))
                },
                l7UrlTestEnabled = false,
            ),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.FAILED)
        assertThat(controller.snapshot.value.cause).isEqualTo(ConnectionCause.ServiceRevoked)
        assertThat(engine.probeCount).isEqualTo(0)
    }

    @Test
    fun engineStartThrowableRetriesOneBurstThenFails() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(startError = UnsatisfiedLinkError("dlopen failed"))
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 20_000, connectTimeoutMs = 15_000),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        // Fresh connect: the failed core is retried with a pause (VPN not dropped yet)...
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)
        assertThat(controller.snapshot.value.cause).isInstanceOf(ConnectionCause.EngineStartFailed::class.java)
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(engine.stopCount).isEqualTo(0)
        testScheduler.advanceTimeBy(30_000)
        runCurrent()
        // ...and after one burst (maxAttempts = 3) ends with a clear message.
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.FAILED)
        assertThat(controller.snapshot.value.cause).isInstanceOf(ConnectionCause.ReconnectExhausted::class.java)
        assertThat(controller.snapshot.value.cause?.technicalDetail()).contains("dlopen failed")
        assertThat(engine.startCount).isEqualTo(3)
        assertThat(engine.stopCount).isEqualTo(1)
    }

    @Test
    fun retryStartThrowableKeepsSessionWithoutStoppingEngine() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(
            failOnStartNumber = 2,
            startError = UnsatisfiedLinkError("dlopen failed"),
        )
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 3_000, connectTimeoutMs = 15_000),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(engine.startCount).isEqualTo(1)

        // The core itself gave up: that is a real reason to start it again.
        engine.emit(EngineEvent.Failed(ConnectionCause.DialFailure("core exited")))
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)

        testScheduler.advanceTimeBy(6_300)
        runCurrent()
        // A failed restart is not a reason to drop the VPN: the session keeps recovering.
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)
        assertThat(controller.snapshot.value.cause).isInstanceOf(ConnectionCause.EngineStartFailed::class.java)
        assertThat(engine.startCount).isEqualTo(2)
        assertThat(engine.stopCount).isEqualTo(0)
        testScheduler.advanceTimeBy(20_000)
        runCurrent()
        assertThat(engine.startCount).isAtLeast(3)
        assertThat(engine.stopCount).isEqualTo(0)

        controller.disconnect()
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        assertThat(engine.stopCount).isEqualTo(1)
    }

    @Test
    fun proxyConnectReachesConnectedThenDisconnectStopsEngine() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.PROXY)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.mode).isEqualTo(RunMode.PROXY)
        assertThat(engine.startCount).isEqualTo(1)

        controller.disconnect()
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        assertThat(engine.stopCount).isEqualTo(1)
    }

    @Test
    fun dnsSilenceBeforeTheFirstAnswerRestartsNothing() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 60_000, connectTimeoutMs = 45_000),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.Status(0, 0, 10861, 13202, 3))
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.dnsOk).isFalse()
        // Before: a «soft reload» of the core after 8 s. Now the DNS gate never restarts anything.
        testScheduler.advanceTimeBy(120_000)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(engine.stopCount).isEqualTo(0)
    }

    @Test
    fun connectTimeoutStartsReconnect() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(hangStart = true)
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 3_000, connectTimeoutMs = 15_000),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTING)

        testScheduler.advanceTimeBy(3_000)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTING)
        assertThat(engine.startCount).isEqualTo(1)

        testScheduler.advanceTimeBy(12_000)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)
        assertThat(controller.snapshot.value.cause).isInstanceOf(ConnectionCause.ConnectTimeout::class.java)
        assertThat(engine.startCount).isEqualTo(1)
    }
}
