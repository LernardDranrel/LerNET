package app.lernet.engine.policy

import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferProfile
import app.lernet.engine.policy.ExpertInventorySync.Result
import app.lernet.routing.policy.NetworkPolicy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ExpertInventorySyncTest : ExpertRuntimeFixture() {
    private val first = TransferProfile("one", "One", "test", emptyList(), "selected")
    private val library = TransferBundle(scope = "all", groups = emptyList(), profiles = listOf(first), rules = emptyList())
    private val expanded = library.copy(profiles = listOf(first, first.copy(id = "two")))
    private val old = NetworkPolicy(revision = 8)
    private val next = PolicyWorkspace(legacy = expanded, saved = old.copy(revision = 9))
    private val live = ExpertRuntimeState(
        saved = old, phase = ExpertSessionPhase.RUNNING, tun = TunIdentity("active"),
        appliedPolicy = old, appliedRevision = old.revision,
    )
    private val adopted = live.copy(saved = next.saved, draft = next.draft)
    private val addition = ExpertInventorySync.plan(live, library, expanded, true)

    @Test fun onlyAnAdditionOnTheAcknowledgedTunnelMayApply() {
        assertEquals(Result.APPLY_REQUESTED, addition.decision(adopted, next))
        assertEquals(Result.ADOPTED, addition.decision(adopted.copy(tun = TunIdentity("new")), next))
        assertEquals(Result.ADOPTED, addition.decision(adopted.copy(appliedRevision = 9), next))
        val modified = expanded.copy(profiles = expanded.profiles.map { it.copy(name = "changed") })
        val replacement = ExpertInventorySync.plan(live, library, modified, true)
        assertEquals(Result.ADOPTED, replacement.decision(adopted, next.copy(legacy = modified)))
    }

    @Test fun anImportOrPendingEditNeedsExplicitApplication() {
        val imported = ExpertInventorySync.plan(live, library, expanded, false)
        assertEquals(Result.ADOPTED, imported.decision(adopted, next))
        for (before in listOf(live.copy(draft = next.saved), live.copy(appliedRevision = 7), live.copy(applying = true))) {
            val update = ExpertInventorySync.plan(before, library, expanded, true)
            assertEquals(Result.ADOPTED, update.decision(adopted, next))
        }
        assertEquals(Result.ADOPTED, addition.decision(adopted.copy(draft = old), next.copy(draft = old)))
    }

    @Test fun aLiveAdditionReachesTheSameBackendExactlyOnce() = runTest {
        val backend = FakeBackend().apply { startAck = ExpertTunnelAck(TunIdentity("tun"), old.revision) }
        val controller = controller(backend, initial = old)
        controller.handle(ExpertIntent.Start)
        val change = ExpertInventorySync.plan(controller.state.value, library, expanded, true)
        assertEquals(Result.APPLY_REQUESTED, change.reconcile(controller, next))
        assertEquals(next.saved, controller.state.value.appliedPolicy)
        assertEquals(Result.ADOPTED, change.reconcile(controller, next))
        assertEquals(1, backend.starts)
        assertEquals(1, backend.applies)
        assertEquals(TunIdentity("tun"), controller.state.value.tun)
    }

    @Test fun delayedEditsAreRetriedOnlyAfterTheWorkspaceMatches() {
        assertEquals(Result.DEFERRED, addition.decision(live, next))
        assertEquals(Result.DEFERRED, addition.decision(adopted.copy(applying = true), next))
        assertEquals(Result.DEFERRED, addition.decision(adopted.copy(phase = ExpertSessionPhase.STOPPING), next))
    }
}
