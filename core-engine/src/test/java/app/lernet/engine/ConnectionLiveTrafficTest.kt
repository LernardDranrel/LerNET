package app.lernet.engine

import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.live.ChannelWatch
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveConnStatus
import app.lernet.engine.live.LiveVia
import app.lernet.engine.live.SilenceReport
import app.lernet.engine.net.OutboundDialer
import app.lernet.engine.policy.PathReading
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.engine.policy.VpnStatus
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionLiveTrafficTest : SimpleControllerFixture() {
    @Test fun awaitingAndRestoringTheLocalReaderNeverReconnectsOrClaimsAReplyFromCounters() = runTest(dispatcher) {
        val engine = RecordingBoxEngine().also { it.reportsIndividualConnections = true }
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        val status = EngineEvent.Status(100, 500, 140, 4300, 3)
        engine.emit(status)
        runCurrent()
        assertThat(controller.snapshot.value.reachability.name).isEqualTo("UNCHECKED")
        engine.emit(EngineEvent.Connections(true, listOf(proxyRow("first", 0))))
        engine.emit(EngineEvent.ConnectionFeedLost)
        engine.emit(EngineEvent.Connections(false, listOf(proxyRow("late", 230))))
        engine.emit(EngineEvent.StatusFeedLost)
        runCurrent()
        val interrupted = controller.snapshot.value
        assertThat(interrupted.restoringCounters).isTrue()
        assertThat(interrupted.downlinkBps).isEqualTo(0)
        assertThat(interrupted.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.liveFeed.rows.value).isEmpty()
        assertThat(controller.liveFeed.recovering.value).isTrue()
        assertThat(controller.liveFeed.journal.value.single().status.name).isEqualTo("UNOBSERVED")
        engine.emit(EngineEvent.Connections(true, listOf(proxyRow("first", 450))))
        engine.emit(status.copy(downlinkTotal = 6_000))
        runCurrent()
        assertThat(controller.snapshot.value.restoringCounters).isFalse()
        assertThat(controller.snapshot.value.reachability.name).isEqualTo("UNCHECKED")
        assertThat(controller.liveFeed.recovering.value).isFalse()
        assertThat(controller.liveFeed.journal.value).hasSize(1)
        engine.emit(EngineEvent.Connections(false, listOf(proxyRow("first", 470))))
        engine.emit(EngineEvent.ConnectionFeedLost, engine.lastIntent - 1)
        engine.emit(EngineEvent.StatusFeedLost, engine.lastIntent - 1)
        engine.emit(status.copy(downlinkTotal = 6_020))
        runCurrent()
        assertThat(controller.snapshot.value.reachability.name).isEqualTo("VERIFIED")
        assertThat(controller.liveFeed.recovering.value).isFalse()
        assertThat(controller.snapshot.value.restoringCounters).isFalse()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(engine.stopCount).isEqualTo(0)
    }

    @Test fun aDirectDownloadAndABoostReserveDoNotProveTheActiveCassetteWorks() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        engine.emit(
            EngineEvent.Connections(
                true,
                listOf(
                    proxyRow("direct", 2_000).copy(via = LiveVia.DIRECT, outbound = "direct"),
                    proxyRow("reserve", 5_000).copy(outbound = "boost-other"),
                )
            )
        )
        engine.emit(EngineEvent.Status(64, 128, 64, 7_000, 2))
        runCurrent()
        assertThat(controller.snapshot.value.reachability.name).isEqualTo("UNCHECKED")
        assertThat(controller.liveFeed.rows.value).hasSize(2)
        engine.emit(EngineEvent.Connections(false, listOf(proxyRow("first", 10).copy(via = LiveVia.OTHER))))
        engine.emit(EngineEvent.Status(64, 128, 74, 7_010, 3))
        runCurrent()
        assertThat(controller.snapshot.value.reachability.name).isEqualTo("VERIFIED")
        assertThat(controller.liveFeed.journal.value.last().observedExit).isEqualTo(sampleProfile().name)
    }

    @Test fun theFirstCounterAfterReconnectingCannotReplayAReplyFromThePreviousCore() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        engine.emit(EngineEvent.Connections(true, listOf(proxyRow("same", 2_000))))
        engine.emit(EngineEvent.Status(64, 128, 64, 2_000, 1))
        runCurrent()
        assertThat(controller.snapshot.value.reachability.name).isEqualTo("VERIFIED")
        val ticket = engine.lastIntent
        controller.disconnect()
        runCurrent()
        val leftOpen = controller.liveFeed.rows.value.any { it.status == LiveConnStatus.OPEN }
        advanceTimeBy(1_000)
        reachConnected(this, controller, engine)
        assertThat(controller.snapshot.value.reachability.name).isEqualTo("UNCHECKED")
        assertThat(leftOpen).isFalse()
        assertThat(controller.liveFeed.rows.value).isEmpty()
        engine.emit(EngineEvent.Connections(true, listOf(proxyRow("old", 3_000))), ticket)
        engine.emit(EngineEvent.Connections(false, listOf(proxyRow("same", 0))))
        engine.emit(EngineEvent.Status(64, 128, 128, 2_100, 1))
        runCurrent()
        assertThat(controller.snapshot.value.reachability.name).isEqualTo("UNCHECKED")
        engine.emit(EngineEvent.Connections(false, listOf(proxyRow("same", 8))))
        engine.emit(EngineEvent.Status(64, 128, 256, 2_108, 1))
        runCurrent()
        assertThat(controller.snapshot.value.reachability.name).isEqualTo("VERIFIED")
        assertThat(controller.liveFeed.rows.value.single().downlink).isEqualTo(8)
    }

    @Test
    fun connectionsEventFillsLiveFeed() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(
            EngineEvent.Connections(
                reset = true,
                rows = listOf(
                    LiveConn(
                        id = "c1",
                        app = "org.telegram.messenger",
                        uid = 10123,
                        destHost = "149.154.167.91",
                        destPort = 443,
                        domain = "telegram.org",
                        outbound = "proxy",
                        via = LiveVia.PROXY,
                        uplink = 100,
                        downlink = 200,
                    ),
                ),
            ),
        )
        runCurrent()
        assertThat(controller.liveFeed.rows.value).hasSize(1)
        assertThat(controller.liveFeed.liveText()).contains("org.telegram.messenger")
        assertThat(controller.liveFeed.liveText()).contains("telegram.org")
        assertThat(controller.liveFeed.recordedText()).isEmpty()
        controller.liveFeed.setRecording(true)
        engine.emit(
            EngineEvent.Connections(
                reset = false,
                rows = listOf(
                    LiveConn(
                        id = "c1",
                        app = "org.telegram.messenger",
                        uid = 10123,
                        destHost = "149.154.167.91",
                        destPort = 443,
                        domain = "telegram.org",
                        outbound = "proxy",
                        via = LiveVia.PROXY,
                        uplink = 300,
                        downlink = 400,
                    ),
                ),
            ),
        )
        runCurrent()
        assertThat(controller.liveFeed.recordedText()).contains("org.telegram.messenger")
    }

    @Test fun lateRowsCannotInventSilenceWhenThereIsNoNativeStart() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        runCurrent()
        engine.emit(EngineEvent.Connections(reset = true, rows = listOf(proxyRow("a", 0), proxyRow("b", 20))))
        runCurrent()
        assertThat(controller.snapshot.value.channel).isEqualTo(ChannelHealth.UNKNOWN)
        assertThat(controller.snapshot.value.pipeTunnelCount).isEqualTo(0)
    }

    @Test fun passiveProofCannotLeakFromThePreviousNetworkOrTheAppsPrivateListener() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        val old = proxyRow("same", 420)
        engine.emit(EngineEvent.Connections(true, listOf(old)))
        runCurrent() // Android reports a network change before the next status counter.
        controller.onUnderlayRestored()
        engine.emit(EngineEvent.Status(64, 128, 64, 420, 1))
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.CHECKING)
        engine.emit(EngineEvent.Connections(false, listOf(proxyRow("test", 501).copy(inbound = "mixed/app-in"))))
        engine.emit(EngineEvent.Status(64, 128, 64, 921, 2))
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.CHECKING)
        engine.emit(EngineEvent.Connections(false, listOf(old.copy(downlink = 440))))
        engine.emit(EngineEvent.Status(64, 128, 64, 941, 2))
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
        controller.disconnect()
    }

    @Test fun primaryTrafficThatRecoveredAfterAMissStopsAStaleConfirmation() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var checks = 0
        val controller = controller(
            this,
            engine,
            2_500,
            probes = ProbeResponses(
                tunnelHealthProbe = {
                    checks++
                    Result.failure(IllegalStateException("target"))
                },
            ),
        )
        reachConnected(this, controller, engine)
        advanceTimeBy(5_000)
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.RETRYING)
        engine.emit(EngineEvent.Connections(true, listOf(proxyRow("first", 420))))
        engine.emit(EngineEvent.Status(64, 128, 64, 420, 1))
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
        advanceTimeBy(10_000)
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
        assertThat(checks).isEqualTo(1)
        assertThat(engine.startCount).isEqualTo(1)
        controller.disconnect()
    }

    @Test fun waitsMatureWithoutAnotherDeltaAndResumeOnlyAfterANewUpload() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var online = true
        val controller = controller(
            this,
            engine,
            2_500,
            underlayAvailable = { online },
            probes = ProbeResponses(tunnelHealthProbe = { Result.success(70L) }),
        )
        reachConnected(this, controller, engine)
        advanceTimeBy(5_000)
        runCurrent()
        val pending = proxyRow("held", 0)
        val status = EngineEvent.Status(0, 0, 94, 128, 1)
        engine.emit(EngineEvent.Connections(true, listOf(pending)))
        runCurrent()
        assertThat(controller.snapshot.value.reportedChannel).isEqualTo(ChannelHealth.UNKNOWN)
        advanceTimeBy(TunnelProbeSchedule.SILENCE_MS - 1)
        engine.emit(status)
        runCurrent()
        assertThat(controller.snapshot.value.liveReplies?.delayed).isEqualTo(0)
        advanceTimeBy(1)
        engine.emit(status)
        runCurrent()
        assertThat(controller.snapshot.value.liveReplies?.delayed).isEqualTo(1)
        assertThat(controller.snapshot.value.reportedChannel).isEqualTo(ChannelHealth.PIPE_SILENT)
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
        controller.onWatchdogMiss()
        runCurrent()
        assertThat(controller.snapshot.value.hold).isNull()
        online = false
        controller.onUnderlayLost()
        assertThat(controller.snapshot.value.reportedChannel).isEqualTo(ChannelHealth.UNKNOWN)
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.WAITING_NETWORK)
        online = true
        controller.onUnderlayRestored()
        advanceTimeBy(5_000)
        runCurrent()
        engine.emit(EngineEvent.Connections(false, listOf(pending)))
        advanceTimeBy(10_000)
        engine.emit(status)
        runCurrent()
        assertThat(controller.snapshot.value.liveReplies?.delayed).isEqualTo(0)
        engine.emit(EngineEvent.Connections(false, listOf(pending.copy(uplink = 80))))
        advanceTimeBy(10_000)
        engine.emit(status)
        runCurrent()
        assertThat(controller.snapshot.value.liveReplies?.delayed).isEqualTo(1)
        engine.emit(EngineEvent.ConnectionFeedLost)
        runCurrent()
        assertThat(controller.snapshot.value.liveReplies).isNull()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
        controller.disconnect()
    }

    @Test fun aRecoveredFlowDuringTheSecondProbeKeepsItsCassetteAndTheProbeFailureIsStillVisible() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var checks = 0
        val controller = controller(
            this,
            engine,
            2_500,
            probes = ProbeResponses(
                tunnelHealthProbe = {
                    if (++checks > 1) delay(2_000)
                    Result.failure(IllegalStateException("target"))
                },
            ),
        )
        reachConnected(this, controller, engine)
        advanceTimeBy(9_000)
        runCurrent()
        assertThat(checks).isEqualTo(2)
        engine.emit(EngineEvent.Connections(true, listOf(proxyRow("first", 420))))
        engine.emit(EngineEvent.Status(64, 128, 64, 420, 1))
        advanceTimeBy(3_000)
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
        assertThat(controller.snapshot.value.tunnelLatencyMs).isNull()
        val reading = controller.pathReading.value as PathReading.Result
        assertThat(reading.latencyMs).isNull()
        assertThat(engine.startCount).isEqualTo(1)
        controller.disconnect()
    }

    @Test fun anOpeningSocketCannotTurnAVerifiedSessionIntoAnOutage() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var checks = 0
        val controller = controller(
            this,
            engine,
            2_500,
            probes = ProbeResponses(
                tunnelHealthProbe = {
                    checks++
                    Result.success(76L)
                },
            ),
        )
        reachConnected(this, controller, engine)
        advanceTimeBy(5_000)
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
        engine.emit(EngineEvent.Connections(true, listOf(proxyRow("first", 0))))
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
        advanceTimeBy(350)
        engine.emit(EngineEvent.Connections(false, listOf(proxyRow("first", 80))))
        runCurrent()
        assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
        assertThat(controller.snapshot.value.tunnelLatencyMs).isEqualTo(76L)
        assertThat(checks).isEqualTo(1)
        controller.disconnect()
    }

    @Test fun liveWaitCountsUseTheLastOpenPrimaryObservationEvenOnUnrelatedDeltas() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        val a = proxyRow("a", 0)
        val b = proxyRow("b", 50)
        val direct = proxyRow("direct", 10).copy(via = LiveVia.DIRECT, outbound = "direct")
        engine.emit(EngineEvent.Connections(true, listOf(a, b)))
        engine.emit(EngineEvent.Connections(false, listOf(direct)))
        runCurrent()
        assertThat(controller.snapshot.value.pipeTunnelCount).isEqualTo(2)
        assertThat(controller.snapshot.value.pipeSilentCount).isEqualTo(1)
        engine.emit(EngineEvent.Connections(false, listOf(a, a.copy(status = LiveConnStatus.UNFINISHED))))
        runCurrent()
        assertThat(controller.snapshot.value.pipeTunnelCount).isEqualTo(1)
        assertThat(controller.snapshot.value.pipeSilentCount).isEqualTo(0)
        engine.emit(EngineEvent.Connections(true, listOf(a)))
        runCurrent()
        engine.emit(EngineEvent.Connections(true, emptyList()))
        runCurrent()
        assertThat(controller.snapshot.value.pipeTunnelCount).isEqualTo(0)
        assertThat(controller.snapshot.value.channel).isNotEqualTo(ChannelHealth.TUNNEL_DEAD)
        controller.disconnect()
    }

    @Test fun noTcpTimeIsInventedForADatagramOrAnUnverifiableEndpoint() = runTest(dispatcher) {
        for (obfuscated in listOf(false, true)) {
            var dials = 0
            val engine = RecordingBoxEngine()
            val controller = controller(
                this,
                engine,
                2_500,
                probes = ProbeResponses(
                    tunnelHealthProbe = { Result.success(93L) },
                    dialer = OutboundDialer { _, _ ->
                        dials++
                        Result.success(Unit)
                    },
                ),
            )
            val source = sampleProfile()
            val extra = if (obfuscated) ""","obfs":{"type":"salamander","password":"fixture"}""" else ""
            val json = """{"type":"hysteria2","tag":"proxy","server":"example.com","server_port":443,"password":"fixture"$extra}"""
            val profile = source.copy(outbounds = listOf(source.outbounds.single().copy(type = "hysteria2", singBoxJson = json)))
            controller.connect(profile, catchAllNodes(), RunMode.FULL_VPN)
            runCurrent()
            assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
            assertThat(dials).isEqualTo(if (obfuscated) 0 else 1)
            assertThat(controller.snapshot.value.serverTcpMs).isNull()
            advanceTimeBy(5_000)
            runCurrent()
            assertThat(controller.snapshot.value.vpnStatus).isEqualTo(VpnStatus.ONLINE)
            assertThat(controller.snapshot.value.tunnelLatencyMs).isEqualTo(93L)
            assertThat(controller.snapshot.value.serverTcpMs).isNull()
            controller.disconnect()
            runCurrent()
        }
    }

    @Test
    fun statusTickKeepsPartialSilenceCounts() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            2_500,
            probes = ProbeResponses(
                dialer = OutboundDialer { _, _ ->
                    delay(1_000)
                    Result.success(Unit)
                },
            ),
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.Connections(reset = true, rows = listOf(proxyRow("a", 0), proxyRow("b", 20))))
        runCurrent()
        assertThat(controller.snapshot.value.channel).isEqualTo(ChannelHealth.PIPE_SILENT)
        assertThat(controller.snapshot.value.pipeSilentCount).isEqualTo(1)
        assertThat(controller.snapshot.value.pipeTunnelCount).isEqualTo(2)
        engine.emit(EngineEvent.Status(0, 0, 0, 0, 2))
        runCurrent()
        assertThat(controller.snapshot.value.pipeSilentCount).isEqualTo(1)
        assertThat(controller.snapshot.value.pipeTunnelCount).isEqualTo(2)
        assertThat(controller.snapshot.value.channel).isEqualTo(ChannelHealth.PIPE_SILENT)
        controller.disconnect()
    }

    @Test
    fun connectedStatusTickKeepsPartialSilence() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        engine.emit(EngineEvent.Connections(reset = true, rows = listOf(proxyRow("a", 0), proxyRow("b", 20))))
        runCurrent()
        val partial = controller.snapshot.value
        assertThat(partial.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(partial.channel).isEqualTo(ChannelHealth.PIPE_SILENT)
        assertThat(partial.pipeSilentCount).isEqualTo(1)
        assertThat(partial.pipeTunnelCount).isEqualTo(2)
        assertThat(ChannelWatch.silenceReport(partial.channel, partial.pipeSilentCount, partial.pipeTunnelCount))
            .isEqualTo(SilenceReport.PARTIAL)
        engine.emit(EngineEvent.Status(64, 128, 64, 128, 2))
        runCurrent()
        val after = controller.snapshot.value
        assertThat(after.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(after.channel).isEqualTo(ChannelHealth.PIPE_SILENT)
        assertThat(after.pipeSilentCount).isEqualTo(1)
        assertThat(after.pipeTunnelCount).isEqualTo(2)
        assertThat(ChannelWatch.silenceReport(after.channel, after.pipeSilentCount, after.pipeTunnelCount))
            .isEqualTo(SilenceReport.PARTIAL)
    }

    @Test
    fun connectedStatusTickKeepsFullSilence() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        engine.emit(EngineEvent.Connections(reset = true, rows = listOf(proxyRow("a", 0), proxyRow("b", 0))))
        runCurrent()
        val dead = controller.snapshot.value
        assertThat(dead.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(dead.channel).isEqualTo(ChannelHealth.TUNNEL_DEAD)
        assertThat(dead.pipeSilentCount).isEqualTo(2)
        assertThat(dead.pipeTunnelCount).isEqualTo(2)
        assertThat(ChannelWatch.silenceReport(dead.channel, dead.pipeSilentCount, dead.pipeTunnelCount))
            .isEqualTo(SilenceReport.ALL)
        engine.emit(EngineEvent.Status(0, 0, 0, 0, 2))
        runCurrent()
        val after = controller.snapshot.value
        assertThat(after.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(after.channel).isEqualTo(ChannelHealth.TUNNEL_DEAD)
        assertThat(after.pipeSilentCount).isEqualTo(2)
        assertThat(after.pipeTunnelCount).isEqualTo(2)
        assertThat(ChannelWatch.silenceReport(after.channel, after.pipeSilentCount, after.pipeTunnelCount))
            .isEqualTo(SilenceReport.ALL)
    }
}
