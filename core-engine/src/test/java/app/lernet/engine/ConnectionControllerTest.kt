package app.lernet.engine

import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.engine.boost.BoostMember
import app.lernet.engine.boost.BoostRequest
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.live.ChannelWatch
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveVia
import app.lernet.engine.live.SilenceReport
import app.lernet.engine.net.HopStop
import app.lernet.engine.net.HopTracer
import app.lernet.engine.net.OutboundDialer
import app.lernet.engine.net.OutboundEndpoint
import app.lernet.engine.net.VpnGuard
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.QuickResult
import kotlinx.coroutines.flow.map
import app.lernet.engine.policy.ManualFailoverGroup
import app.lernet.engine.policy.ReconnectSettings
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionControllerTest {
    private val dispatcher = StandardTestDispatcher()

    @Test fun rejectedBoostPlanStillStartsThePrimaryAndReportsThePause() = runTest(dispatcher) {
        val engine = RecordingBoxEngine().also { it.acceptBoost = false }
        val profile = sampleProfile()
        val primary = requireNotNull(profile.selectedOutbound())
        val service = requireNotNull(BoostService.draft("mail", "Почта", "mail.example", ""))
        val request = BoostRequest("test-folder", FolderBoost(enabled = true, services = listOf(service)), emptyMap(),
            profile.id, listOf(BoostMember(profile.id, primary), BoostMember("backup", primary.copy(id = "backup-exit"))))
        val runtime = BoostRuntime(backgroundScope, dispatcher = dispatcher)
        var stored: SimpleSessionConfig? = null
        val controller = ConnectionController(engine, backgroundScope, boostRuntime = runtime, boostForProfile = { request },
            persistSessionIntent = { stored = it })
        controller.connect(profile, catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(engine.checkedBoostJson).hasSize(3)
        assertThat(engine.checkedBoostJson[0]).contains("mail.example")
        assertThat(engine.checkedBoostJson[1]).contains("mail.example")
        assertThat(engine.checkedBoostJson[2]).doesNotContain("mail.example")
        assertThat(engine.startedConfigs.single()).doesNotContain("mail.example")
        assertThat(stored?.compiledJson).isEqualTo(engine.startedConfigs.single())
        assertThat(stored?.boostPause?.folderId).isEqualTo(request.folderId)
        assertThat(runtime.activity.value.pauseReason).contains("основной конфиг")
        controller.disconnect()
        runCurrent()
        assertThat(runtime.activity.value.pauseReason).isNull()
    }

    @Test fun changingAWorkingSessionAcknowledgesTheRequestedProfileAndReportsEngineRefusal() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        val backup = sampleProfile().copy(id = "backup", name = "Резерв")
        val oldEpoch = engine.lastIntent
        val attempt = controller.reserveQuick(backup.id, controller.intentEpoch)
        controller.connect(backup, catchAllNodes(), RunMode.FULL_VPN, quick = attempt)
        runCurrent()
        engine.emit(EngineEvent.Failed(ConnectionCause.TlsFailure("obsolete")), oldEpoch)
        engine.emit(EngineEvent.Connections(true, listOf(proxyRow("stale", 500))), oldEpoch)
        engine.emit(EngineEvent.Status(100, 500, 100, 500, 1), oldEpoch)
        runCurrent()
        assertThat(attempt.result.isActive).isTrue()
        engine.emit(EngineEvent.Connections(reset = true, rows = listOf(proxyRow("target", 90))))
        runCurrent()
        engine.emit(EngineEvent.Status(64, 128, 64, 128, 1))
        advanceTimeBy(TunnelProbeSchedule.SILENCE_MS + 1_000); runCurrent()
        assertThat(attempt.await()).isEqualTo(QuickResult.Connected)
        assertThat(controller.snapshot.value.activeProfileId).isEqualTo(backup.id)

        val invalid = sampleProfile().copy(id = "invalid", outbounds = emptyList())
        val rejected = controller.reserveQuick(invalid.id, controller.intentEpoch)
        val starts = engine.startCount
        controller.connect(invalid, catchAllNodes(), RunMode.FULL_VPN, quick = rejected)
        assertThat((rejected.await() as QuickResult.Refused).reason).contains("outbound")
        assertThat(engine.startCount).isEqualTo(starts)
        assertThat(attempt.await()).isEqualTo(QuickResult.Connected)
        controller.disconnect()
    }

    @Test fun sameMemberOldRunAndLateEventsCannotCompleteANewReceipt() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        val old = engine.lastIntent
        val member = sampleProfile()
        val attempt = controller.reserveQuick(member.id, old)
        controller.connect(member, catchAllNodes(), RunMode.FULL_VPN, quick = attempt)
        runCurrent()
        engine.emit(EngineEvent.Failed(ConnectionCause.ServiceRevoked), old)
        engine.emit(EngineEvent.Status(900, 900, 900, 900, 3), old)
        runCurrent()
        assertThat(attempt.result.isActive).isTrue()
        engine.emit(EngineEvent.Failed(ConnectionCause.VpnPermissionDenied))
        runCurrent()
        assertThat(attempt.await()).isEqualTo(QuickResult.Refused(ConnectionCause.VpnPermissionDenied.titleRu()))
        controller.disconnect()
        assertThat(attempt.await()).isEqualTo(QuickResult.Refused(ConnectionCause.VpnPermissionDenied.titleRu()))
    }

    @Test fun stopRevokesAnUnstartedChoiceAndAnAlreadyLaunchedChoice() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500)
        reachConnected(this, controller, engine)
        val target = sampleProfile().copy(id = "reserve")
        val waiting = controller.reserveQuick(target.id, controller.intentEpoch)
        controller.disconnect(); runCurrent()
        controller.connect(target, catchAllNodes(), RunMode.FULL_VPN, quick = waiting)
        runCurrent()
        assertThat(waiting.await()).isEqualTo(QuickResult.Refused("Сеанс остановлен."))
        assertThat(engine.startCount).isEqualTo(1)
        reachConnected(this, controller, engine)
        val active = controller.reserveQuick(target.id, controller.intentEpoch)
        controller.connect(target, catchAllNodes(), RunMode.FULL_VPN, quick = active); runCurrent()
        val retired = engine.lastIntent
        controller.disconnect()
        engine.emit(EngineEvent.Failed(ConnectionCause.TlsFailure("late")), retired)
        runCurrent()
        assertThat(active.await()).isEqualTo(QuickResult.Refused("Сеанс остановлен."))
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
    }

    @Test
    fun persistentSystemRestoreUsesExactCompiledSessionAndRespectsIntentGate() = runTest(dispatcher) {
        var stored: SimpleSessionConfig? = null
        val first = RecordingBoxEngine()
        val controller = controller(this, first, 2_500, persist = { stored = it })
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN,
            defaults = EngineDefaults(directDnsServer = "9.9.9.9"))
        runCurrent()
        val saved = requireNotNull(stored)
        val second = RecordingBoxEngine()
        val restored = controller(this, second, 2_500)
        assertThat(restored.resumePersistentSession(saved) { false }).isFalse()
        assertThat(second.startCount).isEqualTo(0)
        assertThat(restored.resumePersistentSession(saved) { true }).isTrue()
        runCurrent()
        assertThat(second.startedConfigs.single()).isEqualTo(first.startedConfigs.single())
        assertThat(restored.snapshot.value.mode).isEqualTo(RunMode.FULL_VPN)
        assertThat(restored.snapshot.value.activeProfileId).isEqualTo(saved.profileId)
        controller.disconnect()
        runCurrent()
        assertThat(stored).isNull()
    }

    @Test
    fun stopDuringDurableStartWritePreventsQueuedEngineStartAndClearsIntent() = runTest(dispatcher) {
        val writeGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var stored: SimpleSessionConfig? = null
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500, persist = {
            if (it != null) writeGate.await()
            stored = it
        })
        val connecting = async { controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN) }
        runCurrent()
        val stopping = async { controller.disconnect() }
        runCurrent()
        writeGate.complete(Unit)
        connecting.await()
        stopping.await()
        runCurrent()
        assertThat(stored).isNull()
        assertThat(engine.startCount).isEqualTo(0)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
    }

    @Test
    fun failedSessionPersistencePreventsEngineStartWithoutThrowing() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500, persist = { throw java.io.IOException("disk unavailable") })
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(0)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.FAILED)
    }

    @Test
    fun failedIntentClearCannotPreventManualStop() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500, persist = {
            if (it == null) throw java.io.IOException("disk unavailable")
        })
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        controller.disconnect()
        runCurrent()
        assertThat(engine.stopCount).isAtLeast(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        advanceTimeBy(20_000)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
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
    fun failedModeSwitchRestoresExactEffectiveJsonAndPriorProxyMode() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.PROXY, defaults = EngineDefaults(directDnsServer = "9.9.9.9"))
        runCurrent()
        val actualJson = engine.startedConfigs.single()
        val point = requireNotNull(controller.suspendForModeSwitch())
        runCurrent()
        assertThat(controller.restoreAfterModeSwitch(point, { true })).isTrue()
        assertThat(engine.startedConfigs.last()).isEqualTo(actualJson)
        assertThat(controller.snapshot.value.activeProfileId).isEqualTo("p1")
        assertThat(controller.snapshot.value.mode).isEqualTo(RunMode.PROXY)
    }

    @Test
    fun explicitNewStopPreventsRestoringOldSimpleSession() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        val point = requireNotNull(controller.suspendForModeSwitch())
        runCurrent()
        controller.disconnect()
        runCurrent()
        assertThat(controller.restoreAfterModeSwitch(point, { true })).isFalse()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
    }

    @Test
    fun automaticExpertStartBudgetTimeoutCanRestorePriorModeAfterCleanup() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        val point = requireNotNull(controller.suspendForModeSwitch())
        runCurrent()
        var restored = false
        try {
            withTimeout(50) { delay(100) }
        } catch (_: TimeoutCancellationException) {
            restored = withContext(NonCancellable) { controller.restoreAfterModeSwitch(point, { true }) }
        }
        assertThat(restored).isTrue()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.mode).isEqualTo(point.mode)
    }

    @Test
    fun newerModeIntentRejectsRollbackWithoutRestartingNativeEngine() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        val point = requireNotNull(controller.suspendForModeSwitch())
        runCurrent()
        assertThat(controller.restoreAfterModeSwitch(point, { false })).isFalse()
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test
    fun supersededModeSwitchDoesNotDisconnectTheStillActiveSimpleVpn() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        val outcome = runCatching { controller.suspendForModeSwitch { false } }
        assertThat(outcome.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(engine.stopCount).isEqualTo(0)
    }

    @Test
    fun failedHttpsProofDoesNotClaimOldSimpleConnectionRestored() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(probeResult = Result.failure(IllegalStateException("HTTPS unavailable")))
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        val point = requireNotNull(controller.suspendForModeSwitch())
        runCurrent()
        assertThat(controller.restoreAfterModeSwitch(point, { true })).isFalse()
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
    }

    @Test
    fun cancelledRollbackStopsOnlyItsOwnRestoration() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(hangStartNumber = 2)
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        val point = requireNotNull(controller.suspendForModeSwitch())
        runCurrent()
        val rollback = async { controller.restoreAfterModeSwitch(point, { true }) }
        runCurrent()
        assertThat(engine.startCount).isEqualTo(2)
        rollback.cancelAndJoin()
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        assertThat(engine.stopCount).isAtLeast(2)
    }

    @Test
    fun newerSimpleSelectionIsNotOverwrittenByOldRollback() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        val point = requireNotNull(controller.suspendForModeSwitch())
        runCurrent()
        val second = sampleProfile().copy(
            id = "p2", selectedOutboundId = "out-2",
            outbounds = sampleProfile().outbounds.map {
                it.copy(id = "out-2")
            }
        )
        controller.connect(second, catchAllNodes().map { it.copy(profileId = "p2") }, RunMode.PROXY)
        runCurrent()
        assertThat(controller.restoreAfterModeSwitch(point, { true })).isFalse()
        assertThat(controller.snapshot.value.activeProfileId).isEqualTo("p2")
        assertThat(controller.snapshot.value.mode).isEqualTo(RunMode.PROXY)
        assertThat(engine.startCount).isEqualTo(2)
    }

    @Test
    fun startupProbeWaitsForSlowNetworkAndNoDirectLatencyDialFollows() = runTest(dispatcher) {
        val timeouts = mutableListOf<Int>()
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            dialer = OutboundDialer { _, timeout ->
                timeouts += timeout
                Result.success(Unit)
            },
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
            this, engine, hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 60_000),
            tunnelHealthProbe = {
                checks++
                Result.failure(IllegalStateException("HTTP 504"))
            },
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
        assertThat(held.hold).isEqualTo(app.lernet.engine.policy.LinkHold.JAMMED)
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
            this, engine, hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 600_000),
            tunnelHealthProbe = {
                checks++
                Result.success(42L)
            },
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

    @Test
    fun repeatedHandshakeResetsHoldTheConnectionAndAskForACheck() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var checks = 0
        val controller = controller(
            this, engine, hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 600_000),
            tunnelHealthProbe = {
                checks++
                Result.success(40L)
            },
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        repeat(3) {
            engine.emit(EngineEvent.LogLine("ERROR connection: open connection to example.org:443 using outbound/selector[lernet-site-probe-1]: tls handshake: connection reset by peer"))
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
        assertThat(snap.hold).isEqualTo(app.lernet.engine.policy.LinkHold.JAMMED)
        assertThat(engine.startCount).isEqualTo(1)
        testScheduler.advanceTimeBy(1_100)
        runCurrent()
        assertThat(checks).isEqualTo(1)
        // The check passed: the hold goes away.
        assertThat(controller.snapshot.value.hold).isNull()
    }

    @Test
    fun groupFailoverProbesAndLoadsTheSelectedProfile() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val first = sampleProfile()
        val second = first.copy(
            id = "p2",
            name = "резерв",
            selectedOutboundId = "out-2",
            outbounds = first.outbounds.map {
                it.copy(id = "out-2", singBoxJson = it.singBoxJson.replace("example.com", "backup.example.com"))
            },
        )
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        var selected: String? = null
        controller.setFailoverHandlers(
            resolve = { id -> if (id == "out-2") second to catchAllNodes().map { it.copy(profileId = "p2") } else null },
            onSelected = { selected = it },
        )
        controller.updateSettings(
            reconnect = ReconnectSettings(maxAttempts = 1),
            failoverEnabled = true,
            group = ManualFailoverGroup("g", "Резерв", listOf("out-1", "out-2")),
        )
        controller.connect(
            first, catchAllNodes(), RunMode.FULL_VPN,
            defaults = EngineDefaults(tunMtu = 1380, directDnsServer = "9.9.9.9")
        )
        runCurrent()
        controller.onEngineSignal(ConnectionCause.DialFailure("network down"))
        runCurrent()
        assertThat(selected).isEqualTo("p2")
        assertThat(controller.snapshot.value.activeProfileId).isEqualTo("p2")
        assertThat(controller.snapshot.value.activeOutboundId).isEqualTo("out-2")
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.banner?.groupName).isEqualTo("Резерв")
        assertThat(engine.startCount).isEqualTo(2)
        assertThat(engine.startedConfigs).hasSize(2)
        engine.startedConfigs.forEach { config ->
            assertThat(config).contains("\"mtu\":1380")
            assertThat(config).contains("9.9.9.9")
        }
    }

    @Test
    fun deadConfigWithLiveNetworkSwitchesWithoutRetryBurst() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val first = sampleProfile()
        val second = first.copy(id = "p2", name = "резерв", selectedOutboundId = "out-2",
            outbounds = first.outbounds.map { it.copy(id = "out-2", singBoxJson = it.singBoxJson.replace("example.com", "backup.example.com")) })
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        var selected: String? = null
        controller.setFailoverHandlers(
            resolve = { id -> if (id == "out-2") second to catchAllNodes().map { it.copy(profileId = "p2") } else null },
            onSelected = { selected = it },
        )
        controller.updateSettings(ReconnectSettings(maxAttempts = 5), failoverEnabled = true,
            group = ManualFailoverGroup("g", "Резерв", listOf("out-1", "out-2")))
        controller.connect(first, catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("HTTP 504"))
        runCurrent()
        assertThat(selected).isEqualTo("p2")
        assertThat(engine.startCount).isEqualTo(2)
    }

    @Test
    fun failoverTriesTheBackupVerifiedInBackgroundFirst() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val first = sampleProfile()
        fun backup(n: Int) = first.copy(id = "p$n", name = "резерв $n", selectedOutboundId = "out-$n",
            outbounds = first.outbounds.map { it.copy(id = "out-$n", singBoxJson = it.singBoxJson.replace("example.com", "b$n.example.com")) })
        val checked = mutableListOf<String>()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500,
            backupProbe = { endpoint, _, userAsked ->
                assertThat(userAsked).isFalse()
                checked += endpoint.host
                app.lernet.engine.net.BackupProbeResult(ok = endpoint.host.startsWith("b3"), latencyMs = 50, throughTunnel = true)
            })
        var selected: String? = null
        controller.setFailoverHandlers(
            resolve = { id -> when (id) {
                "out-2" -> backup(2) to catchAllNodes().map { it.copy(profileId = "p2") }
                "out-3" -> backup(3) to catchAllNodes().map { it.copy(profileId = "p3") }
                else -> null
            } },
            onSelected = { selected = it },
        )
        controller.updateSettings(ReconnectSettings(maxAttempts = 5), failoverEnabled = true,
            group = ManualFailoverGroup("g", "Резерв", listOf("out-1", "out-2", "out-3")))
        controller.connect(first, catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        testScheduler.advanceTimeBy(2_100)
        runCurrent()
        // One at a time, in rotation, never the active config.
        assertThat(checked).containsExactly("b2.example.com", "b3.example.com").inOrder()
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("HTTP 504"))
        runCurrent()
        assertThat(selected).isEqualTo("p3")
    }

    @Test
    fun whenEveryBackupIsDownTheSnapshotListsWhatWasTried() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(standbyProbe = { Result.failure(java.net.SocketTimeoutException("timeout")) })
        val first = sampleProfile()
        fun backup(n: Int) = first.copy(id = "p$n", name = "резерв $n", selectedOutboundId = "out-$n",
            outbounds = first.outbounds.map { it.copy(id = "out-$n", singBoxJson = it.singBoxJson.replace("example.com", "b$n.example.com")) })
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 5, watchdogTimeoutMs = 600_000),
            dialer = OutboundDialer { target, _ ->
                if (target.host.startsWith("b")) Result.failure(java.net.SocketTimeoutException("timeout")) else Result.success(Unit)
            })

        controller.setFailoverHandlers(
            resolve = { id -> when (id) {
                "out-2" -> backup(2) to catchAllNodes().map { it.copy(profileId = "p2") }
                "out-3" -> backup(3) to catchAllNodes().map { it.copy(profileId = "p3") }
                else -> null
            } },
            onSelected = {},
        )
        controller.updateSettings(ReconnectSettings(maxAttempts = 5, watchdogTimeoutMs = 600_000), failoverEnabled = true,
            group = ManualFailoverGroup("g", "Резерв", listOf("out-1", "out-2", "out-3")))
        controller.connect(first, catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("HTTP 504"))
        testScheduler.advanceTimeBy(5_000)
        runCurrent()
        val tried = controller.snapshot.value.tried
        assertThat(tried).isNotNull()
        assertThat(tried!!.attempts.map { it.name }).containsAtLeast("резерв 2", "резерв 3")
        // The config that failed first is listed first, with its own reason.
        assertThat(tried.attempts.first().name).isEqualTo(first.name)
        assertThat(tried.attempts.first().reason).isEqualTo("сервер отвечает, но трафик через него не идёт")
        assertThat(tried.attempts.single { it.name == "резерв 2" }.reason).isEqualTo("нет ответа · время истекло")
        assertThat(controller.snapshot.value.state).isNotEqualTo(ConnectionState.DISCONNECTED)
        // Traffic through the tunnel again: the report goes away.
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        assertThat(controller.snapshot.value.tried).isNull()
    }

    @Test
    fun noNetworkHoldsTheConfigAndSaysSo() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var online = true
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 600_000), underlayAvailable = { online })
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        online = false
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("timeout"))
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        assertThat(controller.snapshot.value.waitingForNetwork).isTrue()
        assertThat(engine.startCount).isEqualTo(1)
        online = true
        controller.onUnderlayRestored()
        runCurrent()
        assertThat(controller.snapshot.value.waitingForNetwork).isFalse()
    }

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
    fun probeFailureRetriesWithoutClaimingConnected() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(probeResult = Result.failure(IllegalStateException("reality handshake timeout")))
        val controller = controller(
            this,
            engine,
            hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 20_000, connectTimeoutMs = 15_000),
            l7UrlTestEnabled = true,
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
        assertThat(controller.snapshot.value.hold).isEqualTo(app.lernet.engine.policy.LinkHold.JAMMED)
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
            l7UrlTestEnabled = false,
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
            dialer = OutboundDialer { _, _ -> Result.failure(IllegalStateException("protected dial refused")) },
            l7UrlTestEnabled = false,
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
            dialer = OutboundDialer { _, _ ->
                Result.failure(Exception(VpnGuard.PROTECT_FALSE))
            },
            l7UrlTestEnabled = false,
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
    fun deadConfigChecksBackupsThroughTheRunningCoreAndSwitchesToOneThatAnswers() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(standbyProbe = { tag ->
            if (tag == "standby-2") Result.success(120) else Result.failure(java.net.SocketTimeoutException("timeout"))
        })
        val first = sampleProfile()
        fun backup(n: Int) = first.copy(
            id = "p$n", name = "резерв $n", selectedOutboundId = "out-$n",
            outbounds = first.outbounds.map {
                it.copy(id = "out-$n", singBoxJson = it.singBoxJson.replace("example.com", "b$n.example.com"))
            }
        )
        val dialed = mutableListOf<String>()
        val controller = controller(
            this, engine, hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 5, watchdogTimeoutMs = 600_000),
            dialer = OutboundDialer { target, _ ->
                dialed += target.host
                Result.success(Unit)
            }
        )
        var selected: String? = null
        controller.setFailoverHandlers(
            resolve = { id ->
                when (id) {
                    "out-2" -> backup(2) to catchAllNodes().map { it.copy(profileId = "p2") }
                    "out-3" -> backup(3) to catchAllNodes().map { it.copy(profileId = "p3") }
                    else -> null
                }
            },
            onSelected = { selected = it },
        )
        controller.updateSettings(
            ReconnectSettings(maxAttempts = 5, watchdogTimeoutMs = 600_000), failoverEnabled = true,
            group = ManualFailoverGroup("g", "Резерв", listOf("out-1", "out-2", "out-3"))
        )
        controller.connect(first, catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        // The backups ride along in the core as standby outbounds, not used by any route.
        assertThat(engine.startedConfigs.single()).contains("\"standby-")
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        val dialsBefore = dialed.size
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("HTTP 504"))
        runCurrent()
        // A real handshake through the core, one candidate at a time; no bare TCP dial.
        assertThat(engine.probedTags.filter { it.startsWith("standby-") }).containsExactly("standby-1", "standby-2").inOrder()
        // The only dial after that is the new config's own start, never the dead candidate.
        assertThat(dialed.drop(dialsBefore)).doesNotContain("b2.example.com")
        assertThat(selected).isEqualTo("p3")
        assertThat(engine.startCount).isEqualTo(2)
        // The dead config rests before it may be tried again; the dead backup too.
        assertThat(controller.penalties.isResting("out-1", testScheduler.currentTime)).isTrue()
        assertThat(controller.penalties.isResting("out-2", testScheduler.currentTime)).isTrue()
        assertThat(controller.penalties.isResting("out-3", testScheduler.currentTime)).isFalse()
    }

    @Test
    fun whenNoBackupAnswersThroughTheCoreTheCoreIsKept() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(standbyProbe = { Result.failure(java.net.SocketTimeoutException("timeout")) })
        val first = sampleProfile()
        val second = first.copy(
            id = "p2", name = "резерв", selectedOutboundId = "out-2",
            outbounds = first.outbounds.map {
                it.copy(id = "out-2", singBoxJson = it.singBoxJson.replace("example.com", "b2.example.com"))
            }
        )
        val controller = controller(
            this, engine, hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 5, watchdogTimeoutMs = 600_000)
        )
        controller.setFailoverHandlers(
            resolve = { id -> if (id == "out-2") second to catchAllNodes().map { it.copy(profileId = "p2") } else null },
            onSelected = {},
        )
        controller.updateSettings(
            ReconnectSettings(maxAttempts = 5, watchdogTimeoutMs = 600_000), failoverEnabled = true,
            group = ManualFailoverGroup("g", "Резерв", listOf("out-1", "out-2"))
        )
        controller.connect(first, catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("HTTP 504"))
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(engine.stopCount).isEqualTo(0)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        // A second death report right away does not check the same resting backup again (no A↔B loop).
        val probes = engine.probedTags.size
        controller.onEngineSignal(ConnectionCause.TunnelHealthFailed("HTTP 504"))
        runCurrent()
        assertThat(engine.probedTags.size).isEqualTo(probes)
        assertThat(engine.startCount).isEqualTo(1)
    }

    @Test
    fun tunnelChecksWaitForTheHandshakeBudget() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        var checks = 0
        val controller = controller(
            this, engine, hardStopTimeoutMs = 2_500,
            reconnect = ReconnectSettings(maxAttempts = 3, watchdogTimeoutMs = 600_000),
            tunnelHealthProbe = {
                checks++
                Result.success(40L)
            },
        )
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        engine.emit(EngineEvent.DnsAlive(answers = 1))
        runCurrent()
        val key = requireNotNull(app.lernet.engine.policy.HandshakeKey.fromOutboundJson(sampleProfile().outbounds.single().singBoxJson))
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

    @Test
    fun statusTickKeepsPartialSilenceCounts() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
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
        controller.pathTracer = tracer
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        // The path check goes past the VPN: connecting never starts it.
        assertThat(tracer.started).isFalse()
        controller.refreshHop()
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
        controller.pathTracer = tracer
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        controller.refreshHop()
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
        controller.pathTracer = tracer
        reachConnected(this, controller, engine)
        assertThat(tracer.calls).isEqualTo(0)
        assertThat(controller.snapshot.value.hops).isEmpty()
        assertThat(controller.snapshot.value.hopChecked).isFalse()

        testScheduler.advanceTimeBy(7_000)
        runCurrent()
        assertThat(tracer.calls).isEqualTo(0)
        assertThat(controller.snapshot.value.hops).isEmpty()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)

        controller.refreshHop()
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
            dialer = OutboundDialer { _, _ -> Result.failure(IllegalStateException("refused")) },
        )
        controller.pathTracer = tracer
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
        controller.pathTracer = tracer

        controller.previewHop(OutboundEndpoint("example.com", 443))
        runCurrent()

        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        assertThat(controller.snapshot.value.hopHost).isEqualTo("example.com")
        assertThat(controller.snapshot.value.hopChecked).isTrue()
        assertThat(tracer.calls).isEqualTo(1)
        assertThat(engine.startCount).isEqualTo(0)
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

    private suspend fun reachConnected(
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

    private fun controller(
        scope: TestScope,
        engine: RecordingBoxEngine,
        hardStopTimeoutMs: Long,
        reconnect: ReconnectSettings = ReconnectSettings(maxAttempts = 1, watchdogTimeoutMs = 60_000),
        dialer: OutboundDialer = OutboundDialer { _, _ -> Result.success(Unit) },
        l7UrlTestEnabled: Boolean = false,
        tunnelHealthProbe: (suspend () -> Result<Long>)? = null,
        underlayAvailable: () -> Boolean = { true },
        persist: suspend (SimpleSessionConfig?) -> Unit = {},
        backupProbe: app.lernet.engine.net.BackupProbe? = null,
    ): ConnectionController {
        val controller = ConnectionController(
            engine = engine,
            scope = scope.backgroundScope,
            hardStopTimeoutMs = hardStopTimeoutMs,
            outboundDialer = dialer,
            l7UrlTestEnabled = l7UrlTestEnabled,
            tunnelHealthProbe = tunnelHealthProbe,
            tunnelProbeSchedule = {
                TunnelProbeSchedule(firstMs = { 5_000L }, confirmMs = { 4_000L }, cooldownMs = { 60_000L })
            },
            candidateGapMs = { 0L },
            pathDispatcher = dispatcher,
            underlayAvailable = underlayAvailable,
            persistSessionIntent = persist,
            backupProbe = backupProbe,
            backupDelayMs = { 1_000L },
            clock = { scope.testScheduler.currentTime },
        )
        controller.updateSettings(reconnect, failoverEnabled = false, group = null)
        return controller
    }

    private fun proxyRow(id: String, downlink: Long): LiveConn = LiveConn(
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

    private fun sampleProfile(): Profile =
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

    private fun catchAllNodes(): List<RuleNodeRecord> =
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

private class RecordingBoxEngine(
    private val hangStop: Boolean = false,
    private val hangStart: Boolean = false,
    private val hangStartNumber: Int? = null,
    private val startError: Throwable? = null,
    private val failOnStartNumber: Int? = null,
    private val probeResult: Result<Int> = Result.success(0),
    /** Result of a check through a folder backup carried in the running core; null = [probeResult]. */
    private val standbyProbe: (String) -> Result<Int>? = { null },
) : BoxEngine {
    private val _events = MutableSharedFlow<EngineSignal>(extraBufferCapacity = 16)
    var startCount: Int = 0
    var stopCount: Int = 0
    var abortCount: Int = 0
    var probeCount: Int = 0
    val probedTags = mutableListOf<String>()

    val startedConfigs = mutableListOf<String>()
    val checkedBoostJson = mutableListOf<String>()
    var acceptBoost = true

    override val isNativeAvailable: Boolean = true
    override val engineVersion: String = "fake"
    override val events: Flow<EngineSignal> = _events.asSharedFlow()

    var lastIntent = 0L
        private set

    override suspend fun validateCompiledConfig(compiledJson: String): Boolean {
        checkedBoostJson += compiledJson
        return acceptBoost
    }

    override suspend fun start(compiledJson: String, mode: RunMode, intent: Long) {
        lastIntent = intent
        startCount += 1
        startedConfigs += compiledJson
        val shouldFail = when (failOnStartNumber) {
            null -> startError != null
            else -> startCount == failOnStartNumber
        }
        if (shouldFail) {
            throw startError ?: error("start failed")
        }
        if (hangStart || hangStartNumber == startCount) {
            delay(60_000)
            return
        }
        _events.emit(EngineSignal(intent, EngineEvent.Started))
    }

    override suspend fun stop() {
        stopCount += 1
        if (hangStop) {
            delay(60_000)
        }
    }

    var failAbort = false
    override fun abort() {
        abortCount += 1
        check(!failAbort) { "test host refused to stop" }
    }

    override suspend fun probeOutbound(tag: String, url: String, timeoutMs: Int): Result<Int> {
        probeCount += 1
        probedTags += tag
        if (tag.startsWith("standby-")) standbyProbe(tag)?.let { return it }
        return probeResult
    }

    suspend fun emit(event: EngineEvent, intent: Long = lastIntent) {
        _events.emit(EngineSignal(intent, event))
    }
}
