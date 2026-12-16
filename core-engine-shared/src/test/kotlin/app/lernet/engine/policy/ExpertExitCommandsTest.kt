package app.lernet.engine.policy

import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyExit
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.ProfileExitPolicy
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
class ExpertExitCommandsTest : ExpertRuntimeFixture() {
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
}
