package app.lernet.engine

import app.lernet.config.net.AppTraffic
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.ReconnectSettings
import app.lernet.engine.policy.TunnelProbeSchedule
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionReceiptsTest : SimpleControllerFixture() {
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
        advanceTimeBy(TunnelProbeSchedule.SILENCE_MS + 1_000)
        runCurrent()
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
        controller.disconnect()
        runCurrent()
        controller.connect(target, catchAllNodes(), RunMode.FULL_VPN, quick = waiting)
        runCurrent()
        assertThat(waiting.await()).isEqualTo(QuickResult.Refused("Сеанс остановлен."))
        assertThat(engine.startCount).isEqualTo(1)
        reachConnected(this, controller, engine)
        val active = controller.reserveQuick(target.id, controller.intentEpoch)
        controller.connect(target, catchAllNodes(), RunMode.FULL_VPN, quick = active)
        runCurrent()
        val retired = engine.lastIntent
        controller.disconnect()
        engine.emit(EngineEvent.Failed(ConnectionCause.TlsFailure("late")), retired)
        runCurrent()
        assertThat(active.await()).isEqualTo(QuickResult.Refused("Сеанс остановлен."))
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
    }

    @Test fun customTunnelResolverIsIdenticalInPreviewJournalAndAtEveryNativeStart() = runTest(dispatcher) {
        var stored: SimpleSessionConfig? = null
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500, persist = { record, publication -> publication.publish { stored = record } })
        controller.connect(
            sampleProfile(),
            catchAllNodes(),
            RunMode.FULL_VPN,
            settings = ConnectionSettings(defaults = EngineDefaults(directDnsServer = "9.9.9.9")),
        )
        runCurrent()
        val saved = requireNotNull(stored)
        fun checkServers(compiled: String) {
            val root = Json.parseToJsonElement(compiled).jsonObject
            val remote = root["dns"]!!.jsonObject["servers"]!!.jsonArray.map { it.jsonObject }
                .filter { it["detour"]?.jsonPrimitive?.content == "proxy" }
            assertThat(remote.map { it["type"]!!.jsonPrimitive.content }).containsExactly("tcp", "https")
            assertThat(remote.map { it["server"]!!.jsonPrimitive.content }).containsExactly("9.9.9.9", "9.9.9.9")
        }
        checkServers(saved.compiledJson)
        checkServers(engine.startedConfigs.single())
        assertThat(engine.startedConfigs.single() == saved.compiledJson).isTrue()
        val second = RecordingBoxEngine()
        val restart = controller(this, second, 2_500)
        assertThat(restart.resumePersistentSession(saved) { true }).isTrue()
        runCurrent()
        checkServers(second.startedConfigs.single())
        assertThat(second.startedConfigs.single() == saved.compiledJson).isTrue()
        restart.disconnect()
        controller.disconnect()
    }

    @Test
    fun persistentSystemRestoreUsesExactCompiledSessionAndRespectsIntentGate() = runTest(dispatcher) {
        var stored: SimpleSessionConfig? = null
        val first = RecordingBoxEngine()
        val controller = controller(this, first, 2_500, persist = { record, publication -> publication.publish { stored = record } })
        controller.connect(
            sampleProfile(),
            catchAllNodes(),
            RunMode.FULL_VPN,
            settings = ConnectionSettings(defaults = EngineDefaults(directDnsServer = "9.9.9.9")),
        )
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
        val writeGate = CompletableDeferred<Unit>()
        var stored: SimpleSessionConfig? = null
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500, persist = { record, publication ->
            if (record != null) writeGate.await()
            publication.publish { stored = record }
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
        val controller = controller(this, engine, 2_500, persist = { _, _ -> throw IOException("disk unavailable") })
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(0)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.FAILED)
    }

    @Test
    fun failedIntentClearCannotPreventManualStop() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500, persist = { record, publication ->
            publication.publish { if (record == null) throw IOException("disk unavailable") }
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
    fun immediateSnapshotReadersSeeTheRouteForThatTransition() = runTest(dispatcher) {
        var online = true
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500, underlayAvailable = { online })

        // Resume inside the emission so a subsequent route update cannot hide the race.
        fun routeAt(predicate: (ConnectionSnapshot) -> Boolean) = async(UnconfinedTestDispatcher(testScheduler)) {
            controller.snapshot.first(predicate)
            AppTraffic.route
        }

        val starting = routeAt { it.state == ConnectionState.CONNECTING }
        val connected = routeAt { it.state == ConnectionState.CONNECTED }
        reachConnected(this, controller, engine)
        val offline = routeAt { it.waitingForNetwork }
        online = false
        controller.onUnderlayLost()
        val restored = routeAt { it.state == ConnectionState.CONNECTED && !it.waitingForNetwork }
        online = true
        controller.onUnderlayRestored()
        val stopped = routeAt { it.state == ConnectionState.DISCONNECTED && it.cleanup == EngineCleanup.NONE }
        controller.disconnect()
        runCurrent()

        assertThat(connected.await()).isInstanceOf(AppTraffic.Route.Through::class.java)
        assertThat(starting.await()).isEqualTo(AppTraffic.Route.Closed)
        assertThat(offline.await()).isEqualTo(AppTraffic.Route.Closed)
        assertThat(restored.await()).isInstanceOf(AppTraffic.Route.Through::class.java)
        assertThat(stopped.await()).isEqualTo(AppTraffic.Route.Direct)
    }

    @Test fun quickPanelUsesTheCurrentSessionCheckAndSurvivesRelinking() = runTest(dispatcher) {
        var online = true
        var measures = 0
        val engine = RecordingBoxEngine()
        val controller = controller(
            this,
            engine,
            2_500,
            underlayAvailable = { online },
            probes = ProbeResponses(
                tunnelHealthProbe = {
                    measures++
                    delay(150)
                    Result.success(71L)
                },
            ),
        )
        reachConnected(this, controller, engine)
        repeat(7) { controller.checkPathNow() }
        advanceTimeBy(1_200)
        runCurrent()
        assertThat(controller.snapshot.value.tunnelLatencyMs).isEqualTo(71L)
        assertThat(measures).isEqualTo(1)
        val initial = AppTraffic.bind()
        assertThat(initial.route).isInstanceOf(AppTraffic.Route.Through::class.java)
        online = false
        controller.onUnderlayLost()
        assertThat(initial.current).isFalse()
        assertThat(AppTraffic.route).isEqualTo(AppTraffic.Route.Closed)
        controller.checkPathNow()
        assertThat(controller.pathReading.value).isNull()
        advanceTimeBy(20_000)
        assertThat(measures).isEqualTo(1)
        online = true
        controller.onUnderlayRestored()
        val returned = AppTraffic.bind()
        assertThat(returned.route).isInstanceOf(AppTraffic.Route.Through::class.java)
        assertThat(returned.proxy()).isEqualTo((initial.route as AppTraffic.Route.Through).access)
        controller.checkPathNow()
        advanceTimeBy(1_500)
        runCurrent()
        assertThat(measures).isEqualTo(2)
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.snapshot.value.tunnelLatencyMs).isEqualTo(71L)
        controller.onUnderlayRestored()
        assertThat(returned.current).isFalse()
        assertThat(AppTraffic.route).isInstanceOf(AppTraffic.Route.Through::class.java)
        controller.disconnect()
        runCurrent()
        assertThat(controller.pathReading.value).isNull()
    }

    @Test
    fun aStoppedStorageOperationMustFailClosedAndAllowAnotherUserStart() = runTest(dispatcher) {
        var unavailable = true
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, 2_500, persist = { session, publication ->
            if (session != null && unavailable) throw CancellationException("Only the storage operation stopped")
            publication.publish {}
        })
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.FAILED)
        assertThat(engine.startCount).isEqualTo(0)
        unavailable = false
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        controller.disconnect()
    }

    @Test
    fun aStoppedNativeStartSchedulesRecoveryWhileTheServiceStillOwnsTheRequest() = runTest(dispatcher) {
        val engine = RecordingBoxEngine(startError = CancellationException("Start stopped"), failOnStartNumber = 1)
        val controller = controller(this, engine, 2_500, reconnect = ReconnectSettings(maxAttempts = 3))
        controller.connect(sampleProfile(), catchAllNodes(), RunMode.FULL_VPN)
        runCurrent()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.RECONNECTING)
        assertThat(controller.snapshot.value.cause).isInstanceOf(ConnectionCause.EngineStartFailed::class.java)
        val due = requireNotNull(controller.snapshot.value.nextCheckAtMs)
        assertThat(due).isIn(1L..60_000L)
        advanceTimeBy(due - 1L)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(1)
        advanceTimeBy(1L)
        runCurrent()
        assertThat(engine.startCount).isEqualTo(2)
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
        controller.disconnect()
    }
}
