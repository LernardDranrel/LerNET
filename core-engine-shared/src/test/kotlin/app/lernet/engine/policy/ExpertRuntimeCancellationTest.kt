package app.lernet.engine.policy

import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyExit
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExpertRuntimeCancellationTest : ExpertRuntimeFixture() {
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
}
