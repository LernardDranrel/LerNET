package app.lernet.engine.policy

import app.lernet.engine.text.UserText
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyDnsMode
import app.lernet.routing.policy.PolicyDnsSettings
import app.lernet.routing.policy.PolicyEditing
import app.lernet.routing.policy.PolicyExit
import app.lernet.routing.policy.PolicyHealthSettings
import app.lernet.routing.policy.PolicyInventory
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyProgram
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.ProfileExitPolicy
import app.lernet.routing.policy.UnavailableFallback
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExpertRuntimeControllerTest {
    private val inventory = PolicyInventory(setOf("a", "b"), mapOf("folder" to listOf("a", "b")))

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

    @Test fun `checked semantic edits preserve queue running policy and durable error evidence`() = runTest {
        var diskFail = false
        val writes = mutableListOf<NetworkPolicy>()
        val backend = FakeBackend()
        val controller = controller(
            backend,
            persist = ExpertPolicyPersistence { _, draft ->
                if (diskFail) error("disk unavailable")
                writes += draft
            }
        )
        controller.handle(ExpertIntent.Start)
        val base = controller.state.value.draft
        val applied = controller.state.value.appliedPolicy
        val a = PolicyNode("a", target = PolicyTarget.Block)
        val b = PolicyNode("b", target = PolicyTarget.Direct)
        controller.handle(ExpertIntent.EditChecked(base, base.copy(device = base.device.copy(nodes = listOf(a)))))
        controller.handle(ExpertIntent.EditChecked(base, base.copy(device = base.device.copy(nodes = listOf(b)))))
        assertEquals(setOf("a", "b"), controller.state.value.draft.device.nodes.map { it.id }.toSet())
        assertEquals(applied, controller.state.value.appliedPolicy)
        assertEquals(1, backend.starts)
        val current = controller.state.value.draft
        val next = current.copy(
            dns = PolicyDnsSettings(PolicyDnsMode.CUSTOM, "9.9.9.9")
        )
        diskFail = true
        controller.handle(ExpertIntent.EditChecked(current, next))
        assertTrue(controller.state.value.draftPersistenceError != null)
        assertTrue(writes.last() != next)
        diskFail = false
        controller.handle(ExpertIntent.EditChecked(current, next))
        assertNull(controller.state.value.draftPersistenceError)
        assertEquals(next, writes.last())
        assertEquals(applied, controller.state.value.appliedPolicy)
    }

    @Test fun firstManualMountPersistsOnAnUnusedProfileOrFolderWithoutRevivingADeletedOwner() = runTest {
        val writes = mutableListOf<NetworkPolicy>()
        val controller = controller(FakeBackend(), persist = ExpertPolicyPersistence { _, draft -> writes += draft })
        val before = controller.state.value.draft
        val point = PolicyCanvasPoint(72f, 93f)
        val root = PolicyCanvasKeys.ROOT
        val scope = PolicyScope.Profile("a")
        val folder = PolicyScope.Folder("folder")
        controller.handle(ExpertIntent.UpdateLayout(PolicyScope.Profile("deleted"), mapOf(root to point)))
        controller.handle(ExpertIntent.UpdateLayout(PolicyScope.Folder("deleted"), mapOf(root to point)))
        controller.handle(ExpertIntent.UpdateLayout(PolicyScope.Profile("b"), mapOf("deleted" to point)))
        assertEquals(before, controller.state.value.draft)
        controller.handle(ExpertIntent.UpdateLayout(scope, mapOf(root to point)))
        val fallback = PolicyBranchEditing.displayTree(
            PolicyEditing.tree(before, folder)
        ).nodes.single()
        controller.handle(ExpertIntent.UpdateLayout(folder, mapOf(fallback.id to point)))
        val after = controller.state.value.draft
        assertEquals(setOf(scope, folder), after.trees.map { it.scope }.toSet())
        assertEquals(mapOf(root to point), after.trees.single { it.scope == scope }.positions)
        val board = after.trees.single { it.scope == folder }
        assertEquals(listOf(fallback), board.nodes)
        assertEquals(mapOf(fallback.id to point), board.positions)
        assertTrue(after.trees.all { it.defaultTarget == PolicyTarget.CurrentExit })
        assertEquals(before.device, after.device)
        assertEquals(before, controller.state.value.saved)
        assertEquals(after, writes.last())
    }

    @Test fun alignCommandCannotDiscardAPositionAddedWhileTheConfirmationWasOpen() = runTest {
        val controller = controller(FakeBackend())
        val key = PolicyCanvasKeys.ROOT
        val first = PolicyCanvasPoint(23f, 64f)
        controller.handle(ExpertIntent.UpdateLayout(PolicyScope.Device, mapOf(key to first)))
        val approved = controller.state.value.editorVersion
        val second = first.copy(x = 325f)
        controller.handle(ExpertIntent.UpdateLayout(PolicyScope.Device, mapOf(key to second)))
        val reset = ExpertIntent.UpdateLayout(PolicyScope.Device, clear = true)
        val late = runCatching { controller.handle(reset, approved) }
        assertTrue(late.exceptionOrNull() is IllegalArgumentException)
        assertEquals(mapOf(key to second), controller.state.value.draft.device.positions)
        controller.handle(reset, controller.state.value.editorVersion)
        assertTrue(controller.state.value.draft.device.positions.isEmpty())
    }

    @Test fun `canvas intent retains newly edited rule and does not restart or apply running tunnel`() = runTest {
        val backend = FakeBackend()
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        val applied = controller.state.value.appliedPolicy
        val node = PolicyNode("new", target = PolicyTarget.Block)
        val current = controller.state.value.draft
        controller.handle(ExpertIntent.Edit(current.copy(device = current.device.copy(nodes = listOf(node)))))
        val point = PolicyCanvasPoint(33f, 44f)
        controller.handle(ExpertIntent.UpdateLayout(PolicyScope.Device, mapOf("new" to point)))
        assertEquals(listOf(node), controller.state.value.draft.device.nodes)
        assertEquals(point, controller.state.value.draft.device.positions["new"])
        controller.handle(ExpertIntent.UpdateLayout(PolicyScope.Device, mapOf("removed" to point)))
        assertEquals(listOf(node), controller.state.value.draft.device.nodes)
        assertFalse("removed" in controller.state.value.draft.device.positions)
        controller.handle(ExpertIntent.UpdateLayout(PolicyScope.Device, clear = true))
        assertEquals(listOf(node), controller.state.value.draft.device.nodes)
        assertTrue(controller.state.value.draft.device.positions.isEmpty())
        assertEquals(applied, controller.state.value.appliedPolicy)
        assertEquals(1, backend.starts)
        assertEquals(ExpertSessionPhase.RUNNING, controller.state.value.phase)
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
            NetworkPolicy(), inventory, RoutePlatform.WINDOWS, backend, ExpertPolicyPersistence { _, _ -> }, backgroundScope,
            clockMs = { testScheduler.currentTime }, maintenanceIntervalMs = null, nextProbeIntervalMs = { 3_000 },
            wallClockMs = { 1_700_000_000_000 },
        )
        assertEquals(null, controller.state.value.runningSinceEpochMs)
        controller.handle(ExpertIntent.Start)
        assertEquals(ExpertSessionPhase.RUNNING, controller.state.value.phase)
        assertEquals(1_700_000_000_000, controller.state.value.runningSinceEpochMs)
        assertEquals(1_700_000_000_000L, controller.state.value.reasons.last().atMs)
        controller.handle(ExpertIntent.Stop)
        assertNull(controller.state.value.runningSinceEpochMs)
    }

    @Test fun `shared checks show the time of the reply even after wall clock changes`() = runTest {
        var wall = 1_755_000_000_990L
        val backend = FakeBackend()
        val runtime = controller(backend, wallClock = { wall })
        runtime.handle(ExpertIntent.Start)
        val key = ExpertExitKey("a")
        val status = ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.READY))
        runtime.onBackendEvent(status)
        val checkedAt = wall
        runtime.onBackendEvent(ExpertBackendEvent.Health(key, ExpertProbeResult(15)))
        assertEquals(checkedAt, runtime.state.value.exits.single().lastCheckMs)
        advanceTimeBy(800)
        wall -= 60_000
        runtime.onBackendEvent(status)
        val stillChecked = runtime.state.value.exits.single()
        assertEquals(checkedAt, stillChecked.lastCheckMs)
        assertEquals(15L, stillChecked.latencyMs)
        repeat(2) { runtime.onBackendEvent(ExpertBackendEvent.Health(key, ExpertProbeResult(null))) }
        runtime.onBackendEvent(status)
        assertEquals(ExitPhase.DEGRADED, runtime.state.value.exits.single().phase)
        assertEquals(wall, runtime.state.value.exits.single().lastCheckMs)
        assertEquals(wall, runtime.state.value.reasons.last().atMs)
        assertTrue(runtime.state.value.reasons.first().sequence < runtime.state.value.reasons.last().sequence)
        runtime.onBackendEvent(ExpertBackendEvent.ExitStatus(status.state.copy(phase = ExitPhase.SLEEPING)))
        assertNull(runtime.state.value.exits.single().lastCheckMs)
    }

    @Test fun `cold exit separates last response from the sample retained for ranking`() = runTest {
        var wall = 1_755_000_000_990L
        val runtime = controller(FakeBackend(), coldPolicy(), wallClock = { wall })
        runtime.handle(ExpertIntent.Start)
        val key = ExpertExitKey("a", "channel")
        runtime.requestExit(PolicyExit(PolicyTarget.Profile("a", routeScope = null), "channel"), "request")
        runtime.onBackendEvent(ExpertBackendEvent.Health(key, ExpertProbeResult(25)))
        val healthy = runtime.state.value.exits.single()
        assertEquals(wall, healthy.lastCheckMs)
        assertEquals(25L, healthy.latencyMs)
        wall += 4_000
        runtime.onBackendEvent(ExpertBackendEvent.Health(key, ExpertProbeResult(null)))
        val pending = runtime.state.value.exits.single()
        assertEquals(wall, pending.lastCheckMs)
        assertNull(pending.latencyMs)
        assertEquals(ExitPhase.READY, pending.phase)
    }

    @Test fun `confirmed simple VPN handover persists a profile route before any tunnel acquisition`() = runTest {
        val initial = NetworkPolicy(trees = listOf(PolicyTree(PolicyScope.Profile("a"), defaultTarget = PolicyTarget.CurrentExit)))
        val writes = mutableListOf<NetworkPolicy>()
        val backend = FakeBackend().apply { startAck = ExpertTunnelAck(TunIdentity("tun"), 1) }
        val controller = controller(
            backend, initial,
            ExpertPolicyPersistence { saved, draft ->
                assertEquals(saved, draft)
                writes += saved
            }
        )
        val target = PolicyTarget.Profile("a", routeScope = PolicyScope.Profile("a"))
        assertTrue(controller.prepareVpnHandover(initial, target))
        assertEquals(0, backend.starts)
        assertEquals(target, writes.single().device.defaultTarget)
        assertEquals(initial.trees, writes.single().trees)
        controller.handle(ExpertIntent.Start)
        assertEquals(ExpertSessionPhase.RUNNING, controller.state.value.phase)
        assertEquals(target, controller.state.value.appliedPolicy?.device?.defaultTarget)
    }

    @Test fun `handover rejects a stale prompt user draft or configured device path`() = runTest {
        val backend = FakeBackend()
        val controller = controller(backend)
        val target = PolicyTarget.Profile("a", routeScope = null)
        val initial = controller.state.value.saved
        assertFalse(controller.prepareVpnHandover(initial.copy(revision = 1), target))
        controller.handle(ExpertIntent.Edit(initial.copy(device = initial.device.copy(defaultTarget = PolicyTarget.Block))))
        assertFalse(controller.prepareVpnHandover(initial, target))
        controller.handle(ExpertIntent.SaveDraft)
        assertFalse(controller.prepareVpnHandover(controller.state.value.saved, target))
        assertEquals(PolicyTarget.Block, controller.state.value.saved.device.defaultTarget)
        assertEquals(0, backend.starts)
    }

    @Test fun `handover persistence failure or missing profile cannot stop the previous VPN`() = runTest {
        val backend = FakeBackend()
        val initial = NetworkPolicy()
        val controller = controller(backend, initial, ExpertPolicyPersistence { _, _ -> error("disk unavailable") })
        assertFalse(controller.prepareVpnHandover(initial, PolicyTarget.Profile("missing", routeScope = null)))
        assertFalse(controller.prepareVpnHandover(initial, PolicyTarget.Profile("a", routeScope = null)))
        assertEquals(initial, controller.state.value.saved)
        assertEquals(initial, controller.state.value.draft)
        assertEquals(0, backend.starts)
        assertTrue(controller.state.value.errors.isNotEmpty())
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

    @Test fun `saved draft does not alter active rules until matching native apply acknowledgement`() = runTest {
        val backend = FakeBackend()
        val writes = mutableListOf<NetworkPolicy>()
        val controller = controller(backend, persist = ExpertPolicyPersistence { saved, _ -> writes += saved })
        controller.handle(ExpertIntent.Start)
        controller.handle(ExpertIntent.Edit(NetworkPolicy(device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Block))))
        assertTrue(controller.state.value.hasDraftChanges)
        assertEquals(0L, controller.state.value.appliedRevision)
        controller.handle(ExpertIntent.SaveDraft)
        assertEquals(1L, controller.state.value.saved.revision)
        assertEquals(0L, controller.state.value.appliedRevision)
        controller.handle(ExpertIntent.ApplySaved)
        assertEquals(1L, controller.state.value.appliedRevision)
        assertEquals(TunIdentity("tun"), controller.state.value.tun)
        assertEquals(2, writes.size)
    }

    @Test fun flowHistoryUsesOnlyAcknowledgedPoliciesAndFollowsTheLifetimeOfTheTunnel() = runTest {
        val backend = FakeBackend()
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        val tun = requireNotNull(controller.state.value.tun)
        val recorded = ExpertConnectionObservation(
            "old", destination = "example.test", protocol = "tcp",
            decision = "open", active = true, startedAtMs = 10, policyRevision = 0, identity = tun
        )
        controller.onBackendEvent(ExpertBackendEvent.Observation(recorded, tun))
        val blocked = NetworkPolicy(device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Block))
        controller.handle(ExpertIntent.Edit(blocked))
        controller.handle(ExpertIntent.SaveDraft)
        val saved = controller.state.value.saved
        assertEquals(1L, saved.revision)
        assertNull(controller.state.value.policyHistory.policy(tun, saved.revision))
        backend.applyFailure = "synthetic failure"
        controller.handle(ExpertIntent.ApplySaved)
        assertNull(controller.state.value.policyHistory.policy(tun, saved.revision))
        backend.applyFailure = null
        controller.handle(ExpertIntent.ApplySaved)
        val after = controller.state.value
        assertEquals(saved, after.policyHistory.policy(tun, saved.revision))
        assertEquals(PolicyTarget.Direct, after.recordedPolicy(recorded)?.device?.defaultTarget)
        assertNull(after.recordedPolicy(recorded.copy(identity = TunIdentity("foreign"), policyRevision = saved.revision)))
        controller.handle(ExpertIntent.ClearConnectionHistory)
        assertEquals(PolicyTarget.Direct, controller.state.value.recordedPolicy(recorded)?.device?.defaultTarget)
        controller.onBackendEvent(ExpertBackendEvent.Observation(recorded.copy(active = false), tun))
        controller.handle(ExpertIntent.ClearConnectionHistory)
        assertNull(controller.state.value.recordedPolicy(recorded))
        assertEquals(saved, controller.state.value.policyHistory.policy(tun, saved.revision))
        controller.handle(ExpertIntent.Stop)
        controller.handle(ExpertIntent.ClearConnectionHistory)
        assertNull(controller.state.value.policyHistory.policy(tun, saved.revision))
    }

    @Test fun flowRevisionsAreBoundedAndAnUnknownPathCannotInheritProtection() {
        val tun = TunIdentity("instance", "test")
        val rule = PolicyNode("r", protected = true, target = PolicyTarget.Block)
        val old = NetworkPolicy(device = PolicyTree(PolicyScope.Device, nodes = listOf(rule)))
        var book = ExpertPolicyHistory.Empty.acknowledged(tun, old)
        assertTrue(book.protected(tun, 0, listOf("r")))
        assertFalse(book.protected(tun, 0, listOf("r", "unknown")))
        assertFalse(book.protected(tun, 1, listOf("r")))
        assertFalse(book.protected(tun.copy(interfaceId = "other"), 0, listOf("r")))
        for (i in 1..ExpertPolicyHistory.MAX_REVISIONS) book = book.acknowledged(tun, NetworkPolicy(revision = i.toLong()))
        assertNull(book.policy(tun, 0))
        assertEquals(1L, book.policy(tun, 1)?.revision)
        val heavy = old.copy(revision = 100, device = old.device.copy(nodes = List(8_100) { rule.copy(id = "r-$it") }))
        book = book.acknowledged(tun, heavy)
        assertNull(book.policy(tun, 1))
        assertTrue(heavy === book.policy(tun, 100))
    }

    @Test fun delayedActionsCannotTouchANewerDraftSavedPolicyOrTunnel() = runTest {
        val backend = FakeBackend()
        val writes = mutableListOf<NetworkPolicy>()
        val controller = controller(backend, persist = ExpertPolicyPersistence { _, draft -> writes += draft })
        controller.handle(ExpertIntent.Start)
        val old = controller.state.value.editorVersion
        val blocked = NetworkPolicy(device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Block))
        controller.handle(ExpertIntent.Edit(blocked))
        val dirty = controller.state.value
        for (intent in listOf(
            ExpertIntent.DiscardDraft, ExpertIntent.SaveDraft, ExpertIntent.RestoreAppliedToDraft,
            ExpertIntent.ApplySaved
        )) {
            val issue = runCatching { controller.handle(intent, old) }.exceptionOrNull()
            assertTrue("Unexpected outcome for $intent", issue is IllegalArgumentException)
            assertEquals(dirty.draft, controller.state.value.draft)
            assertEquals(1, writes.size)
        }
        // A telemetry-only update does not invalidate a deliberate Save.
        val seen = dirty.copy(networkReason = "Wi-Fi").editorVersion
        controller.handle(ExpertIntent.SaveDraft, seen)
        val saved = controller.state.value
        assertEquals(1L, saved.saved.revision)
        assertTrue(runCatching { controller.handle(ExpertIntent.ApplySaved, dirty.editorVersion) }.isFailure)
        assertTrue(
            runCatching {
                controller.handle(ExpertIntent.ApplySaved, saved.copy(tun = TunIdentity("other")).editorVersion)
            }.isFailure
        )
        assertEquals(0L, controller.state.value.appliedRevision)
        controller.handle(ExpertIntent.ApplySaved, saved.editorVersion)
        assertEquals(1L, controller.state.value.appliedRevision)
        assertEquals(2, writes.size)
    }

    @Test fun diskFailureWhileReplacingTheDraftPreservesExactlyWhatWasOpen() = runTest {
        var writable = true
        val controller = controller(FakeBackend(), persist = ExpertPolicyPersistence { _, _ -> check(writable) })
        controller.handle(ExpertIntent.Start)
        controller.handle(ExpertIntent.Edit(NetworkPolicy(device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Block))))
        val dirty = controller.state.value
        writable = false
        for (intent in listOf(ExpertIntent.DiscardDraft, ExpertIntent.RestoreAppliedToDraft)) {
            controller.handle(intent, dirty.editorVersion)
            assertTrue(controller.state.value.errors.isNotEmpty())
            assertEquals(dirty.draft, controller.state.value.draft)
            assertEquals(dirty.saved, controller.state.value.saved)
        }
        writable = true
        controller.handle(ExpertIntent.RestoreAppliedToDraft, dirty.editorVersion)
        assertEquals(dirty.appliedPolicy, controller.state.value.draft)
        assertTrue(controller.state.value.errors.isEmpty())
    }

    @Test fun `failed persistence cannot advance saved revision or discard draft`() = runTest {
        val controller = controller(FakeBackend(), persist = ExpertPolicyPersistence { _, _ -> error("disk full") })
        controller.handle(ExpertIntent.Edit(NetworkPolicy(device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Block))))
        controller.handle(ExpertIntent.SaveDraft)
        assertEquals(0L, controller.state.value.saved.revision)
        assertTrue(controller.state.value.hasDraftChanges)
        // Raw exception text goes to the journal; the screen gets a sentence of our own.
        val shown = controller.state.value.errors.single()
        assertFalse(shown.contains("disk full"))
        assertTrue(UserText.isOurs(shown))
    }

    @Test fun `inventory refresh and native mode acknowledgements cannot confirm an unwritten draft`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val backend = FakeBackend().apply { startGate = gate }
        val controller = controller(backend, persist = ExpertPolicyPersistence { _, _ -> error("disk full") })
        val edited = NetworkPolicy(device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Block))
        controller.handle(ExpertIntent.Edit(edited))
        val sticky = checkNotNull(controller.state.value.draftPersistenceError)
        assertFalse(sticky.contains("disk full"))
        assertTrue(UserText.isOurs(sticky))
        controller.handle(ExpertIntent.InventoryChanged(inventory))
        controller.handle(ExpertIntent.WorkspaceChanged(NetworkPolicy(), edited, inventory))
        assertEquals(sticky, controller.state.value.draftPersistenceError)
        assertTrue(sticky in controller.state.value.errors)
        val startup = async { controller.handle(ExpertIntent.Start) }
        runCurrent()
        assertEquals(ExpertSessionPhase.STARTING, controller.state.value.phase)
        assertTrue(sticky in controller.state.value.errors)
        gate.complete(Unit)
        startup.await()
        assertEquals(ExpertSessionPhase.RUNNING, controller.state.value.phase)
        assertEquals(0L, controller.state.value.appliedRevision)
        controller.handle(ExpertIntent.ApplySaved)
        assertTrue(sticky in controller.state.value.errors)
        assertEquals(edited, controller.state.value.draft)
        controller.handle(ExpertIntent.Stop)
        assertEquals(ExpertSessionPhase.STOPPED, controller.state.value.phase)
        assertEquals(sticky, controller.state.value.draftPersistenceError)
        assertTrue(sticky in controller.state.value.errors)
    }

    @Test fun `save without draft changes retries a failed write before clearing persistence failure`() = runTest {
        var broken = true
        var writes = 0
        val controller = controller(
            FakeBackend(),
            persist = ExpertPolicyPersistence { _, _ ->
                writes++
                check(!broken) { "disk full" }
            }
        )
        controller.handle(ExpertIntent.Edit(NetworkPolicy()))
        assertFalse(controller.state.value.hasDraftChanges)
        assertTrue(controller.state.value.draftPersistenceError != null)
        broken = false
        controller.handle(ExpertIntent.SaveDraft)
        assertEquals(2, writes)
        assertEquals(0L, controller.state.value.saved.revision)
        assertNull(controller.state.value.draftPersistenceError)
        assertTrue(controller.state.value.errors.isEmpty())
    }

    @Test fun `durable save clears persistence failure while active native policy stays unchanged`() = runTest {
        var broken = true
        val controller = controller(
            FakeBackend(),
            persist = ExpertPolicyPersistence { _, _ ->
                check(!broken) { "disk full" }
            }
        )
        controller.handle(ExpertIntent.Start)
        val applied = controller.state.value.appliedPolicy
        controller.handle(
            ExpertIntent.Edit(
                NetworkPolicy(
                    device = PolicyTree(
                        PolicyScope.Device,
                        defaultTarget = PolicyTarget.Block
                    )
                )
            )
        )
        assertTrue(controller.state.value.draftPersistenceError != null)
        broken = false
        controller.handle(ExpertIntent.SaveDraft)
        assertNull(controller.state.value.draftPersistenceError)
        assertTrue(controller.state.value.errors.isEmpty())
        assertEquals(1L, controller.state.value.saved.revision)
        assertEquals(0L, controller.state.value.appliedRevision)
        assertEquals(applied, controller.state.value.appliedPolicy)
        assertEquals(ExpertSessionPhase.RUNNING, controller.state.value.phase)
    }

    @Test fun `failed atomic apply retains prior revision and redacts backend errors`() = runTest {
        val backend = FakeBackend().apply { applyFailure = "password\":\"secret\" vless://bad@server pbk=secret" }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        controller.handle(ExpertIntent.Edit(NetworkPolicy(device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Block))))
        controller.handle(ExpertIntent.SaveDraft)
        controller.handle(ExpertIntent.ApplySaved)
        assertEquals(0L, controller.state.value.appliedRevision)
        assertEquals(ExpertSessionPhase.RUNNING, controller.state.value.phase)
        assertFalse(controller.state.value.reasons.joinToString { it.message }.contains("vless://bad"))
        assertFalse(controller.state.value.reasons.joinToString { it.message }.contains("pbk=secret"))
    }

    @Test fun `exact native failure is human readable platform neutral while unknown failures retain redaction`() = runTest {
        val backend = FakeBackend().apply { applyFailure = "tun_identity_unavailable" }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        controller.handle(ExpertIntent.ApplySaved)
        val known = controller.state.value.errors.single()
        assertTrue(known.contains("Не удалось подтвердить собственный адаптер TUN"))
        assertFalse(known.contains("Windows"))
        assertFalse(known.contains("tun_identity_unavailable"))
        val unknown = "Unknown native error " + "x".repeat(200)
        backend.applyFailure = "$unknown \"password\":\"private\" vless://private@server"
        controller.handle(ExpertIntent.ApplySaved)
        val safeUnknown = controller.state.value.errors.single()
        // An unknown native message is not shown raw: the person reads our sentence, the journal keeps the original.
        assertFalse(safeUnknown.contains(unknown))
        assertFalse(safeUnknown.contains("private"))
        assertTrue(safeUnknown.contains("Подробности — в журнале"))
    }

    @Test fun `changed interface identity invalidates active revision`() = runTest {
        val backend = FakeBackend().apply { applyIdentity = TunIdentity("tun", "replacement") }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        controller.handle(ExpertIntent.ApplySaved)
        assertEquals(ExpertSessionPhase.FAILED, controller.state.value.phase)
        assertNull(controller.state.value.appliedRevision)
    }

    @Test fun `wrong apply revision exposes the cause to the screen without claiming an active policy`() = runTest {
        val backend = FakeBackend().apply { applyRevision = 99 }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        val edited = NetworkPolicy(device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Block))
        controller.handle(ExpertIntent.Edit(edited))
        controller.handle(ExpertIntent.SaveDraft)
        controller.handle(ExpertIntent.ApplySaved)

        val snapshot = controller.state.value
        assertEquals(ExpertSessionPhase.FAILED, snapshot.phase)
        assertEquals(1L, snapshot.saved.revision)
        assertEquals(snapshot.saved, snapshot.draft)
        assertNull(snapshot.appliedRevision)
        assertNull(snapshot.appliedPolicy)
        assertFalse(snapshot.applying)
        assertTrue(snapshot.errors.single().contains("Ядро сообщило другую версию"))
        assertEquals(snapshot.errors.single(), snapshot.reasons.last().message)
    }

    @Test fun `cancelled apply exposes uncertainty and preserves the saved draft`() = runTest {
        val backend = FakeBackend().apply { applyGate = CompletableDeferred() }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        val edited = NetworkPolicy(device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Block))
        controller.handle(ExpertIntent.Edit(edited))
        controller.handle(ExpertIntent.SaveDraft)
        val applying = async { controller.handle(ExpertIntent.ApplySaved) }
        runCurrent()
        assertTrue(controller.state.value.applying)
        applying.cancel()
        applying.join()

        val snapshot = controller.state.value
        assertEquals(ExpertSessionPhase.FAILED, snapshot.phase)
        assertEquals(1L, snapshot.saved.revision)
        assertEquals(snapshot.saved, snapshot.draft)
        assertNull(snapshot.appliedRevision)
        assertNull(snapshot.appliedPolicy)
        assertFalse(snapshot.applying)
        assertTrue(snapshot.errors.single().contains("Применение прервано"))
        assertEquals(snapshot.errors.single(), snapshot.reasons.last().message)
    }

    @Test fun `late start completion after stop cannot reactivate tunnel`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val backend = FakeBackend().apply { startGate = gate }
        val controller = controller(backend)
        val startup = async { controller.handle(ExpertIntent.Start) }
        runCurrent()
        assertEquals(ExpertSessionPhase.STARTING, controller.state.value.phase)
        controller.handle(ExpertIntent.Stop)
        gate.complete(Unit)
        startup.await()
        assertEquals(ExpertSessionPhase.STOPPED, controller.state.value.phase)
        assertNull(controller.state.value.appliedRevision)
        assertTrue(backend.stops.contains(TunIdentity("tun")))
    }

    @Test fun `cancelled startup releases owned backend without leaving starting phase`() = runTest {
        val backend = FakeBackend().apply { startGate = CompletableDeferred() }
        val controller = controller(backend)
        val startup = async { controller.handle(ExpertIntent.Start) }
        runCurrent()
        assertEquals(ExpertSessionPhase.STARTING, controller.state.value.phase)
        startup.cancel()
        startup.join()
        assertEquals(ExpertSessionPhase.STOPPED, controller.state.value.phase)
        assertNull(controller.state.value.appliedRevision)
        assertEquals(listOf<TunIdentity?>(null), backend.stops)
    }

    @Test fun `cancelled capability negotiation releases control host before any tunnel starts`() = runTest {
        val backend = FakeBackend().apply { negotiateGate = CompletableDeferred() }
        val controller = controller(backend)
        val startup = async { controller.handle(ExpertIntent.Start) }
        runCurrent()
        startup.cancel()
        startup.join()
        assertEquals(0, backend.starts)
        assertEquals(ExpertSessionPhase.STOPPED, controller.state.value.phase)
        assertEquals(listOf<TunIdentity?>(null), backend.stops)
    }

    private class BusyEditor {
        private val persisting = CountDownLatch(1)
        private val release = CountDownLatch(1)
        val store = ExpertPolicyPersistence { _, _ ->
            persisting.countDown()
            check(release.await(10, TimeUnit.SECONDS))
        }

        suspend fun whileLocked(scope: TestScope, runtime: ExpertRuntimeController, action: () -> Unit) {
            val editing = scope.async(Dispatchers.IO) {
                val blocked = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Block)
                runtime.handle(ExpertIntent.Edit(NetworkPolicy(device = blocked)))
            }
            try {
                assertTrue(persisting.await(5, TimeUnit.SECONDS))
                action()
            } finally {
                release.countDown()
            }
            editing.await()
            assertEquals(PolicyTarget.Block, runtime.state.value.draft.device.defaultTarget)
        }
    }

    @Test fun cancellationWhileWaitingForTheEditorAfterNegotiationDoesNotLeaveStartingOnScreen() = runTest {
        val backend = FakeBackend().apply { negotiateGate = CompletableDeferred() }
        val editor = BusyEditor()
        val runtime = controller(backend, persist = editor.store)
        val startup = async { runtime.handle(ExpertIntent.Start) }
        runCurrent()
        editor.whileLocked(this, runtime) {
            backend.negotiateGate!!.complete(Unit)
            runCurrent()
            assertEquals(ExpertSessionPhase.STARTING, runtime.state.value.phase)
            startup.cancel()
            runCurrent()
        }
        startup.join()
        assertEquals(0, backend.starts)
        assertEquals(ExpertSessionPhase.STOPPED, runtime.state.value.phase)
        assertEquals(listOf<TunIdentity?>(null), backend.stops)
    }

    @Test fun completedStopIsRecordedIfTheCallerLeavesWhileTheEditorIsWriting() = runTest {
        for (error in listOf(null, "stop failed")) {
            val backend = FakeBackend().apply {
                stopGate = CompletableDeferred()
                stopFailure = error
            }
            val editor = BusyEditor()
            val runtime = controller(backend, persist = editor.store)
            runtime.startWithLiveEvidence()
            val task = async { runtime.handle(ExpertIntent.Stop) }
            runCurrent()
            editor.whileLocked(this, runtime) {
                backend.stopGate!!.complete(Unit)
                runCurrent()
                task.cancel()
                runCurrent()
            }
            task.join()
            val stopped = runtime.state.value
            assertEquals(if (error == null) ExpertSessionPhase.STOPPED else ExpertSessionPhase.FAILED, stopped.phase)
            assertEquals(error == null, stopped.tun == null)
            assertEquals(listOf(TunIdentity("tun")), backend.stops)
        }
    }

    @Test fun completedApplyIsRecordedIfTheCallerLeavesWhileTheEditorIsWriting() = runTest {
        val uncertain = ExpertStateUncertainException("lost ACK")
        for (failure in listOf(null, IllegalStateException("before commit"), uncertain)) {
            val backend = FakeBackend().apply {
                applyGate = CompletableDeferred()
                applyProblem = failure
            }
            val editor = BusyEditor()
            val runtime = controller(backend, persist = editor.store)
            runtime.startWithLiveEvidence()
            val task = async { runtime.handle(ExpertIntent.ApplySaved) }
            runCurrent()
            editor.whileLocked(this, runtime) {
                backend.applyGate!!.complete(Unit)
                runCurrent()
                task.cancel()
                runCurrent()
            }
            task.join()
            val outcome = runtime.state.value
            assertFalse(outcome.applying)
            assertEquals(if (failure === uncertain) ExpertSessionPhase.FAILED else ExpertSessionPhase.RUNNING, outcome.phase)
            assertEquals(failure != null, outcome.errors.isNotEmpty())
            assertEquals(if (failure === uncertain) null else 0L, outcome.appliedRevision)
        }
    }

    @Test fun `unconfirmed cancellation cleanup requires explicit stop before a new start`() = runTest {
        val backend = FakeBackend().apply {
            startGate = CompletableDeferred()
            stopFailure = "host still running"
        }
        val controller = controller(backend)
        val startup = async { controller.handle(ExpertIntent.Start) }
        runCurrent()
        startup.cancel()
        startup.join()
        assertEquals(ExpertSessionPhase.FAILED, controller.state.value.phase)
        controller.handle(ExpertIntent.Start)
        assertEquals(1, backend.starts)
        backend.stopFailure = null
        controller.handle(ExpertIntent.Stop)
        assertEquals(ExpertSessionPhase.STOPPED, controller.state.value.phase)
    }

    @Test fun `cancelled stop leaves retryable unconfirmed state instead of permanent stopping`() = runTest {
        val backend = FakeBackend().apply { stopGate = CompletableDeferred() }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        val stopping = async { controller.handle(ExpertIntent.Stop) }
        runCurrent()
        assertEquals(ExpertSessionPhase.STOPPING, controller.state.value.phase)
        stopping.cancel()
        stopping.join()
        assertEquals(ExpertSessionPhase.FAILED, controller.state.value.phase)
        assertNull(controller.state.value.appliedRevision)
        assertEquals(TunIdentity("tun"), controller.state.value.tun)
        backend.stopGate = null
        controller.handle(ExpertIntent.Stop)
        assertEquals(ExpertSessionPhase.STOPPED, controller.state.value.phase)
        assertNull(controller.state.value.tun)
    }

    @Test fun `failed explicit stop during startup blocks restart until cleanup is confirmed`() = runTest {
        val backend = FakeBackend().apply {
            startGate = CompletableDeferred()
            stopFailure = "cleanup not confirmed"
        }
        val controller = controller(backend)
        val startup = async { controller.handle(ExpertIntent.Start) }
        runCurrent()
        controller.handle(ExpertIntent.Stop)
        assertEquals(ExpertSessionPhase.FAILED, controller.state.value.phase)
        assertNull(controller.state.value.tun)
        val retry = async { controller.handle(ExpertIntent.Start) }
        runCurrent()
        assertEquals(1, backend.starts)
        retry.await()
        startup.cancel()
        startup.join()
        backend.stopFailure = null
        backend.startGate = null
        controller.handle(ExpertIntent.Stop)
        controller.handle(ExpertIntent.Start)
        assertEquals(2, backend.starts)
        assertEquals(ExpertSessionPhase.RUNNING, controller.state.value.phase)
    }

    @Test fun `cancelled explicit stop before startup identity blocks restart until cleanup is confirmed`() = runTest {
        val backend = FakeBackend().apply {
            startGate = CompletableDeferred()
            stopGate = CompletableDeferred()
        }
        val controller = controller(backend)
        val startup = async { controller.handle(ExpertIntent.Start) }
        runCurrent()
        val stopping = async { controller.handle(ExpertIntent.Stop) }
        runCurrent()
        stopping.cancel()
        stopping.join()
        backend.stopGate!!.complete(Unit)
        assertEquals(ExpertSessionPhase.FAILED, controller.state.value.phase)
        assertNull(controller.state.value.tun)
        val retry = async { controller.handle(ExpertIntent.Start) }
        runCurrent()
        assertEquals(1, backend.starts)
        retry.await()
        startup.cancel()
        startup.join()
        backend.stopGate = null
        backend.startGate = null
        controller.handle(ExpertIntent.Stop)
        controller.handle(ExpertIntent.Start)
        assertEquals(2, backend.starts)
        assertEquals(ExpertSessionPhase.RUNNING, controller.state.value.phase)
    }

    @Test fun `two first flows coalesce one independent wake and both are admitted`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val backend = FakeBackend().apply { wakeGate = gate }
        val controller = controller(backend, initial = coldPolicy())
        controller.handle(ExpertIntent.Start)
        val exit = PolicyExit(PolicyTarget.Profile("a", routeScope = null), "channel")
        val first = async { controller.requestExit(exit, "first") }
        val second = async { controller.requestExit(exit, "second") }
        runCurrent()
        assertEquals(1, backend.wakes.size)
        assertEquals(2, controller.state.value.exits.single().pendingFlows)
        gate.complete(Unit)
        assertTrue(first.await() is ExpertExitResolution.Ready)
        assertTrue(second.await() is ExpertExitResolution.Ready)
        assertEquals(2, controller.state.value.exits.single().activeFlows)
    }

    @Test fun `bounded pending queue refuses excess flow without direct fallback`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val backend = FakeBackend().apply { wakeGate = gate }
        val controller = controller(backend, initial = coldPolicy(maxPending = 1))
        controller.handle(ExpertIntent.Start)
        val exit = PolicyExit(PolicyTarget.Profile("a", routeScope = null), "channel")
        val first = async { controller.requestExit(exit, "first") }
        runCurrent()
        assertTrue(controller.requestExit(exit, "excess") is ExpertExitResolution.Blocked)
        gate.complete(Unit)
        first.await()
        assertEquals(1, backend.wakes.size)
    }

    @Test fun `first flow deadline rejects while wake may finish without it`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val backend = FakeBackend().apply { wakeGate = gate }
        val controller = controller(backend, initial = coldPolicy(firstFlowMs = 1_000, startupMs = 5_000))
        controller.handle(ExpertIntent.Start)
        assertEquals(ExpertSessionPhase.RUNNING, controller.state.value.phase)
        val request = async { controller.requestExit(PolicyExit(PolicyTarget.Profile("a", routeScope = null), "channel"), "flow") }
        runCurrent()
        advanceTimeBy(1_001)
        runCurrent()
        assertTrue(request.await() is ExpertExitResolution.Blocked)
        assertEquals(0, controller.state.value.exits.single().pendingFlows)
        gate.complete(Unit)
        runCurrent()
        assertEquals(ExitPhase.READY, controller.state.value.exits.single().phase)
        assertEquals(0, controller.state.value.exits.single().activeFlows)
    }

    @Test fun `quiet open connections keep cold exit alive and probe never resets idle`() = runTest {
        val backend = FakeBackend()
        val controller = controller(backend, initial = coldPolicy(idleMs = 1_000))
        controller.handle(ExpertIntent.Start)
        assertEquals(ExpertSessionPhase.RUNNING, controller.state.value.phase)
        val key = ExpertExitKey("a", "channel")
        val resolution = controller.requestExit(PolicyExit(PolicyTarget.Profile("a", routeScope = null), "channel"), "flow")
        assertTrue(resolution is ExpertExitResolution.Ready)
        advanceTimeBy(2_000)
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertTrue(backend.sleeps.isEmpty())
        controller.onBackendEvent(ExpertBackendEvent.FlowClosed(key, "flow"))
        advanceTimeBy(1_001)
        controller.onBackendEvent(ExpertBackendEvent.Health(key, ExpertProbeResult(25)))
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertEquals(listOf(key), backend.sleeps)
        assertEquals(ExitPhase.SLEEPING, controller.state.value.exits.single().phase)
    }

    @Test fun stableChoiceUsesAllRecentSamplesWithinTheSameFolderAndNetwork() = runTest {
        val policy = NetworkPolicy(folderPolicies = listOf(FolderPolicy("folder", FolderSelection.STABLE, autoSwap = true)))
        val target = PolicyExit(PolicyTarget.Folder("folder", routeScope = null))
        for (reset in listOf("recent", "expired", "handover")) {
            val controller = controller(FakeBackend(), initial = policy)
            controller.handle(ExpertIntent.Start)
            val a = ExpertExitKey("a", folderId = "folder")
            val b = ExpertExitKey("b", folderId = "folder")
            suspend fun record(key: ExpertExitKey, ms: Long?) {
                controller.onBackendEvent(ExpertBackendEvent.Health(key, ExpertProbeResult(ms)))
            }
            record(a, null)
            repeat(3) { record(b, 55) }
            when (reset) {
                "expired" -> advanceTimeBy(StableRank.WINDOW_MS + 1)
                "handover" -> controller.handle(ExpertIntent.NetworkChanged)
            }
            repeat(8) { record(ExpertExitKey("a"), 10) }
            record(a, 10)
            record(b, 55)
            val picked = controller.requestExit(target, "open") as ExpertExitResolution.Ready
            assertEquals(reset, if (reset == "recent") b else a, picked.key)
        }
    }

    @Test fun folderRevalidatesItsWorkingMemberOnExpiryAndAfterHandoverEvenIfAnotherAnswersFaster() = runTest {
        val target = PolicyExit(PolicyTarget.Folder("folder", routeScope = null))
        val a = ExpertExitKey("a", folderId = "folder")
        val b = ExpertExitKey("b", folderId = "folder")
        for (autoSwap in listOf(true, false)) {
            val backend = FakeBackend().apply {
                probeResults[a] = ExpertProbeResult(12)
                probeResults[b] = ExpertProbeResult(51)
            }
            val policy = FolderPolicy("folder", FolderSelection.LATENCY_AT_SELECTION, autoSwap = autoSwap, freshnessMs = 1_000)
            val controller = controller(backend, initial = NetworkPolicy(folderPolicies = listOf(policy)))
            controller.handle(ExpertIntent.Start)
            controller.onBackendEvent(ExpertBackendEvent.Health(b, ExpertProbeResult(51)))
            assertEquals(b, (controller.requestExit(target, "first") as ExpertExitResolution.Ready).key)
            advanceTimeBy(1_001)
            controller.onBackendEvent(ExpertBackendEvent.Health(a, ExpertProbeResult(12)))
            assertEquals(b, (controller.requestExit(target, "expired") as ExpertExitResolution.Ready).key)
            controller.handle(ExpertIntent.NetworkChanged)
            assertEquals(b, (controller.requestExit(target, "handover") as ExpertExitResolution.Ready).key)
            assertEquals(listOf(b, b), backend.probedExits)
            assertEquals(1, backend.starts)
        }
    }

    @Test fun failedRecheckDoesNotQuietlyEnableAutomaticFailover() = runTest {
        val target = PolicyExit(PolicyTarget.Folder("folder", routeScope = null))
        val current = ExpertExitKey("b", folderId = "folder")
        val backup = ExpertExitKey("a", folderId = "folder")
        for (allow in listOf(false, true)) {
            val backend = FakeBackend().apply { probeResults[current] = ExpertProbeResult(null, "unavailable") }
            val policy = FolderPolicy("folder", FolderSelection.STABLE, autoSwap = allow, freshnessMs = 1_000)
            val controller = controller(backend, initial = NetworkPolicy(folderPolicies = listOf(policy)))
            controller.handle(ExpertIntent.Start)
            controller.onBackendEvent(ExpertBackendEvent.Health(current, ExpertProbeResult(15)))
            assertEquals(current, (controller.requestExit(target, "open") as ExpertExitResolution.Ready).key)
            advanceTimeBy(1_001)
            controller.onBackendEvent(ExpertBackendEvent.Health(backup, ExpertProbeResult(25)))
            assertTrue(controller.requestExit(target, "expired") is ExpertExitResolution.Blocked)
            val confirmed = controller.requestExit(target, "confirmed")
            if (allow) {
                assertEquals(backup, (confirmed as ExpertExitResolution.Ready).key)
            } else {
                assertTrue(confirmed is ExpertExitResolution.Blocked)
            }
            if (!allow) {
                repeat(25) {
                    assertTrue(controller.requestExit(target, "cooldown-$it") is ExpertExitResolution.Blocked)
                }
            }
            assertEquals(listOf(current), backend.recoveries)
            assertEquals(listOf(current, current, current), backend.probedExits)
        }
    }

    @Test fun `folder keeps healthy HTTPS exit despite faster neighbor`() = runTest {
        val backend = FakeBackend().apply {
            probeResults[ExpertExitKey("a")] = ExpertProbeResult(100)
            probeResults[ExpertExitKey("b")] = ExpertProbeResult(50)
        }
        // Legacy LOWEST_LATENCY migrates to STABLE: never leave a healthy exit for speed.
        val policy = NetworkPolicy(folderPolicies = listOf(FolderPolicy("folder", FolderSelection.LOWEST_LATENCY, autoSwap = true)))
        val controller = controller(backend, initial = policy)
        controller.handle(ExpertIntent.Start)
        val target = PolicyExit(PolicyTarget.Folder("folder", routeScope = null))
        val first = controller.requestExit(target, "flow") as ExpertExitResolution.Ready
        controller.onBackendEvent(ExpertBackendEvent.Health(ExpertExitKey("a", folderId = "folder"), ExpertProbeResult(45)))
        controller.onBackendEvent(ExpertBackendEvent.Health(ExpertExitKey("b", folderId = "folder"), ExpertProbeResult(20)))
        val next = controller.requestExit(target, "next") as ExpertExitResolution.Ready
        assertEquals(first.key.profileId, next.key.profileId)
    }

    @Test fun `legacy fastest never switches healthy exit for a clear latency gain`() = runTest {
        val backend = FakeBackend().apply {
            probeResults[ExpertExitKey("a")] = ExpertProbeResult(100)
            probeResults[ExpertExitKey("b")] = ExpertProbeResult(200)
        }
        val policy = NetworkPolicy(folderPolicies = listOf(FolderPolicy("folder", FolderSelection.LOWEST_LATENCY, autoSwap = true)))
        val controller = controller(backend, initial = policy)
        controller.handle(ExpertIntent.Start)
        val target = PolicyExit(PolicyTarget.Folder("folder", routeScope = null))
        val first = (controller.requestExit(target, "one") as ExpertExitResolution.Ready).key.profileId
        controller.onBackendEvent(ExpertBackendEvent.Health(ExpertExitKey("b", folderId = "folder"), ExpertProbeResult(20)))
        assertEquals(first, (controller.requestExit(target, "two") as ExpertExitResolution.Ready).key.profileId)
    }

    @Test fun `dead active folder exit swaps after two failed checks without replacing TUN`() = runTest {
        val backend = FakeBackend().apply {
            probeResults[ExpertExitKey("a")] = ExpertProbeResult(40)
            probeResults[ExpertExitKey("b")] = ExpertProbeResult(50)
        }
        val policy = NetworkPolicy(folderPolicies = listOf(FolderPolicy("folder", autoSwap = true)))
        val controller = controller(backend, initial = policy)
        controller.handle(ExpertIntent.Start)
        val target = PolicyExit(PolicyTarget.Folder("folder", routeScope = null))
        assertEquals("a", (controller.requestExit(target, "one") as ExpertExitResolution.Ready).key.profileId)
        backend.probeResults[ExpertExitKey("a")] = ExpertProbeResult(null, "still dead after reset")
        controller.onBackendEvent(ExpertBackendEvent.Health(ExpertExitKey("a", folderId = "folder"), ExpertProbeResult(null, "dead")))
        controller.onBackendEvent(ExpertBackendEvent.Health(ExpertExitKey("a", folderId = "folder"), ExpertProbeResult(null, "dead")))
        assertEquals("b", (controller.requestExit(target, "two") as ExpertExitResolution.Ready).key.profileId)
        assertEquals(1, backend.starts)
        assertEquals(TunIdentity("tun"), controller.state.value.tun)
        assertTrue(backend.recoveries.any { it.profileId == "a" })
    }

    @Test fun `dead folder current exit recovers before a healthy neighbor is selected`() = runTest {
        val backend = FakeBackend()
        val policy = NetworkPolicy(folderPolicies = listOf(FolderPolicy("folder", autoSwap = true)))
        val controller = controller(backend, initial = policy)
        controller.handle(ExpertIntent.Start)
        val target = PolicyExit(PolicyTarget.Folder("folder", routeScope = null))
        val first = (controller.requestExit(target, "one") as ExpertExitResolution.Ready).key
        assertEquals("a", first.profileId)
        repeat(2) { controller.onBackendEvent(ExpertBackendEvent.Health(first, ExpertProbeResult(null, "dead"))) }
        assertEquals("a", (controller.requestExit(target, "two") as ExpertExitResolution.Ready).key.profileId)
        assertEquals(listOf(first), backend.recoveries)
        assertEquals(1, backend.starts)
        assertEquals(TunIdentity("tun"), controller.state.value.tun)
    }

    @Test fun `unavailable exit is rechecked after a random pause not every probe`() = runTest {
        val backend = FakeBackend()
        val policy = NetworkPolicy(folderPolicies = listOf(FolderPolicy("folder", autoSwap = true)))
        val asked = mutableListOf<Long>()
        val controller = ExpertRuntimeController(
            policy, inventory, RoutePlatform.WINDOWS, backend, { _, _ -> }, backgroundScope,
            clockMs = { testScheduler.currentTime }, initialDraft = policy, maintenanceIntervalMs = null,
            nextProbeIntervalMs = { 3_000 },
            nextRecheckMs = { cooldown ->
                asked += cooldown
                187_000
            },
        )
        controller.handle(ExpertIntent.Start)
        val target = PolicyExit(PolicyTarget.Folder("folder", routeScope = null))
        val first = (controller.requestExit(target, "one") as ExpertExitResolution.Ready).key
        repeat(2) { controller.onBackendEvent(ExpertBackendEvent.Health(first, ExpertProbeResult(null, "dead"))) }
        runCurrent()
        assertEquals(1, backend.recoveries.size)
        // Folder cooldown (30 s default) is the floor handed to the jitter.
        assertEquals(30_000L, asked.first())
        advanceTimeBy(186_000)
        controller.onBackendEvent(ExpertBackendEvent.Health(first, ExpertProbeResult(null, "dead")))
        runCurrent()
        assertEquals(1, backend.recoveries.size)
        advanceTimeBy(2_000)
        controller.onBackendEvent(ExpertBackendEvent.Health(first, ExpertProbeResult(null, "dead")))
        runCurrent()
        assertEquals(2, backend.recoveries.size)
    }

    @Test fun `default recheck pauses for unavailable exits are random within 45 s and 5 min`() {
        val draws = List(300) { RecheckJitter.nextMs(atLeastMs = 30_000) }
        assertTrue(draws.all { it in 45_000L..300_000L && it % 1_000 == 0L })
        assertTrue(draws.toSet().size > 100)
    }

    @Test fun `native health authority disables duplicate periodic Kotlin probes`() = runTest {
        val backend = FakeBackend().apply { actualCapabilities = PolicyControlCapabilities(true, true, true, true) }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(ExpertExitKey("a"), ExitPhase.READY)))
        advanceTimeBy(7_001)
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertTrue(backend.probeTimeouts.isEmpty())
        assertTrue(backend.recoveries.isEmpty())
    }

    @Test fun `shared health proof preserves factual native epoch timestamp instead of monotonic time`() = runTest {
        val backend = FakeBackend().apply { actualCapabilities = PolicyControlCapabilities(true, true, true, true) }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        val key = ExpertExitKey("a")
        val native = ExpertExitState(key, ExitPhase.READY, lastCheckMs = 1_700_000_000_000)
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(native))
        controller.onBackendEvent(ExpertBackendEvent.Health(key, ExpertProbeResult(15)))
        assertEquals(native.lastCheckMs, controller.state.value.exits.single().lastCheckMs)
        repeat(2) { controller.onBackendEvent(ExpertBackendEvent.Health(key, ExpertProbeResult(null))) }
        val refreshed = native.copy(lastCheckMs = 1_700_000_000_500)
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(refreshed))
        assertEquals(ExitPhase.DEGRADED, controller.state.value.exits.single().phase)
        assertEquals(refreshed.lastCheckMs, controller.state.value.exits.single().lastCheckMs)
    }

    @Test fun `repository workspace refresh preserves confirmed applied revision`() = runTest {
        val controller = controller(FakeBackend())
        controller.handle(ExpertIntent.Start)
        val updated = NetworkPolicy(revision = 3)
        controller.handle(ExpertIntent.WorkspaceChanged(updated, updated, inventory))
        assertEquals(3L, controller.state.value.saved.revision)
        assertEquals(0L, controller.state.value.appliedRevision)
        controller.handle(ExpertIntent.WorkspaceChanged(NetworkPolicy(revision = 1), NetworkPolicy(revision = 1), inventory))
        assertEquals(3L, controller.state.value.saved.revision)
    }

    @Test fun repeatedNativeSleepAndWakeAlwaysPerformPhysicalCommandsInOrder() = runTest {
        val backend = FakeBackend()
        val controller = controller(backend)
        val key = ExpertExitKey("a")
        controller.handle(ExpertIntent.Start)
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.SLEEPING)))
        repeat(4) {
            controller.handle(ExpertIntent.WakeExit(key))
            assertEquals(ExitPhase.READY, controller.state.value.exits.single().phase)
            controller.handle(ExpertIntent.SleepExit(key))
            assertEquals(ExitPhase.SLEEPING, controller.state.value.exits.single().phase)
        }
        assertEquals(4, backend.wakes.size)
        assertEquals(4, backend.sleeps.size)
        assertTrue(backend.exitOrder.zipWithNext().all { (first, next) -> first < next })
    }

    @Test fun nativeIdleShutdownResetsAPreviouslyReadyManualWake() = runTest {
        val backend = FakeBackend()
        val controller = controller(backend)
        val key = ExpertExitKey("a")
        controller.handle(ExpertIntent.Start)
        repeat(3) {
            controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.SLEEPING)))
            controller.handle(ExpertIntent.WakeExit(key))
            assertEquals(it + 1, backend.wakes.size)
            assertEquals(ExitPhase.READY, controller.state.value.exits.single().phase)
        }
    }

    @Test fun completingAnOlderSleepCannotPutANewerActiveStreamToSleep() = runTest {
        val key = ExpertExitKey("a")
        val backend = FakeBackend().apply { sleepGate = CompletableDeferred() }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.READY)))
        val first = async { controller.handle(ExpertIntent.SleepExit(key)) }
        runCurrent()
        assertEquals(1, backend.sleeps.size)
        val fresh = ExpertExitState(key, ExitPhase.READY, activeFlows = 1, latencyMs = 14)
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(fresh))
        backend.sleepGate!!.complete(Unit)
        first.await()
        assertEquals(fresh, controller.state.value.exits.single())
        controller.handle(ExpertIntent.SleepExit(key))
        assertEquals(1, backend.sleeps.size)
    }

    @Test fun aSleepCompletionFromThePreviousRulesCannotMarkTheNewProviderAsleep() = runTest {
        val backend = FakeBackend().apply { sleepGate = CompletableDeferred() }
        val controller = controller(backend)
        val key = ExpertExitKey("a")
        controller.handle(ExpertIntent.Start)
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.READY)))
        val old = async { controller.handle(ExpertIntent.SleepExit(key)) }
        runCurrent()
        assertEquals(1, backend.sleeps.size)
        val policy = NetworkPolicy(
            revision = 8,
            device = PolicyTree(
                PolicyScope.Device,
                defaultTarget = PolicyTarget.Profile("a", routeScope = null)
            )
        )
        controller.handle(ExpertIntent.WorkspaceChanged(policy, policy, inventory))
        controller.handle(ExpertIntent.ApplySaved)
        assertEquals(8L, controller.state.value.appliedRevision)
        val fresh = ExpertExitState(key, ExitPhase.READY, latencyMs = 33)
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(fresh))
        backend.sleepGate!!.complete(Unit)
        old.await()
        assertEquals(fresh, controller.state.value.exits.single())
    }

    @Test fun staleWakeAndSleepGesturesNeverTouchAnExitWithTheSameKeyInANewTunnel() = runTest {
        val backend = FakeBackend()
        val controller = controller(backend)
        val key = ExpertExitKey("a")
        controller.handle(ExpertIntent.Start)
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.READY)))
        val captured = controller.state.value.editorVersion
        controller.handle(ExpertIntent.Stop)
        backend.startAck = ExpertTunnelAck(TunIdentity("replacement"), 0)
        controller.handle(ExpertIntent.Start)
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.READY)))
        runCatching { controller.handle(ExpertIntent.SleepExit(key), captured) }
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.SLEEPING)))
        runCatching { controller.handle(ExpertIntent.WakeExit(key), captured) }
        assertTrue(backend.sleeps.isEmpty())
        assertTrue(backend.wakes.isEmpty())
    }

    @Test fun aCancelledSleepDoesNotLeaveAnUncontrollableDrainingExit() = runTest {
        val backend = FakeBackend().apply { sleepGate = CompletableDeferred() }
        val controller = controller(backend)
        val key = ExpertExitKey("a")
        controller.handle(ExpertIntent.Start)
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.READY)))
        val pending = async { controller.handle(ExpertIntent.SleepExit(key)) }
        runCurrent()
        assertEquals(ExitPhase.DRAINING, controller.state.value.exits.single().phase)
        pending.cancel()
        runCurrent()
        assertTrue(pending.isCancelled)
        assertFalse(controller.state.value.exits.single().phase == ExitPhase.DRAINING)
        assertEquals(ExpertSessionPhase.RUNNING, controller.state.value.phase)
    }

    @Test fun anInterruptedRecheckPreservesTheCurrentFolderChoiceForTheNextFlow() = runTest {
        val current = ExpertExitKey("b", folderId = "folder")
        val backup = ExpertExitKey("a", folderId = "folder")
        val target = PolicyExit(PolicyTarget.Folder("folder", routeScope = null))
        val policy = FolderPolicy("folder", FolderSelection.STABLE, autoSwap = true, freshnessMs = 1_000)
        val backend = FakeBackend()
        val runtime = controller(backend, initial = NetworkPolicy(folderPolicies = listOf(policy)))
        runtime.handle(ExpertIntent.Start)
        runtime.onBackendEvent(ExpertBackendEvent.Health(current, ExpertProbeResult(15)))
        assertEquals(current, (runtime.requestExit(target, "open") as ExpertExitResolution.Ready).key)
        advanceTimeBy(1_001)
        runtime.onBackendEvent(ExpertBackendEvent.Health(backup, ExpertProbeResult(10)))

        repeat(3) { pass ->
            val gate = CompletableDeferred<Unit>()
            backend.probeGates[current] = gate
            val pending = async { runtime.requestExit(target, "cancelled-$pass") }
            runCurrent()
            assertEquals(pass + 1, backend.probedExits.size)
            gate.cancel()
            assertTrue(pending.await() is ExpertExitResolution.Blocked)
        }
        backend.probeGates.clear()
        val confirmed = runtime.requestExit(target, "confirmed") as ExpertExitResolution.Ready
        assertEquals(current, confirmed.key)
        assertTrue(backend.recoveries.isEmpty())
        assertEquals(List(4) { current }, backend.probedExits)
    }

    @Test fun anInterruptedBackendWakeReleasesTheTicketForTheNextFlowOnTheSameNetwork() = runTest {
        val gate = CompletableDeferred<Unit>()
        val backend = FakeBackend().apply { wakeGate = gate }
        val controller = controller(backend, initial = coldPolicy())
        controller.handle(ExpertIntent.Start)
        val exit = PolicyExit(PolicyTarget.Profile("a", routeScope = null), "channel")
        val callers = List(3) { async { controller.requestExit(exit, "first-$it") } }
        runCurrent()
        assertEquals(1, backend.wakes.size)
        assertEquals(3, controller.state.value.exits.single().pendingFlows)
        gate.cancel()
        callers.forEach { assertTrue(it.await() is ExpertExitResolution.Blocked) }
        val stopped = controller.state.value.exits.single()
        assertEquals(0, stopped.pendingFlows)
        assertEquals(0, stopped.activeFlows)
        assertEquals(ExitPhase.FAILED, stopped.phase)

        backend.wakeGate = null
        assertTrue(controller.requestExit(exit, "next") is ExpertExitResolution.Ready)
        assertEquals(1, controller.state.value.exits.single().activeFlows)
        assertEquals(2, backend.wakes.size)
        assertEquals(1, backend.starts)
    }

    @Test fun aCancelledBackendReadingDoesNotInventALossOrBlockTheNextProbe() = runTest {
        val key = ExpertExitKey("a")
        val gate = CompletableDeferred<Unit>()
        val backend = FakeBackend().apply { probeGates[key] = gate }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.READY)))
        controller.onBackendEvent(ExpertBackendEvent.Health(key, ExpertProbeResult(12)))
        val lastCheck = controller.state.value.exits.single().lastCheckMs
        advanceTimeBy(20_001)
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertEquals(listOf(key), backend.probedExits)
        gate.cancel()
        runCurrent()
        val previous = controller.state.value.exits.single()
        assertEquals(ExitPhase.READY, previous.phase)
        assertEquals(12L, previous.latencyMs)
        assertEquals(lastCheck, previous.lastCheckMs)

        backend.probeGates.clear()
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertEquals(listOf(key), backend.probedExits)
        advanceTimeBy(20_001)
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertEquals(listOf(key, key), backend.probedExits)
        assertEquals(20L, controller.state.value.exits.single().latencyMs)
        assertTrue(backend.recoveries.isEmpty())
    }

    @Test fun `native exit status uses actual queue counts and cannot manufacture user flows`() = runTest {
        val controller = controller(FakeBackend())
        controller.handle(ExpertIntent.Start)
        val key = ExpertExitKey("a")
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.STARTING, pendingFlows = 3)))
        assertEquals(3, controller.state.value.exits.single().pendingFlows)
        assertEquals(0, controller.state.value.exits.single().activeFlows)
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

    private suspend fun ExpertRuntimeController.startWithLiveEvidence() {
        handle(ExpertIntent.Start)
        val owner = requireNotNull(state.value.tun)
        val exit = ExpertExitState(ExpertExitKey("a"), ExitPhase.READY, 20)
        onBackendEvent(ExpertBackendEvent.ExitStatus(exit, owner, 0))
        onBackendEvent(ExpertBackendEvent.FolderSelectionsSnapshot(mapOf("folder" to exit.key), owner))
        val row = ExpertConnectionObservation(
            "active", destination = "work.example", protocol = "tcp", decision = "В папку", active = true,
            policyRevision = 0, downloadedBytes = 820,
        )
        onBackendEvent(ExpertBackendEvent.Observation(row, owner))
        onBackendEvent(ExpertBackendEvent.Observation(row.copy(id = "done", active = false), owner))
        onBackendEvent(ExpertBackendEvent.NetworkStatus(owner, 0, "Ожидаем сеть", recovering = true))
        assertEquals(1, state.value.exits.size)
        assertEquals(1, state.value.actualFolderSelections.size)
        assertTrue(state.value.networkRecovering)
        assertEquals(true, state.value.connections.single { it.id == "active" }.active)
        assertTrue(state.value.runningSinceEpochMs != null)
    }

    private fun ExpertRuntimeController.assertLiveEvidenceWithdrawn() {
        val lost = state.value
        assertEquals(TunIdentity("tun"), lost.tun)
        assertNull(lost.appliedRevision)
        assertTrue(lost.exits.isEmpty())
        assertNull(lost.runningSinceEpochMs)
        assertTrue(lost.actualFolderSelections.isEmpty())
        assertFalse(lost.networkRecovering)
        assertNull(lost.networkReason)
        assertNull(lost.connections.single { it.id == "active" }.active)
        assertEquals(820L, lost.connections.single { it.id == "active" }.downloadedBytes)
        assertEquals(false, lost.connections.single { it.id == "done" }.active)
    }

    @Test fun noUnconfirmedApplyCanKeepAnOldFlowExitUptimeOrRecoveryLightOn() = runTest {
        val backends = listOf(
            FakeBackend().apply { applyProblem = ExpertStateUncertainException("lost ACK") },
            FakeBackend().apply { applyIdentity = TunIdentity("foreign") },
            FakeBackend().apply { applyRevision = 22 },
            FakeBackend().apply { applyGate = CompletableDeferred() }
        )
        for (backend in backends) {
            val runtime = controller(backend)
            runtime.startWithLiveEvidence()
            if (backend.applyGate != null) {
                val job = async { runtime.handle(ExpertIntent.ApplySaved) }
                runCurrent()
                assertTrue(runtime.state.value.applying)
                job.cancel()
                job.join()
            } else {
                runtime.handle(ExpertIntent.ApplySaved)
            }
            assertEquals(ExpertSessionPhase.FAILED, runtime.state.value.phase)
            runtime.assertLiveEvidenceWithdrawn()
            runtime.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(ExpertExitKey("a"), ExitPhase.READY)))
            runtime.assertLiveEvidenceWithdrawn()
            runtime.handle(ExpertIntent.Start)
            assertEquals(1, backend.starts)
            runtime.handle(ExpertIntent.Stop)
            assertEquals(TunIdentity("tun"), backend.stops.single())
        }
    }

    @Test fun aSlowOrFailedStopRetainsOwnershipAndHistoryWithoutShowingLiveExits() = runTest {
        val backend = FakeBackend().apply { stopGate = CompletableDeferred() }
        val runtime = controller(backend)
        runtime.startWithLiveEvidence()
        val stopping = async { runtime.handle(ExpertIntent.Stop) }
        runCurrent()
        assertEquals(ExpertSessionPhase.STOPPING, runtime.state.value.phase)
        runtime.assertLiveEvidenceWithdrawn()
        backend.stopFailure = "cannot confirm"
        backend.stopGate!!.complete(Unit)
        stopping.await()
        assertEquals(ExpertSessionPhase.FAILED, runtime.state.value.phase)
        runtime.assertLiveEvidenceWithdrawn()
        backend.stopFailure = null
        runtime.handle(ExpertIntent.Stop)
        assertNull(runtime.state.value.tun)
        assertEquals(2, runtime.state.value.connections.size)
    }

    @Test fun anAtomicRejectionKeepsThePreviousConfirmedReadings() = runTest {
        val runtime = controller(FakeBackend().apply { applyFailure = "rejected before commit" })
        runtime.startWithLiveEvidence()
        val previous = runtime.state.value
        runtime.handle(ExpertIntent.ApplySaved)
        val current = runtime.state.value
        assertEquals(ExpertSessionPhase.RUNNING, current.phase)
        assertEquals(previous.tun, current.tun)
        assertEquals(previous.appliedRevision, current.appliedRevision)
        assertEquals(previous.connections, current.connections)
        assertEquals(previous.exits, current.exits)
        assertEquals(previous.runningSinceEpochMs, current.runningSinceEpochMs)
        assertEquals(previous.actualFolderSelections, current.actualFolderSelections)
        assertEquals(previous.networkRecovering, current.networkRecovering)
    }

    @Test fun `uncertain apply cannot claim previous revision still active`() = runTest {
        val backend = FakeBackend().apply { applyProblem = ExpertStateUncertainException("commit response lost") }
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        controller.handle(ExpertIntent.ApplySaved)
        assertNull(controller.state.value.appliedRevision)
        assertEquals(ExpertSessionPhase.FAILED, controller.state.value.phase)
        assertEquals(TunIdentity("tun"), controller.state.value.tun)
    }

    @Test fun aCancelledWaitCannotCloseAReusedIdOnTheNextNetwork() = runTest {
        for (cancelCaller in listOf(false, true)) {
            val gate = CompletableDeferred<Unit>()
            val backend = FakeBackend().apply { wakeGate = gate }
            val controller = controller(backend, initial = coldPolicy())
            controller.handle(ExpertIntent.Start)
            val exit = PolicyExit(PolicyTarget.Profile("a", routeScope = null), "channel")
            val old = async { controller.requestExit(exit, "reused") }
            runCurrent()
            assertEquals(1, controller.state.value.exits.single().pendingFlows)
            if (cancelCaller) old.cancel()
            controller.handle(ExpertIntent.NetworkChanged)
            val next = async(start = CoroutineStart.UNDISPATCHED) { controller.requestExit(exit, "reused") }
            assertEquals(1, controller.state.value.exits.single().pendingFlows)
            runCurrent()
            if (cancelCaller) assertTrue(old.isCancelled) else assertTrue(old.await() is ExpertExitResolution.Blocked)
            assertEquals(1, controller.state.value.exits.single().pendingFlows)
            gate.complete(Unit)
            assertTrue(next.await() is ExpertExitResolution.Ready)
            assertEquals(1, controller.state.value.exits.single().activeFlows)
            controller.handle(ExpertIntent.Stop)
        }
    }

    @Test fun `external first flow cancellation removes abandoned queue entry`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val backend = FakeBackend().apply { wakeGate = gate }
        val controller = controller(backend, initial = coldPolicy())
        controller.handle(ExpertIntent.Start)
        val request = async { controller.requestExit(PolicyExit(PolicyTarget.Profile("a", routeScope = null), "channel"), "flow") }
        runCurrent()
        request.cancel()
        runCurrent()
        assertEquals(0, controller.state.value.exits.single().pendingFlows)
        gate.complete(Unit)
        runCurrent()
        assertEquals(0, controller.state.value.exits.single().activeFlows)
    }

    @Test fun `healthy preferred candidate does not wait for hanging neighbor`() = runTest {
        val backend = FakeBackend().apply {
            probeGates[ExpertExitKey("b")] = CompletableDeferred()
            probeResults[ExpertExitKey("a")] = ExpertProbeResult(20)
        }
        val policy = NetworkPolicy(folderPolicies = listOf(FolderPolicy("folder", autoSwap = true)))
        val controller = controller(backend, initial = policy)
        controller.handle(ExpertIntent.Start)
        val request = async { controller.requestExit(PolicyExit(PolicyTarget.Folder("folder", routeScope = null)), "flow") }
        runCurrent()
        assertTrue(request.isCompleted)
        assertEquals("a", (request.await() as ExpertExitResolution.Ready).key.profileId)
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test fun `single failed check does not prematurely swap healthy current folder exit`() = runTest {
        val policy = NetworkPolicy(folderPolicies = listOf(FolderPolicy("folder", autoSwap = true)))
        val controller = controller(FakeBackend(), initial = policy)
        controller.handle(ExpertIntent.Start)
        val target = PolicyExit(PolicyTarget.Folder("folder", routeScope = null))
        assertEquals("a", (controller.requestExit(target, "one") as ExpertExitResolution.Ready).key.profileId)
        controller.onBackendEvent(ExpertBackendEvent.Health(ExpertExitKey("a", folderId = "folder"), ExpertProbeResult(null)))
        assertEquals("a", (controller.requestExit(target, "two") as ExpertExitResolution.Ready).key.profileId)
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

    @Test fun `failed retirement is historical deduplicated and cannot mark a new same exit unhealthy`() = runTest {
        val controller = controller(FakeBackend())
        controller.handle(ExpertIntent.Start)
        controller.handle(
            ExpertIntent.Edit(
                NetworkPolicy(
                    device = PolicyTree(
                        PolicyScope.Device,
                        defaultTarget = PolicyTarget.Block
                    )
                )
            )
        )
        controller.handle(ExpertIntent.SaveDraft)
        controller.handle(ExpertIntent.ApplySaved)
        val ready = ExpertExitState(ExpertExitKey("a"), ExitPhase.READY, 20)
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ready, TunIdentity("tun"), 1))
        val failures = listOf(ExpertRetiredCleanupFailure(0, "exit_stop_failed", listOf("old-physical-a")))
        val event = ExpertBackendEvent.RetiredCleanupSnapshot(failures, TunIdentity("tun"), 1)
        repeat(3) { controller.onBackendEvent(event) }
        controller.onBackendEvent(event.copy(identity = TunIdentity("old"), failures = emptyList()))
        controller.onBackendEvent(event.copy(revision = 0, failures = emptyList()))
        assertEquals(failures, controller.state.value.retiredCleanupFailures)
        assertEquals(1, controller.state.value.reasons.count { it.level == ExpertReasonLevel.ERROR })
        assertEquals(ready, controller.state.value.exits.single())
        assertEquals(ExpertSessionPhase.RUNNING, controller.state.value.phase)
        assertEquals(1L, controller.state.value.appliedRevision)
        controller.onBackendEvent(event.copy(failures = emptyList()))
        assertTrue(controller.state.value.retiredCleanupFailures.isEmpty())
        controller.onBackendEvent(event)
        assertEquals(2, controller.state.value.reasons.count { it.level == ExpertReasonLevel.ERROR })
    }

    @Test fun `late probe cannot resurrect a factual sleeping exit`() = runTest {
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
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.SLEEPING)))
        runCurrent()
        assertEquals(ExitPhase.SLEEPING, controller.state.value.exits.single().phase)
        assertNull(controller.state.value.exits.single().lastCheckMs)
        assertNull(controller.state.value.exits.single().latencyMs)
    }

    @Test fun `actual folder selection snapshots preserve context and clear obsolete choices`() = runTest {
        val lines = mutableListOf<String>()
        val controller = controller(FakeBackend(), lines = lines)
        controller.handle(ExpertIntent.Start)
        val key = ExpertExitKey("b", "inner", listOf("outer", "inner"), "folder")
        controller.onBackendEvent(ExpertBackendEvent.FolderSelectionsSnapshot(mapOf("native-folder-tag" to key), TunIdentity("tun")))
        assertEquals(mapOf("native-folder-tag" to key), controller.state.value.actualFolderSelections)
        controller.onBackendEvent(ExpertBackendEvent.FolderSelectionsSnapshot(emptyMap(), TunIdentity("old")))
        assertEquals(1, controller.state.value.actualFolderSelections.size)
        controller.onBackendEvent(ExpertBackendEvent.FolderSelectionsSnapshot(emptyMap(), TunIdentity("tun")))
        assertTrue(controller.state.value.actualFolderSelections.isEmpty())
        assertTrue(lines.none { it.contains("folder_select") })
    }

    @Test fun `acknowledged folder selection and HTTPS sample belong to a physical context and a single revision`() = runTest {
        val backend = FakeBackend().apply { actualCapabilities = actualCapabilities.copy(nativeHealthRecovery = true) }
        val tunnel = TunIdentity("tun")
        val initial = NetworkPolicy(
            device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Channel("channel")),
            channels = listOf(PolicyChannel("channel", "one", PolicyScope.Device, PolicyTarget.Folder("folder", routeScope = null))),
        )
        val controller = controller(backend, initial)
        controller.handle(ExpertIntent.Start)
        assertEquals(controller.state.value.errors.toString(), ExpertSessionPhase.RUNNING, controller.state.value.phase)
        val current = ExpertExitState(ExpertExitKey("b", "channel", folderId = "folder"), ExitPhase.READY, latencyMs = 57)
        val sibling = ExpertExitState(ExpertExitKey("a", "channel", folderId = "folder"), ExitPhase.FAILED)
        val outside = ExpertExitState(ExpertExitKey("a", folderId = "folder"), ExitPhase.READY, latencyMs = 9)
        val all = listOf(current, sibling, outside)
        controller.onBackendEvent(ExpertBackendEvent.ExitsSnapshot(all, tunnel, 0))
        assertNull(controller.state.value.evidence.defaultExit)
        assertEquals(ExpertTunnelHealth.ERROR, controller.state.value.tunnelHealth)
        val choices = mapOf("native-tag-17" to current.key, "native-tag-45" to outside.key)
        controller.onBackendEvent(ExpertBackendEvent.ExitsSnapshot(all, tunnel, 0, selections = choices))
        val running = controller.state.value
        assertEquals(current, running.evidence.defaultExit)
        assertEquals(outside.key, running.evidence.member("folder"))
        assertEquals(current.key, running.evidence.member("folder", "channel"))
        assertEquals(1, running.evidence.coveredFailures)
        assertEquals(ExpertTunnelHealth.HEALTHY, running.tunnelHealth)
        assertEquals(
            ExpertTunnelHealth.ERROR,
            running.copy(exits = listOf(current.copy(latencyMs = null), sibling, outside)).tunnelHealth
        )
        assertEquals(
            ExpertTunnelHealth.ERROR,
            running.copy(exits = all + sibling.copy(key = ExpertExitKey("a"))).tunnelHealth
        )
        val ambiguous = running.copy(actualFolderSelections = choices + ("another" to sibling.key))
        assertNull(ambiguous.evidence.defaultKey)
        assertEquals(ExpertTunnelHealth.ERROR, ambiguous.tunnelHealth)
        controller.handle(ExpertIntent.Edit(initial.copy(device = initial.device.copy(defaultTarget = PolicyTarget.Block))))
        controller.handle(ExpertIntent.SaveDraft)
        backend.applyFailure = "unavailable"
        controller.handle(ExpertIntent.ApplySaved)
        assertEquals(current, controller.state.value.evidence.defaultExit)
        assertEquals(0L, controller.state.value.appliedProgram?.revision)
        backend.applyFailure = null
        controller.handle(ExpertIntent.ApplySaved)
        val changed = controller.state.value
        assertEquals(1L, changed.appliedProgram?.revision)
        assertEquals(PolicyTarget.Block, changed.evidence.defaultPath?.target)
        assertNull(changed.evidence.defaultKey)
        assertTrue(changed.actualFolderSelections.isEmpty())
        assertTrue(changed.exits.isEmpty())
        controller.onBackendEvent(ExpertBackendEvent.FolderSelectionsSnapshot(choices, tunnel, 0))
        assertTrue(controller.state.value.actualFolderSelections.isEmpty())
        controller.handle(ExpertIntent.Stop)
        assertNull(controller.state.value.appliedProgram)
    }

    @Test fun `new protection cancels an earlier first flow without inheriting direct fallback`() = runTest {
        val backend = FakeBackend().apply { wakeGate = CompletableDeferred() }
        val target = PolicyTarget.Profile("a", fallback = UnavailableFallback.DIRECT)
        val initial = NetworkPolicy(device = PolicyTree(PolicyScope.Device, defaultTarget = target))
        val controller = controller(backend, initial)
        controller.handle(ExpertIntent.Start)
        val pending = async { controller.requestExit(PolicyExit(target), "pending", protected = false) }
        runCurrent()
        assertFalse(pending.isCompleted)
        controller.handle(ExpertIntent.Edit(initial.copy(device = initial.device.copy(defaultTarget = PolicyTarget.Block))))
        controller.handle(ExpertIntent.SaveDraft)
        controller.handle(ExpertIntent.ApplySaved)
        backend.wakeGate?.complete(Unit)
        assertTrue(pending.await() is ExpertExitResolution.Blocked)
        assertEquals(PolicyTarget.Block, controller.state.value.evidence.defaultPath?.target)
        assertTrue(controller.state.value.exits.none { it.pendingFlows > 0 })
    }

    @Test fun `snapshot from previous revision cannot overwrite new exits with the same tunnel identity`() = runTest {
        val controller = controller(FakeBackend())
        controller.handle(ExpertIntent.Start)
        controller.handle(ExpertIntent.Edit(NetworkPolicy(device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Block))))
        controller.handle(ExpertIntent.SaveDraft)
        controller.handle(ExpertIntent.ApplySaved)
        assertEquals(1L, controller.state.value.appliedRevision)
        val current = ExpertExitState(ExpertExitKey("b"), ExitPhase.READY, activeFlows = 2)
        controller.onBackendEvent(ExpertBackendEvent.ExitsSnapshot(listOf(current), TunIdentity("tun"), revision = 1))
        controller.onBackendEvent(
            ExpertBackendEvent.ExitStatus(current.copy(activeFlows = 99), TunIdentity("tun"), revision = 0),
        )
        controller.onBackendEvent(ExpertBackendEvent.ExitsSnapshot(emptyList(), TunIdentity("tun"), revision = 0))
        controller.onBackendEvent(
            ExpertBackendEvent.FolderSelectionsSnapshot(mapOf("old" to ExpertExitKey("a")), TunIdentity("tun"), revision = 0),
        )
        assertEquals(listOf(current), controller.state.value.exits)
        assertTrue(controller.state.value.actualFolderSelections.isEmpty())
        val history = ExpertConnectionObservation(
            "old-flow", destination = "example.invalid", protocol = "tcp",
            decision = "Old rule", policyRevision = 0
        )
        controller.onBackendEvent(ExpertBackendEvent.Observation(history, TunIdentity("tun")))
        assertEquals(0L, controller.state.value.connections.single().policyRevision)
    }

    @Test fun `different logical paths into the same final channel share one physical exit`() = runTest {
        val backend = FakeBackend()
        val controller = controller(backend, initial = coldPolicy())
        controller.handle(ExpertIntent.Start)
        val profile = PolicyTarget.Profile("a", routeScope = null)
        val left = PolicyExit(profile, "channel", listOf("left", "channel"))
        val right = PolicyExit(profile, "channel", listOf("right", "channel"))
        val leftReady = controller.requestExit(left, "left-flow") as ExpertExitResolution.Ready
        val rightReady = controller.requestExit(right, "right-flow") as ExpertExitResolution.Ready
        assertEquals(leftReady.key, rightReady.key)
        assertEquals(1, backend.wakes.size)
        assertEquals(listOf("channel"), backend.wakes.single().channelPath)
        assertEquals(2, controller.state.value.exits.single().activeFlows)
        assertEquals(listOf("left", "channel"), left.channelPath)
        assertEquals(listOf("right", "channel"), right.channelPath)
    }

    @Test fun `successful native probe restores degraded exit display`() = runTest {
        val controller = controller(FakeBackend())
        val key = ExpertExitKey("a")
        controller.handle(ExpertIntent.Start)
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.DEGRADED)))
        controller.onBackendEvent(ExpertBackendEvent.Health(key, ExpertProbeResult(15)))
        assertEquals(ExitPhase.READY, controller.state.value.exits.single().phase)
    }

    @Test fun `resource ready poll cannot erase failed HTTPS health until successful probe`() = runTest {
        val controller = controller(FakeBackend())
        val key = ExpertExitKey("a")
        controller.handle(ExpertIntent.Start)
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.READY)))
        repeat(2) { controller.onBackendEvent(ExpertBackendEvent.Health(key, ExpertProbeResult(null, "No HTTPS reply"))) }
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.READY)))
        assertEquals(ExitPhase.DEGRADED, controller.state.value.exits.single().phase)
        assertEquals("No HTTPS reply", controller.state.value.exits.single().reason)
        controller.onBackendEvent(ExpertBackendEvent.Health(key, ExpertProbeResult(15)))
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.READY)))
        assertEquals(ExitPhase.READY, controller.state.value.exits.single().phase)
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

    @Test fun `saved policy cannot change running folder preference before apply acknowledgement`() = runTest {
        val original = NetworkPolicy(folderPolicies = listOf(FolderPolicy("folder", preferredProfileId = "a", autoSwap = true)))
        val backend = FakeBackend()
        val controller = controller(backend, initial = original)
        controller.handle(ExpertIntent.Start)
        val modified = original.copy(folderPolicies = listOf(FolderPolicy("folder", preferredProfileId = "b", autoSwap = true)))
        controller.handle(ExpertIntent.Edit(modified))
        controller.handle(ExpertIntent.SaveDraft)
        val target = PolicyExit(PolicyTarget.Folder("folder", routeScope = null))
        assertEquals("a", (controller.requestExit(target, "first") as ExpertExitResolution.Ready).key.profileId)
        assertEquals(original, controller.state.value.appliedPolicy)
        controller.handle(ExpertIntent.ApplySaved)
        assertEquals("b", (controller.requestExit(target, "second") as ExpertExitResolution.Ready).key.profileId)
        assertEquals(1L, controller.state.value.appliedPolicy?.revision)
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

    @Test fun `native active probe receives short real network timeout`() = runTest {
        val backend = FakeBackend()
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        val key = ExpertExitKey("a")
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.READY)))
        // Default checks are rare now (random 20–60 s): nothing at the old 3 s beat.
        advanceTimeBy(3_001)
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertTrue(backend.probeTimeouts.isEmpty())
        advanceTimeBy(57_000)
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertEquals(4_000L, backend.probeTimeouts.single())
    }

    @Test fun `health bounds change only after successful apply acknowledgement`() = runTest {
        val backend = FakeBackend()
        val initial = NetworkPolicy(health = PolicyHealthSettings(5_000, 5_000, 6_000, 3))
        val controller = controller(backend, initial = initial)
        controller.handle(ExpertIntent.Start)
        assertEquals(ExpertSessionPhase.RUNNING, controller.state.value.phase)
        val key = ExpertExitKey("a")
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.READY)))
        advanceTimeBy(4_999)
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertTrue(backend.probeTimeouts.isEmpty())
        advanceTimeBy(2)
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertEquals(listOf(6_000L), backend.probeTimeouts)
        val updated = initial.copy(health = PolicyHealthSettings(9_000, 9_000, 8_000, 1))
        controller.handle(ExpertIntent.Edit(updated))
        controller.handle(ExpertIntent.SaveDraft)
        advanceTimeBy(5_001)
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertEquals(listOf(6_000L, 6_000L), backend.probeTimeouts)
        controller.handle(ExpertIntent.ApplySaved)
        assertEquals(1L, controller.state.value.appliedRevision)
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertEquals(listOf(6_000L, 6_000L, 8_000L), backend.probeTimeouts)
        advanceTimeBy(8_999)
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertEquals(3, backend.probeTimeouts.size)
        advanceTimeBy(2)
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertEquals(listOf(6_000L, 6_000L, 8_000L, 8_000L), backend.probeTimeouts)
        controller.onBackendEvent(ExpertBackendEvent.Health(key, ExpertProbeResult(null, "failed current check")))
        assertEquals(ExitPhase.DEGRADED, controller.state.value.exits.single().phase)
    }

    @Test fun `failed apply retains previous health interval timeout and recovery threshold`() = runTest {
        val backend = FakeBackend().apply { applyFailure = "atomic reject" }
        val initial = NetworkPolicy(health = PolicyHealthSettings(5_000, 5_000, 6_000, 3))
        val controller = controller(backend, initial = initial)
        controller.handle(ExpertIntent.Start)
        val key = ExpertExitKey("a")
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.READY)))
        controller.handle(ExpertIntent.Edit(initial.copy(health = PolicyHealthSettings(1_000, 1_000, 1_000, 1))))
        controller.handle(ExpertIntent.SaveDraft)
        controller.handle(ExpertIntent.ApplySaved)
        assertEquals(0L, controller.state.value.appliedRevision)
        advanceTimeBy(1_001)
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertTrue(backend.probeTimeouts.isEmpty())
        advanceTimeBy(4_000)
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertEquals(listOf(6_000L), backend.probeTimeouts)
        repeat(2) { controller.onBackendEvent(ExpertBackendEvent.Health(key, ExpertProbeResult(null, "failed check"))) }
        assertEquals(ExitPhase.READY, controller.state.value.exits.single().phase)
        assertTrue(backend.recoveries.isEmpty())
    }

    @Test fun `explicit probe schedule override wins over portable policy health settings`() = runTest {
        val backend = FakeBackend()
        val initial = NetworkPolicy(health = PolicyHealthSettings(9_000, 9_000, 8_000, 3))
        val scheduleOverride = ExpertProbeSchedule(1_000, 1_000, 2_000, failedChecksBeforeRecovery = 1)
        val controller = controller(backend, initial = initial, probeSchedule = scheduleOverride)
        controller.handle(ExpertIntent.Start)
        val key = ExpertExitKey("a")
        controller.onBackendEvent(ExpertBackendEvent.ExitStatus(ExpertExitState(key, ExitPhase.READY)))
        advanceTimeBy(1_001)
        controller.handle(ExpertIntent.Tick)
        runCurrent()
        assertEquals(listOf(2_000L), backend.probeTimeouts)
        controller.onBackendEvent(ExpertBackendEvent.Health(key, ExpertProbeResult(null, "failed check")))
        assertEquals(ExitPhase.DEGRADED, controller.state.value.exits.single().phase)
    }

    @Test fun `actual native snapshot removes retired exits instead of resurrecting local state`() = runTest {
        val backend = FakeBackend()
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        controller.handle(ExpertIntent.WakeExit(ExpertExitKey("a")))
        controller.onBackendEvent(ExpertBackendEvent.ExitsSnapshot(listOf(ExpertExitState(ExpertExitKey("a"), ExitPhase.READY))))
        controller.onBackendEvent(ExpertBackendEvent.ExitsSnapshot(emptyList()))
        assertTrue(controller.state.value.exits.isEmpty())
    }

    @Test fun `profile policy configures first flow deadline without requiring a named channel`() = runTest {
        val backend = FakeBackend().apply { wakeGate = CompletableDeferred() }
        val policy = NetworkPolicy(profilePolicies = listOf(ProfileExitPolicy("a", ExitLifecyclePolicy(true, firstFlowTimeoutMs = 1_000))))
        val controller = controller(backend, initial = policy)
        controller.handle(ExpertIntent.Start)
        val request = async { controller.requestExit(PolicyExit(PolicyTarget.Profile("a", routeScope = null)), "flow") }
        runCurrent()
        advanceTimeBy(1_001)
        runCurrent()
        assertTrue(request.await() is ExpertExitResolution.Blocked)
    }

    @Test fun anUnconfiguredFolderDoesNotBorrowTheStandaloneProfilesColdStartOrDeadlines() = runTest {
        val own = ExitLifecyclePolicy(coldStart = true, idleTimeoutMs = 60_000, firstFlowTimeoutMs = 5_000)
        val backend = FakeBackend()
        val policy = NetworkPolicy(profilePolicies = listOf(ProfileExitPolicy("a", own)))
        val runtime = controller(backend, initial = policy)
        runtime.handle(ExpertIntent.Start)
        val folder = runtime.requestExit(PolicyExit(PolicyTarget.Folder("folder", routeScope = null)), "via-folder")
        val profile = runtime.requestExit(PolicyExit(PolicyTarget.Profile("a")), "via-profile")
        assertEquals(ExpertExitKey("a", folderId = "folder"), (folder as ExpertExitResolution.Ready).key)
        assertEquals(ExpertExitKey("a"), (profile as ExpertExitResolution.Ready).key)
        assertEquals(own, backend.wakePolicies[profile.key])
        assertEquals(FolderPolicy("folder").lifecycle, backend.wakePolicies[folder.key])
    }

    @Test fun `same profile inside a folder and standalone use independent physical contexts`() = runTest {
        val backend = FakeBackend()
        val controller = controller(backend, initial = NetworkPolicy(folderPolicies = listOf(FolderPolicy("folder"))))
        controller.handle(ExpertIntent.Start)
        val folder = controller.requestExit(PolicyExit(PolicyTarget.Folder("folder", routeScope = null)), "folder-flow")
        val standalone = controller.requestExit(PolicyExit(PolicyTarget.Profile("a", routeScope = null)), "direct-profile-flow")
        assertEquals("folder", (folder as ExpertExitResolution.Ready).key.folderId)
        assertNull((standalone as ExpertExitResolution.Ready).key.folderId)
        assertTrue(backend.wakes.contains(ExpertExitKey("a", folderId = "folder")))
        assertTrue(backend.wakes.contains(ExpertExitKey("a")))
    }

    @Test fun `one poll retains draining versions rejects late data and never revives cleared flows`() = runTest {
        val controller = controller(FakeBackend())
        controller.handle(ExpertIntent.Start)
        val tun = TunIdentity("tun")
        val active = ExpertConnectionObservation(
            "old", destination = "work.example", protocol = "tcp",
            decision = "В папку", active = true, startedAtMs = 10, lastUpdateAtMs = 50, policyRevision = 0
        )
        val ended = active.copy(id = "done", active = false, downloadedBytes = 17)
        fun read(vararg rows: ExpertConnectionObservation, revision: Long = 0L) =
            ExpertBackendEvent.ObservationHistory(
                0, limit = 3, identity = tun, visibleFlowIds = rows.map { it.id }.toSet(),
                connections = rows.toList(), revision = revision
            )
        controller.onBackendEvent(read(active, ended))
        assertEquals(2, controller.state.value.connections.size)
        controller.onBackendEvent(read(active.copy(active = false), revision = 1))
        assertEquals(true, controller.state.value.connections.first { it.id == "old" }.active)
        controller.onBackendEvent(read(active.copy(lastUpdateAtMs = 20, downloadedBytes = 100), ended.copy(active = true)))
        assertEquals(0L, controller.state.value.connections.first { it.id == "old" }.downloadedBytes)
        assertEquals(false, controller.state.value.connections.first { it.id == "done" }.active)
        controller.handle(ExpertIntent.ClearConnectionHistory)
        controller.onBackendEvent(read(active, ended, ended.copy(id = "a"), ended.copy(id = "b")))
        assertEquals(setOf("old", "a", "b"), controller.state.value.connections.map { it.id }.toSet())
        controller.onBackendEvent(read(active, ended, ended.copy(id = "a"), ended.copy(id = "c")))
        val retained = controller.state.value
        assertEquals(3, retained.connections.size)
        assertEquals(true, retained.connections.first { it.id == "old" }.active)
        assertEquals(1L, retained.connectionDroppedCount)
        controller.onBackendEvent(read(active, active))
        assertNull(controller.state.value.connections.first { it.id == "old" }.active)
    }

    @Test fun `batch of five hundred matching ids is stable when the next snapshot reverses row order`() = runTest {
        val controller = controller(FakeBackend())
        controller.handle(ExpertIntent.Start)
        val rows = (1..500).map { index ->
            ExpertConnectionObservation(
                "$index", destination = "row$index.example", protocol = "tcp",
                decision = "Напрямую", active = index % 20 == 0, uploadedBytes = index.toLong(), policyRevision = 0
            )
        }
        val poll = ExpertBackendEvent.ObservationHistory(
            0, identity = TunIdentity("tun"),
            visibleFlowIds = rows.map { it.id }.toSet(), connections = rows, revision = 0
        )
        controller.onBackendEvent(poll)
        controller.onBackendEvent(
            poll.copy(
                connections = rows.asReversed().map {
                    if (it.active == true) it.copy(downloadedBytes = 100) else it
                }
            )
        )
        val snapshot = controller.state.value
        assertEquals(500, snapshot.connections.size)
        assertEquals(2_500L, snapshot.connections.sumOf { it.downloadedBytes })
        assertEquals(125_250L, snapshot.connections.sumOf { it.uploadedBytes })
        assertFalse(snapshot.connectionHistoryTruncated)
    }

    @Test fun `connection history cap preserves quiet active connections before completed records`() = runTest {
        val controller = controller(FakeBackend())
        controller.handle(ExpertIntent.Start)
        val active = ExpertConnectionObservation(
            "active", destination = "example.invalid", protocol = "tcp", decision = "Direct", active = true,
        )
        controller.onBackendEvent(ExpertBackendEvent.Observation(active, TunIdentity("tun")))
        repeat(500) { index ->
            controller.onBackendEvent(
                ExpertBackendEvent.Observation(active.copy(id = "closed-$index", active = false), TunIdentity("tun")),
            )
        }
        assertEquals(500, controller.state.value.connections.size)
        assertTrue(controller.state.value.connections.any { it.id == "active" && it.active == true })
        assertTrue(controller.state.value.connectionHistoryTruncated)
        assertEquals(1L, controller.state.value.connectionDroppedCount)
    }

    @Test fun `native eviction makes missing live connection activity unknown without inventing closure`() = runTest {
        val controller = controller(FakeBackend())
        controller.handle(ExpertIntent.Start)
        val flow = ExpertConnectionObservation(
            "flow", destination = "example.invalid", protocol = "tcp", decision = "Direct", active = true,
        )
        controller.onBackendEvent(ExpertBackendEvent.Observation(flow, TunIdentity("tun")))
        controller.onBackendEvent(ExpertBackendEvent.ObservationHistory(1, identity = TunIdentity("old"), visibleFlowIds = emptySet()))
        assertTrue(controller.state.value.connections.single().active == true)
        controller.onBackendEvent(ExpertBackendEvent.ObservationHistory(1, identity = TunIdentity("tun"), visibleFlowIds = emptySet()))
        assertNull(controller.state.value.connections.single().active)
        assertNull(controller.state.value.connections.single().closedAtMs)
        assertTrue(controller.state.value.connectionHistoryTruncated)
    }

    @Test fun `connection ids are scoped to native session and stale events cannot overwrite new rows`() = runTest {
        val backend = FakeBackend()
        val controller = controller(backend)
        controller.handle(ExpertIntent.Start)
        val flow = ExpertConnectionObservation(
            "1", destination = "old.invalid", protocol = "tcp", decision = "Direct", active = true,
        )
        controller.onBackendEvent(ExpertBackendEvent.Observation(flow, TunIdentity("tun")))
        controller.onBackendEvent(ExpertBackendEvent.ObservationHistory(10, identity = TunIdentity("tun")))
        assertTrue(controller.state.value.connectionHistoryTruncated)
        controller.handle(ExpertIntent.Stop)
        assertNull(controller.state.value.connections.single().active)
        backend.startAck = ExpertTunnelAck(TunIdentity("new"), 0)
        controller.handle(ExpertIntent.Start)
        assertTrue(controller.state.value.connections.isEmpty())
        assertEquals(0L, controller.state.value.connectionDroppedCount)
        assertFalse(controller.state.value.connectionHistoryTruncated)
        controller.onBackendEvent(ExpertBackendEvent.Observation(flow.copy(destination = "new.invalid"), TunIdentity("new")))
        controller.onBackendEvent(ExpertBackendEvent.Observation(flow.copy(destination = "late.invalid"), TunIdentity("tun")))
        assertEquals(1, controller.state.value.connections.size)
        assertEquals("new.invalid", controller.state.value.connections.first().destination)
        assertEquals(TunIdentity("new"), controller.state.value.connections.first().identity)
    }

    @Test fun `clearing closed history keeps live flows and prevents later poll from restoring cleared rows`() = runTest {
        val controller = controller(FakeBackend())
        controller.handle(ExpertIntent.Start)
        val flow = ExpertConnectionObservation(
            "active", destination = "example.invalid", protocol = "tcp", decision = "Direct", active = true,
        )
        val closed = flow.copy(id = "closed", active = false)
        controller.onBackendEvent(ExpertBackendEvent.Observation(flow, TunIdentity("tun")))
        controller.onBackendEvent(ExpertBackendEvent.Observation(closed, TunIdentity("tun")))
        controller.handle(ExpertIntent.ClearConnectionHistory)
        controller.onBackendEvent(
            ExpertBackendEvent.ObservationHistory(0, identity = TunIdentity("tun"), visibleFlowIds = setOf("active", "closed")),
        )
        controller.onBackendEvent(ExpertBackendEvent.Observation(closed, TunIdentity("tun")))
        assertEquals(listOf("active"), controller.state.value.connections.map { it.id })
    }

    @Test fun clearNeedsProofBeforeForgettingAndLaterPollCannotReviveACompletedId() = runTest {
        val backend = FakeBackend()
        val runtime = controller(backend)
        runtime.handle(ExpertIntent.Start)
        val tun = requireNotNull(runtime.state.value.tun)
        val done = ExpertConnectionObservation(
            "7", destination = "example.invalid", protocol = "tcp",
            decision = "Direct", active = false, inspection = FlowInspection(payloadAvailable = true)
        )
        val active = done.copy(id = "8", active = true)
        fun read(vararg rows: ExpertConnectionObservation) = ExpertBackendEvent.ObservationHistory(
            0, identity = tun, visibleFlowIds = rows.mapTo(hashSetOf()) { it.id }, connections = rows.toList(), revision = 0
        )
        runtime.onBackendEvent(read(done, active))
        val visible = runtime.state.value.editorVersion
        backend.clearAction = { owner, revision, ids ->
            assertEquals(tun, owner)
            assertEquals(0L, revision)
            assertEquals(setOf("7"), ids)
            error("private message")
        }
        runtime.handle(ExpertIntent.ClearConnectionHistory, visible)
        val issue = requireNotNull(runtime.state.value.historyClearIssue)
        assertFalse("private" in issue)
        assertEquals(2, runtime.state.value.connections.size)
        assertEquals(ExpertSessionPhase.RUNNING, runtime.state.value.phase)
        val gate = CompletableDeferred<Unit>()
        var attempts = 0
        backend.clearAction = { _, _, ids ->
            attempts++
            assertEquals(setOf("7"), ids)
            gate.await()
        }
        val clearing = async { runtime.handle(ExpertIntent.ClearConnectionHistory, visible) }
        runCurrent()
        assertTrue(runtime.state.value.historyClearing)
        runtime.handle(ExpertIntent.ClearConnectionHistory, visible)
        val finishedLater = active.copy(active = false)
        val another = done.copy(id = "9")
        runtime.onBackendEvent(read(done, finishedLater, another))
        assertEquals(3, runtime.state.value.connections.size)
        gate.complete(Unit)
        clearing.await()
        assertEquals(1, attempts)
        assertNull(runtime.state.value.historyClearIssue)
        assertFalse(runtime.state.value.historyClearing)
        assertEquals(setOf("8", "9"), runtime.state.value.connections.map { it.id }.toSet())
        runtime.onBackendEvent(read())
        runtime.onBackendEvent(read(done, finishedLater))
        assertEquals(setOf("8", "9"), runtime.state.value.connections.map { it.id }.toSet())
        assertFalse(runtime.state.value.connectionHistoryTruncated)
    }

    @Test fun lateOrCancelledClearNeverErasesTheSameIdInANewSession() = runTest {
        val backend = FakeBackend()
        val runtime = controller(backend)
        runtime.handle(ExpertIntent.Start)
        val done = ExpertConnectionObservation(
            "3", destination = "example.invalid", protocol = "tcp",
            decision = "Direct", active = false
        )
        runtime.onBackendEvent(ExpertBackendEvent.Observation(done, runtime.state.value.tun))
        val original = runtime.state.value.editorVersion
        val gate = CompletableDeferred<Unit>()
        backend.clearAction = { _, _, _ -> gate.await() }
        val cancelled = async { runtime.handle(ExpertIntent.ClearConnectionHistory, original) }
        runCurrent()
        cancelled.cancel()
        cancelled.join()
        assertFalse(runtime.state.value.historyClearing)
        assertEquals("3", runtime.state.value.connections.single().id)
        val slow = async { runtime.handle(ExpertIntent.ClearConnectionHistory, original) }
        runCurrent()
        assertTrue(runtime.state.value.historyClearing)
        runtime.handle(ExpertIntent.Stop)
        val oldStopped = runtime.state.value.editorVersion
        backend.startAck = ExpertTunnelAck(TunIdentity("other"), 0)
        runtime.handle(ExpertIntent.Start)
        runtime.onBackendEvent(ExpertBackendEvent.Observation(done, runtime.state.value.tun))
        gate.complete(Unit)
        slow.await()
        assertEquals("3", runtime.state.value.connections.single().id)
        assertTrue(runCatching { runtime.handle(ExpertIntent.ClearConnectionHistory, original) }.isFailure)
        runtime.handle(ExpertIntent.Stop)
        assertTrue(runCatching { runtime.handle(ExpertIntent.ClearConnectionHistory, oldStopped) }.isFailure)
        assertEquals("3", runtime.state.value.connections.single().id)
        backend.clearAction = { _, _, _ -> throw AssertionError("A stopped session requires no native call") }
        runtime.handle(ExpertIntent.ClearConnectionHistory, runtime.state.value.editorVersion)
        assertTrue(runtime.state.value.connections.isEmpty())
    }

    private fun TestScope.controller(
        backend: FakeBackend,
        initial: NetworkPolicy = NetworkPolicy(),
        persist: ExpertPolicyPersistence = ExpertPolicyPersistence { _, _ -> },
        probeSchedule: ExpertProbeSchedule? = null,
        lines: MutableList<String> = mutableListOf(),
        wallClock: () -> Long = System::currentTimeMillis,
    ): ExpertRuntimeController = ExpertRuntimeController(
        initial, inventory, RoutePlatform.WINDOWS, backend, persist, backgroundScope,
        clockMs = { testScheduler.currentTime }, initialDraft = initial, maintenanceIntervalMs = null,
        nextProbeIntervalMs = { 3_000 },
        probeSchedule = probeSchedule,
        onDiagnostic = lines::add,
        wallClockMs = wallClock,
    )

    private fun coldPolicy(
        maxPending: Int = 10,
        firstFlowMs: Long = 30_000,
        startupMs: Long = 45_000,
        idleMs: Long = 900_000,
    ): NetworkPolicy = NetworkPolicy(
        device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Channel("channel")),
        channels = listOf(
            PolicyChannel(
                "channel", "Channel", PolicyScope.Device, PolicyTarget.Profile("a", routeScope = null),
                ExitLifecyclePolicy(true, idleMs, firstFlowMs, startupMs, maxPending),
            ),
        ),
    )

    private class FakeBackend : ExpertRuntimeBackend {
        var clearAction: suspend (TunIdentity, Long, Set<String>) -> Unit = { _, _, _ -> }
        override suspend fun clearClosed(expected: TunIdentity, revision: Long, ids: Set<String>) =
            clearAction(expected, revision, ids)

        var actualCapabilities = PolicyControlCapabilities(true, true, true)
        override val capabilities: PolicyControlCapabilities get() = actualCapabilities
        var negotiatedCapabilities: PolicyControlCapabilities? = null
        var negotiateGate: CompletableDeferred<Unit>? = null
        var startAck = ExpertTunnelAck(TunIdentity("tun"), 0)
        var applyIdentity = TunIdentity("tun")
        var applyRevision: Long? = null
        var applyGate: CompletableDeferred<Unit>? = null
        var startGate: CompletableDeferred<Unit>? = null
        var wakeGate: CompletableDeferred<Unit>? = null
        var sleepGate: CompletableDeferred<Unit>? = null
        val exitOrder = mutableListOf<Long>()
        var applyFailure: String? = null
        var applyProblem: Exception? = null
        var starts = 0
        var stopFailure: String? = null
        var stopGate: CompletableDeferred<Unit>? = null
        val stops = mutableListOf<TunIdentity?>()
        val wakes = mutableListOf<ExpertExitKey>()
        val wakePolicies = mutableMapOf<ExpertExitKey, ExitLifecyclePolicy>()
        val recoveries = mutableListOf<ExpertExitKey>()
        val sleeps = mutableListOf<ExpertExitKey>()
        val probeResults = mutableMapOf<ExpertExitKey, ExpertProbeResult>()
        val probeGates = mutableMapOf<ExpertExitKey, CompletableDeferred<Unit>>()
        val probeTimeouts = mutableListOf<Long>()
        val probedExits = mutableListOf<ExpertExitKey>()
        var cancelledProbeResult: ExpertProbeResult? = null

        override suspend fun negotiateCapabilities(): PolicyControlCapabilities {
            negotiateGate?.await()
            return negotiatedCapabilities ?: capabilities
        }

        override suspend fun start(program: PolicyProgram): ExpertTunnelAck {
            starts++
            startGate?.await()
            return startAck
        }

        override suspend fun apply(program: PolicyProgram, expected: TunIdentity): ExpertTunnelAck {
            applyGate?.await()
            applyFailure?.let { error(it) }
            applyProblem?.let { throw it }
            return ExpertTunnelAck(applyIdentity, applyRevision ?: program.revision)
        }

        override suspend fun stop(expected: TunIdentity?) {
            stops += expected
            stopGate?.await()
            stopFailure?.let { error(it) }
        }
        override suspend fun wakeExit(key: ExpertExitKey, command: ExpertExitCommand, lifecycle: ExitLifecyclePolicy) {
            exitOrder += command.order
            wakes += key
            wakePolicies[key] = lifecycle
            wakeGate?.await()
        }
        override suspend fun recoverExit(key: ExpertExitKey, command: ExpertExitCommand, lifecycle: ExitLifecyclePolicy) {
            recoveries += key
            wakeGate?.await()
        }
        override suspend fun sleepExit(key: ExpertExitKey, command: ExpertExitCommand) {
            exitOrder += command.order
            sleeps += key
            sleepGate?.await()
        }
        override suspend fun probeExit(key: ExpertExitKey, timeoutMs: Long, expected: ExpertTunnelAck): ExpertProbeResult {
            probeTimeouts += timeoutMs
            probedExits += key
            try {
                (probeGates[key] ?: probeGates[key.copy(folderId = null)])?.await()
            } catch (cancelled: CancellationException) {
                return cancelledProbeResult ?: throw cancelled
            }
            return probeResults[key] ?: probeResults[key.copy(folderId = null)] ?: ExpertProbeResult(20)
        }
    }
}
