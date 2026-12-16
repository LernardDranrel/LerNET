package app.lernet.engine

import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.policy.QuickResult
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionModeSwitchTest : SimpleControllerFixture() {
    @Test
    fun failedModeSwitchRestoresExactEffectiveJsonAndPriorProxyMode() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        controller.connect(
            sampleProfile(),
            catchAllNodes(),
            RunMode.PROXY,
            settings = ConnectionSettings(defaults = EngineDefaults(directDnsServer = "9.9.9.9")),
        )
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
    fun staleStopCannotClearTheNewIntentOrCancelItsQuickChoiceEvenAfterReconnectingTheSameSource() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        val old = controller.modeSwitchSource()
        controller.disconnect()
        runCurrent()
        reachConnected(this, controller, engine)
        val current = controller.modeSwitchSource()
        val stops = engine.stopCount
        val choice = controller.reserveQuick("reserve", current.epoch)
        var accepted = 0
        for (stale in listOf(old, current.copy(outboundId = "other"), current.copy(runningSince = -1))) {
            assertThat(controller.disconnectIfCurrent(stale) { accepted++ }).isFalse()
        }
        runCurrent()
        assertThat(controller.modeSwitchSource()).isEqualTo(current)
        assertThat(engine.stopCount).isEqualTo(stops)
        assertThat(choice.result.isActive).isTrue()
        assertThat(accepted).isEqualTo(0)
        assertThat(controller.disconnectIfCurrent(current) { accepted++ }).isTrue()
        runCurrent()
        assertThat(choice.await()).isEqualTo(QuickResult.Refused("Сеанс остановлен."))
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.DISCONNECTED)
        assertThat(controller.disconnectIfCurrent(current) { accepted++ }).isFalse()
        assertThat(accepted).isEqualTo(1)
        assertThat(engine.stopCount).isEqualTo(stops + 1)
    }

    @Test
    fun delayedModeSwitchCannotSuspendEvenTheSameProfileConnectedAgain() = runTest(dispatcher) {
        val engine = RecordingBoxEngine()
        val controller = controller(this, engine, hardStopTimeoutMs = 2_500)
        reachConnected(this, controller, engine)
        val offered = controller.modeSwitchSource()
        engine.emit(EngineEvent.Status(8192, 1024, 1, 2, 1))
        runCurrent()
        assertThat(controller.modeSwitchSource()).isEqualTo(offered)
        controller.disconnect()
        runCurrent()
        reachConnected(this, controller, engine)
        val replacement = controller.modeSwitchSource()
        assertThat(replacement.profileId).isEqualTo(offered.profileId)
        assertThat(replacement.epoch).isGreaterThan(offered.epoch)
        val stops = engine.stopCount
        for (invalid in listOf(
            offered, replacement.copy(outboundId = "other"),
            replacement.copy(mode = RunMode.PROXY), replacement.copy(cleanup = EngineCleanup.STOPPING)
        )) {
            val result = runCatching { controller.suspendForModeSwitch(invalid) }
            assertThat(result.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
            runCurrent()
            assertThat(controller.modeSwitchSource()).isEqualTo(replacement)
            assertThat(engine.stopCount).isEqualTo(stops)
        }
        val point = requireNotNull(controller.suspendForModeSwitch(replacement))
        runCurrent()
        assertThat(point.controllerEpoch).isEqualTo(replacement.epoch + 1)
        assertThat(engine.stopCount).isEqualTo(stops + 1)
        assertThat(controller.restoreAfterModeSwitch(point, { true })).isTrue()
        assertThat(controller.snapshot.value.state).isEqualTo(ConnectionState.CONNECTED)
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
}
