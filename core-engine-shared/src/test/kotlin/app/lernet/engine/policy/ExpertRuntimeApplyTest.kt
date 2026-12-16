package app.lernet.engine.policy

import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyExit
import app.lernet.routing.policy.PolicyHealthSettings
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.UnavailableFallback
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
class ExpertRuntimeApplyTest : ExpertRuntimeFixture() {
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
}
