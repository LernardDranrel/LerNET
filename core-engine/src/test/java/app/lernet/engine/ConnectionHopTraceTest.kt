package app.lernet.engine

import app.lernet.engine.net.HopStop
import app.lernet.engine.net.HopTracer
import app.lernet.engine.net.OutboundDialer
import app.lernet.engine.net.OutboundEndpoint
import app.lernet.engine.policy.ReconnectSettings
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionHopTraceTest : SimpleControllerFixture() {
    @Test
    fun cancelledPreviewRetainsItsRealHostAndCannotBorrowTheConnectedEndpoint() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        controller.hops.tracer = ProgressiveHopTracer()
        controller.hops.preview(OutboundEndpoint("preview.example", 443))
        runCurrent()
        assertThat(controller.snapshot.value.hopHost).isEqualTo("preview.example")
        controller.hops.cancel()
        runCurrent()
        assertThat(controller.snapshot.value.hopHost).isEqualTo("preview.example")
        assertThat(controller.snapshot.value.hops.single().timedOut).isTrue()
        assertThat(controller.snapshot.value.hopIssue).isEqualTo(HopIssue.CANCELLED)
        assertThat(controller.snapshot.value.hopFinishedAt).isNotNull()
        assertThat(controller.snapshot.value.hopRunning).isFalse()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
    }

    @Test fun anUnavailableTracerFinishesAndAllowsTheNextAttempt() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        controller.hops.tracer = HopTracer { _, _ -> throw SecurityException("synthetic-private-diagnostic") }
        controller.hops.refresh()
        runCurrent()
        assertThat(controller.snapshot.value.hopIssue).isEqualTo(HopIssue.UNAVAILABLE)
        assertThat(controller.snapshot.value.hops).isEmpty()
        assertThat(controller.snapshot.value.hopRunning).isFalse()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        controller.hops.tracer = CountingHopTracer()
        controller.hops.refresh()
        runCurrent()
        assertThat(controller.snapshot.value.hops).hasSize(1)
        assertThat(controller.snapshot.value.hopRunning).isFalse()
    }

    @Test fun changingNetworksStopsTheCurrentWalkAndPreservesOnlyObservedHops() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        val session = controller.snapshot.value.sessionHost
        assertThat(session).isNotEmpty()
        controller.hops.tracer = ProgressiveHopTracer()
        controller.hops.refresh()
        runCurrent()
        controller.onUnderlayRestored()
        advanceTimeBy(40)
        runCurrent()
        val old = controller.snapshot.value
        assertThat(old.hopHost).isEqualTo(session)
        assertThat(old.hopRunning).isFalse()
        assertThat(old.hopIssue).isEqualTo(HopIssue.NETWORK_CHANGED)
        assertThat(old.hops).hasSize(1)
        controller.hops.refresh()
        advanceTimeBy(40)
        runCurrent()
        assertThat(controller.snapshot.value.hopIssue).isNull()
        assertThat(controller.snapshot.value.hops).hasSize(2)
    }

    @Test fun aCancelledQueuedTraceCannotReplaceANewerOne() = runTest(dispatcher) {
        val controller = controller(this, RecordingBoxEngine(), 2_500)
        controller.hops.tracer = ProgressiveHopTracer()
        controller.hops.preview(OutboundEndpoint("old.example", 443))
        controller.hops.cancel()
        assertThat(controller.snapshot.value.hopHost).isEqualTo("old.example")
        assertThat(controller.snapshot.value.hopIssue).isEqualTo(HopIssue.CANCELLED)
        controller.hops.preview(OutboundEndpoint("new.example", 443))
        advanceTimeBy(40)
        runCurrent()
        val current = controller.snapshot.value
        assertThat(current.hopHost).isEqualTo("new.example")
        assertThat(current.hopIssue).isNull()
        assertThat(current.hops).hasSize(2)
    }

    @Test
    fun aLateTcpResultCompletesAPartialPathJustLikeAnEarlyResult() = runTest(dispatcher) {
        val reply = CompletableDeferred<Unit>()
        val controller = controller(
            this,
            RecordingBoxEngine(),
            hardStopTimeoutMs = 2_500,
            probes = ProbeResponses(
                dialer = OutboundDialer { _, _ ->
                    reply.await()
                    Result.success(Unit)
                },
            ),
        )
        controller.hops.tracer = HopTracer { _, _ ->
            listOf(
                HopStop(address = "192.0.2.1", country = null, timedOut = false),
                HopStop(address = null, country = null, timedOut = true),
            )
        }
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        controller.hops.refresh()
        runCurrent()
        val before = controller.snapshot.value
        assertThat(before.hops).hasSize(2)
        assertThat(before.hopRunning).isFalse()
        advanceTimeBy(110)
        reply.complete(Unit)
        runCurrent()
        val after = controller.snapshot.value
        assertThat(after.hopFinishedAt).isEqualTo(before.hopFinishedAt)
        assertThat(after.hops.take(2)).isEqualTo(before.hops)
        assertThat(after.hops).hasSize(3)
        assertThat(after.hops.last().address).isEqualTo(after.hopHost)
        assertThat(after.hops.last().synthetic).isTrue()
    }

    @Test
    fun connectDoesNotAwaitSlowHopWalkBeforeConnected() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val tracer = SlowHopTracer(delayMs = 60_000)
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(
                maxAttempts = 1,
                watchdogTimeoutMs = 120_000,
                connectTimeoutMs = 120_000,
            ),
        )
        controller.hops.tracer = tracer
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        // The path check goes past the VPN: connecting never starts it.
        assertThat(tracer.started).isFalse()
        controller.hops.refresh()
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.hopRunning).isTrue()
        assertThat(tracer.started).isTrue()
        assertThat(tracer.finished).isFalse()
        assertThat(controller.snapshot.value.hops).isEmpty()
    }

    @Test
    fun hopWalkPublishesPartialsWithoutBlockingConnect() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val tracer = ProgressiveHopTracer()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(
                maxAttempts = 1,
                watchdogTimeoutMs = 120_000,
                connectTimeoutMs = 120_000,
            ),
        )
        controller.hops.tracer = tracer
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        controller.hops.refresh()
        runCurrent()
        assertThat(controller.snapshot.value.hopRunning).isTrue()
        assertThat(controller.snapshot.value.hops).hasSize(1)
        assertThat(controller.snapshot.value.hops[0].timedOut).isTrue()
        testScheduler.advanceTimeBy(10)
        runCurrent()
        assertThat(controller.snapshot.value.hops).hasSize(2)
        assertThat(controller.snapshot.value.hops[1].address).isEqualTo("10.0.0.1")
        assertThat(controller.snapshot.value.hopRunning).isTrue()
        testScheduler.advanceTimeBy(10)
        runCurrent()
        assertThat(controller.snapshot.value.hopRunning).isFalse()
        assertThat(controller.snapshot.value.hops).hasSize(2)
    }

    @Test
    fun connectNeverTracesThePathOnItsOwnOnlyTheButtonDoes() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val tracer = CountingHopTracer()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(
                maxAttempts = 1,
                watchdogTimeoutMs = 120_000,
                connectTimeoutMs = 120_000,
            ),
        )
        controller.hops.tracer = tracer
        reachConnected(this, controller, engine)
        assertThat(tracer.calls).isEqualTo(0)
        assertThat(controller.snapshot.value.hops).isEmpty()
        assertThat(controller.snapshot.value.hopChecked).isFalse()

        testScheduler.advanceTimeBy(7_000)
        runCurrent()
        assertThat(tracer.calls).isEqualTo(0)
        assertThat(controller.snapshot.value.hops).isEmpty()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)

        controller.hops.refresh()
        runCurrent()
        assertThat(tracer.calls).isEqualTo(1)
        assertThat(controller.snapshot.value.hopChecked).isTrue()
        assertThat(controller.snapshot.value.hops.first().address).isEqualTo("example.com")
    }

    @Test
    fun retriesNeverTraceThePath() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val tracer = CountingHopTracer()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            probes = ProbeResponses(
                dialer = OutboundDialer { _, _ -> Result.failure(IllegalStateException("refused")) },
            ),
        )
        controller.hops.tracer = tracer
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)
        testScheduler.advanceTimeBy(60_000)
        runCurrent()
        assertThat(tracer.calls).isEqualTo(0)
        assertThat(controller.snapshot.value.hops).isEmpty()
    }

    @Test
    fun selectedServerCanBeTracedWithoutConnecting() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val tracer = CountingHopTracer()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        controller.hops.tracer = tracer

        controller.hops.preview(OutboundEndpoint("example.com", 443))
        runCurrent()

        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        assertThat(controller.snapshot.value.hopHost).isEqualTo("example.com")
        assertThat(controller.snapshot.value.hopChecked).isTrue()
        assertThat(tracer.calls).isEqualTo(1)
        assertThat(engine.startCount).isEqualTo(0)
    }
}

private class CountingHopTracer : HopTracer {
    var calls: Int = 0

    override suspend fun trace(target: OutboundEndpoint, dialOk: Boolean): List<HopStop> {
        calls += 1
        return listOf(HopStop(address = target.host, country = null, timedOut = !dialOk))
    }
}

/** Blocks for [delayMs] so Connect must not join the hop job to reach Connected. */
private class SlowHopTracer(private val delayMs: Long) : HopTracer {
    @Volatile
    var started: Boolean = false

    @Volatile
    var finished: Boolean = false

    override suspend fun trace(target: OutboundEndpoint, dialOk: Boolean): List<HopStop> {
        started = true
        delay(delayMs)
        finished = true
        return listOf(HopStop(address = target.host, country = null, timedOut = !dialOk))
    }
}

/** Emits one hop per short delay — progressive strip updates. */
private class ProgressiveHopTracer : HopTracer {
    override suspend fun trace(target: OutboundEndpoint, dialOk: Boolean): List<HopStop> =
        error("use traceLive")

    override suspend fun traceLive(
        target: OutboundEndpoint,
        dialOk: () -> Boolean,
        onPartial: suspend (List<HopStop>) -> Unit,
    ): List<HopStop> {
        val first = listOf(HopStop(address = null, country = null, timedOut = true))
        onPartial(first)
        delay(10)
        val second = first + HopStop(address = "10.0.0.1", country = "ru", timedOut = false)
        onPartial(second)
        delay(10)
        return second
    }
}
