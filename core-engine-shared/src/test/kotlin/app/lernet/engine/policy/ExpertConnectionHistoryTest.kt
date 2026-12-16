package app.lernet.engine.policy

import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExpertConnectionHistoryTest : ExpertRuntimeFixture() {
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
}
