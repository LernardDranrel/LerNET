package app.lernet.engine.policy

import app.lernet.engine.text.UserText
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyDnsMode
import app.lernet.routing.policy.PolicyDnsSettings
import app.lernet.routing.policy.PolicyEditing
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
class ExpertWorkspaceCommandsTest : ExpertRuntimeFixture() {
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
}
