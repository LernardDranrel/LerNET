package app.lernet.engine.policy

import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyTarget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExpertRuntimeControllerTest : ExpertRuntimeFixture() {
    @Test fun `system restore runs the acknowledged template while user start runs the selected one`() = runTest {
        val general = NetworkPolicy(revision = 2)
        val work = general.copy(revision = 3, device = general.device.copy(defaultTarget = PolicyTarget.Block))
        val backend = FakeBackend().apply { startAck = ExpertTunnelAck(TunIdentity("tun"), general.revision) }
        val controller = controller(backend, initial = work)
        controller.restore(general)
        assertEquals(general, controller.state.value.appliedPolicy)
        assertEquals(work, controller.state.value.saved)
        assertEquals(work, controller.state.value.draft)
        controller.handle(ExpertIntent.Stop)
        backend.startAck = ExpertTunnelAck(TunIdentity("tun"), work.revision)
        controller.handle(ExpertIntent.Start)
        assertEquals(work, controller.state.value.appliedPolicy)
    }

    @Test fun `network outage preserves on intent tunnel and policy until explicit stop`() = runTest {
        val backend = FakeBackend()
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        val started = controller.state.value
        assertTrue(started.desiredEnabled)
        controller.onBackendEvent(ExpertBackendEvent.NetworkStatus(TunIdentity("old"), 0, "stale"))
        assertNull(controller.state.value.networkReason)
        controller.onBackendEvent(ExpertBackendEvent.NetworkStatus(TunIdentity("tun"), 99, "stale"))
        assertNull(controller.state.value.networkReason)
        controller.onBackendEvent(ExpertBackendEvent.NetworkStatus(TunIdentity("tun"), 0, "Нет сети"))
        controller.onBackendEvent(ExpertBackendEvent.NetworkStatus(TunIdentity("tun"), 0, "Нет сети", recovering = true))
        assertEquals(ExpertTunnelHealth.PENDING, controller.state.value.tunnelHealth)
        assertTrue(controller.state.value.networkRecovering)
        // A real error clears the recovery category even when the displayed reason is unchanged.
        controller.onBackendEvent(ExpertBackendEvent.NetworkStatus(TunIdentity("tun"), 0, "Нет сети"))
        assertFalse(controller.state.value.networkRecovering)
        assertTrue(controller.state.value.desiredEnabled)
        assertEquals(ExpertTunnelHealth.ERROR, controller.state.value.tunnelHealth)
        assertEquals(started.tun, controller.state.value.tun)
        assertEquals(started.appliedPolicy, controller.state.value.appliedPolicy)
        controller.onBackendEvent(ExpertBackendEvent.NetworkStatus(TunIdentity("tun"), 0, null))
        assertEquals(ExpertTunnelHealth.HEALTHY, controller.state.value.tunnelHealth)
        assertFalse(controller.state.value.networkRecovering)
        assertTrue(controller.state.value.desiredEnabled)
        assertEquals(1, backend.starts)
        controller.onBackendEvent(ExpertBackendEvent.TunnelLost(TunIdentity("tun"), "core failed"))
        assertTrue(controller.state.value.desiredEnabled)
        controller.handle(ExpertIntent.Stop)
        assertFalse(controller.state.value.desiredEnabled)
    }

    @Test fun aStopReportedWhileStartIsAcknowledgingMustNotBecomeAnOnlineTunnel() = runTest {
        val gate = CompletableDeferred<Unit>()
        val backend = FakeBackend().apply { startGate = gate }
        val runtime = controller(backend)
        val start = async { runtime.handle(ExpertIntent.Start) }
        runCurrent()
        assertEquals(1, backend.starts)
        val owner = backend.startAck.identity
        runtime.onBackendEvent(ExpertBackendEvent.TunnelLost(owner, "core stopped before ACK"))
        runtime.onBackendEvent(ExpertBackendEvent.TunnelLost(TunIdentity("old"), "unrelated loss"))
        gate.complete(Unit)
        start.await()
        val state = runtime.state.value
        assertEquals(ExpertSessionPhase.FAILED, state.phase)
        assertNull(state.appliedRevision)
        assertNull(state.runningSinceEpochMs)
        assertTrue(state.desiredEnabled)
        assertEquals(listOf(owner), backend.stops)
        assertNull(state.tun)
        backend.startAck = ExpertTunnelAck(TunIdentity("next"), 0)
        runtime.handle(ExpertIntent.Start)
        assertEquals(ExpertSessionPhase.RUNNING, runtime.state.value.phase)
    }

    @Test fun aDifferentLostTunnelDoesNotBlockANewAcknowledgement() = runTest {
        val gate = CompletableDeferred<Unit>()
        val backend = FakeBackend().apply { startGate = gate }
        val runtime = controller(backend)
        val start = async { runtime.handle(ExpertIntent.Start) }
        runCurrent()
        runtime.onBackendEvent(ExpertBackendEvent.TunnelLost(TunIdentity("old"), "unrelated loss"))
        gate.complete(Unit)
        start.await()
        assertEquals(ExpertSessionPhase.RUNNING, runtime.state.value.phase)
        assertTrue(backend.stops.isEmpty())
    }

    @Test fun aLostTunnelIsNotProofOfCleanupOrPermissionToOpenAnotherOne() = runTest {
        val backend = FakeBackend()
        val runtime = controller(backend)
        runtime.handle(ExpertIntent.Start)
        val owner = requireNotNull(runtime.state.value.tun)
        runtime.onBackendEvent(ExpertBackendEvent.NetworkStatus(owner, 0, "Нет сети", recovering = true))
        runtime.onBackendEvent(ExpertBackendEvent.TunnelLost(owner, "core stopped password=private-ember"))
        val lost = runtime.state.value
        assertEquals(ExpertSessionPhase.FAILED, lost.phase)
        assertTrue(lost.desiredEnabled)
        assertEquals(owner, lost.tun)
        assertNull(lost.appliedRevision)
        assertNull(lost.runningSinceEpochMs)
        assertFalse(lost.networkRecovering)
        assertTrue(lost.networkReason.orEmpty().contains("Остановить"))
        assertFalse(lost.toString().contains("private-ember"))
        runtime.handle(ExpertIntent.Start)
        assertEquals(1, backend.starts)
        backend.stopFailure = "close not confirmed"
        runtime.handle(ExpertIntent.Stop)
        assertEquals(owner, backend.stops.single())
        assertEquals(ExpertSessionPhase.FAILED, runtime.state.value.phase)
        runtime.handle(ExpertIntent.Start)
        assertEquals(1, backend.starts)
        backend.stopFailure = null
        runtime.handle(ExpertIntent.Stop)
        assertNull(runtime.state.value.tun)
        assertEquals(listOf(owner, owner), backend.stops)
        backend.startAck = ExpertTunnelAck(TunIdentity("next"), 0)
        runtime.handle(ExpertIntent.Start)
        runtime.onBackendEvent(ExpertBackendEvent.TunnelLost(owner, "late failure"))
        assertEquals(2, backend.starts)
        assertEquals(ExpertSessionPhase.RUNNING, runtime.state.value.phase)
        assertEquals(TunIdentity("next"), runtime.state.value.tun)
        assertNull(runtime.state.value.networkReason)
    }

    @Test fun `direct family evidence rejects old session revision network and timestamps`() = runTest {
        val controller = controller(FakeBackend())
        controller.handle(ExpertIntent.Start)
        val facts = ExpertDirectNetworkFacts(
            DirectFamilyAvailability.AVAILABLE, DirectFamilyAvailability.UNAVAILABLE, "windows_routes", "Ethernet", 0, 100,
        )
        controller.onBackendEvent(ExpertBackendEvent.DirectNetworkSnapshot(facts, TunIdentity("old"), 0))
        controller.onBackendEvent(ExpertBackendEvent.DirectNetworkSnapshot(facts, TunIdentity("tun"), 99))
        assertNull(controller.state.value.directNetwork)
        controller.onBackendEvent(ExpertBackendEvent.DirectNetworkSnapshot(facts, TunIdentity("tun"), 0))
        assertEquals(facts, controller.state.value.directNetwork)
        controller.onBackendEvent(ExpertBackendEvent.DirectNetworkSnapshot(facts.copy(observedAtMs = 90), TunIdentity("tun"), 0))
        assertEquals(facts, controller.state.value.directNetwork)
        controller.onBackendEvent(ExpertBackendEvent.NetworkChanged(TunIdentity("tun"), 0, 1))
        assertNull(controller.state.value.directNetwork)
        controller.onBackendEvent(ExpertBackendEvent.DirectNetworkSnapshot(facts, TunIdentity("tun"), 0))
        assertNull(controller.state.value.directNetwork)
        controller.onBackendEvent(ExpertBackendEvent.DirectNetworkSnapshot(facts.copy(networkEpoch = 1), TunIdentity("tun"), 0))
        assertEquals(1L, controller.state.value.directNetwork?.networkEpoch)
        controller.onBackendEvent(ExpertBackendEvent.NetworkStatus(TunIdentity("tun"), 0, "Нет доступа к сети", true))
        assertNull(controller.state.value.directNetwork)
        val late = ExpertBackendEvent.DirectNetworkSnapshot(
            facts.copy(networkEpoch = 1, observedAtMs = 180),
            TunIdentity("tun"), 0
        )
        controller.onBackendEvent(late)
        assertNull(controller.state.value.directNetwork)
        controller.onBackendEvent(ExpertBackendEvent.NetworkChanged(TunIdentity("tun"), 0, 2))
        controller.onBackendEvent(ExpertBackendEvent.NetworkStatus(TunIdentity("tun"), 0, null))
        controller.onBackendEvent(late)
        assertNull(controller.state.value.directNetwork)
        val fresh = late.facts.copy(networkEpoch = 2, interfaceName = "Wi-Fi")
        controller.onBackendEvent(late.copy(facts = fresh))
        assertEquals(fresh, controller.state.value.directNetwork)
    }

    @Test fun `confirmed tunnel start records the wall clock for the uptime counter`() = runTest {
        val backend = FakeBackend()
        val controller = ExpertRuntimeController(
            NetworkPolicy(),
            inventory,
            RoutePlatform.WINDOWS,
            backend,
            ExpertPolicyPersistence { _, _ -> },
            backgroundScope,
            timing = ExpertRuntimeTiming(
                clockMs = { testScheduler.currentTime },
                maintenanceIntervalMs = null,
                nextProbeIntervalMs = { 3_000 },
                wallClockMs = { 1_700_000_000_000 },
            ),
        )
        assertEquals(null, controller.state.value.runningSinceEpochMs)
        controller.handle(ExpertIntent.Start)
        assertEquals(ExpertSessionPhase.RUNNING, controller.state.value.phase)
        assertEquals(1_700_000_000_000, controller.state.value.runningSinceEpochMs)
        assertEquals(1_700_000_000_000L, controller.state.value.reasons.last().atMs)
        controller.handle(ExpertIntent.Stop)
        assertNull(controller.state.value.runningSinceEpochMs)
    }

    @Test fun `restart only host cannot activate expert mode`() = runTest {
        val backend = FakeBackend().apply { actualCapabilities = PolicyControlCapabilities.RESTART_ONLY }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        assertEquals(0, backend.starts)
        assertNull(controller.state.value.appliedRevision)
        assertEquals(ExpertSessionPhase.STOPPED, controller.state.value.phase)
        assertTrue(controller.state.value.errors.isNotEmpty())
    }

    @Test fun `start must acknowledge exact saved revision and a nonblank tunnel`() = runTest {
        val backend = FakeBackend().apply { startAck = ExpertTunnelAck(TunIdentity("tun"), 99) }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        assertEquals(ExpertSessionPhase.FAILED, controller.state.value.phase)
        assertNull(controller.state.value.appliedRevision)
        assertEquals(listOf(TunIdentity("tun")), backend.stops)
    }

    @Test fun `invalid startup acknowledgement with failed cleanup retains ownership and prevents restart`() = runTest {
        val backend = FakeBackend().apply {
            startAck = ExpertTunnelAck(TunIdentity("unconfirmed"), 99)
            stopFailure = "failed cleanup"
        }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        assertEquals(ExpertSessionPhase.FAILED, controller.state.value.phase)
        assertEquals(TunIdentity("unconfirmed"), controller.state.value.tun)
        assertNull(controller.state.value.appliedRevision)
        controller.handle(ExpertIntent.Start)
        assertEquals(1, backend.starts)
        backend.stopFailure = null
        controller.handle(ExpertIntent.Stop)
        assertEquals(ExpertSessionPhase.STOPPED, controller.state.value.phase)
        assertNull(controller.state.value.tun)
    }

    @Test fun `blank startup identity with failed cleanup still prevents an unconfirmed second start`() = runTest {
        val backend = FakeBackend().apply {
            startAck = ExpertTunnelAck(TunIdentity(""), 0)
            stopFailure = "failed cleanup"
        }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        assertNull(controller.state.value.tun)
        controller.handle(ExpertIntent.Start)
        assertEquals(1, backend.starts)
        backend.stopFailure = null
        controller.handle(ExpertIntent.Stop)
        assertEquals(ExpertSessionPhase.STOPPED, controller.state.value.phase)
    }

    @Test fun `capabilities negotiated before ingress can enable truthful native host`() = runTest {
        val backend = FakeBackend().apply {
            actualCapabilities = PolicyControlCapabilities.RESTART_ONLY
            negotiatedCapabilities = PolicyControlCapabilities(true, true, true)
        }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        assertEquals(1, backend.starts)
        assertEquals(ExpertSessionPhase.RUNNING, controller.state.value.phase)
        assertTrue(controller.state.value.capabilities.preservesTun)
    }

    @Test fun `network change refuses a late probe result from old network`() = runTest {
        val key = ExpertExitKey("a")
        val backend = FakeBackend().apply {
            probeGates[key] = CompletableDeferred()
            cancelledProbeResult = ExpertProbeResult(12)
        }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.READY)))
        advanceTimeBy(20_001)
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertEquals(listOf(key), backend.probedExits)
        controller.handle(ExpertIntent.NetworkChanged)
        runCurrent()
        assertNull(controller.state.value.exits.single().lastCheckMs)
        assertNull(controller.state.value.exits.single().latencyMs)
    }

    @Test fun `native network change rejects old probe completion without replacing tunnel or policy`() = runTest {
        val key = ExpertExitKey("a")
        val backend = FakeBackend().apply {
            probeGates[key] = CompletableDeferred()
            cancelledProbeResult = ExpertProbeResult(12)
        }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        assertEquals(ExpertSessionPhase.RUNNING, controller.state.value.phase)
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.READY, 22, lastCheckMs = 100)))
        advanceTimeBy(20_001)
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertEquals(listOf(key), backend.probedExits)
        controller.onBackendEvent(ExpertBackendEvent.NetworkChanged(TunIdentity("tun"), 0, 1))
        runCurrent()
        assertNull(controller.state.value.exits.single().lastCheckMs)
        assertNull(controller.state.value.exits.single().latencyMs)
        assertEquals(TunIdentity("tun"), controller.state.value.tun)
        assertEquals(0L, controller.state.value.appliedRevision)
        assertTrue(backend.recoveries.isEmpty())
        assertTrue(backend.wakes.isEmpty())
    }

    @Test fun `native network epochs are revision fenced monotonic and do not start duplicate health work`() = runTest {
        val backend = FakeBackend().apply { actualCapabilities = PolicyControlCapabilities(true, true, true, true) }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        val key = ExpertExitKey("a")
        val native = ExpertExitState(key, ExitPhase.READY, 33, lastCheckMs = 1_700_000_000_000)
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(native, TunIdentity("tun"), 0))
        controller.onBackendEvent(ExpertBackendEvent.NetworkChanged(TunIdentity("old"), 0, 100))
        controller.onBackendEvent(ExpertBackendEvent.NetworkChanged(TunIdentity("tun"), 99, 100))
        assertEquals(native, controller.state.value.exits.single())
        controller.onBackendEvent(ExpertBackendEvent.NetworkChanged(TunIdentity("tun"), 0, 2))
        assertNull(controller.state.value.exits.single().latencyMs)
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(native, TunIdentity("tun"), 0))
        val reasons = controller.state.value.reasons.size
        listOf(2L, 1L, -1L).forEach { epoch ->
            controller.onBackendEvent(ExpertBackendEvent.NetworkChanged(TunIdentity("tun"), 0, epoch))
        }
        assertEquals(native, controller.state.value.exits.single())
        assertEquals(reasons, controller.state.value.reasons.size)
        advanceTimeBy(60_001)
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertTrue(backend.probeTimeouts.isEmpty())
        assertTrue(backend.recoveries.isEmpty())
        assertTrue(backend.wakes.isEmpty())
    }

    @Test fun `network change resets failed check streak without declaring failure from the change alone`() = runTest {
        val backend = FakeBackend().apply { actualCapabilities = PolicyControlCapabilities(true, true, true, true) }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        val key = ExpertExitKey("a")
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.READY)))
        controller.onBackendEvent(ExpertBackendEvent.Health(key, ExpertProbeResult(null, "old network failure")))
        controller.onBackendEvent(ExpertBackendEvent.NetworkChanged(TunIdentity("tun"), 0, 1))
        controller.onBackendEvent(ExpertBackendEvent.Health(key, ExpertProbeResult(null, "first new network failure")))
        assertEquals(ExitPhase.READY, controller.state.value.exits.single().phase)
        assertTrue(backend.recoveries.isEmpty())
    }

    @Test fun `events from another native instance cannot contaminate active session`() = runTest {
        val controller = controller(FakeBackend())
        controller.handle(ExpertIntent.Start)
        controller.onBackendEvent(
            ExpertBackendEvent.ExitStatus(ExpertExitState(ExpertExitKey("a"), ExitPhase.READY), TunIdentity("old")),
        )
        assertTrue(controller.state.value.exits.isEmpty())
        assertEquals(0L, controller.state.value.appliedRevision)
    }

    @Test fun `startup acknowledgement remains valid after newer workspace data arrives`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val controller = controller(FakeBackend().apply { startGate = gate })
        val startup = async { controller.handle(ExpertIntent.Start) }
        runCurrent()
        val next = NetworkPolicy(revision = 3)
        controller.handle(ExpertIntent.WorkspaceChanged(next, next, inventory))
        gate.complete(Unit)
        startup.await()
        assertEquals(ExpertSessionPhase.RUNNING, controller.state.value.phase)
        assertEquals(0L, controller.state.value.appliedRevision)
        assertEquals(3L, controller.state.value.saved.revision)
    }
}
