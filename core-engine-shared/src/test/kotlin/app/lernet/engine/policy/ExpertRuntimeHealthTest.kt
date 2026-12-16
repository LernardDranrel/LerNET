package app.lernet.engine.policy

import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyExit
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExpertRuntimeHealthTest : ExpertRuntimeFixture() {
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
            policy,
            inventory,
            RoutePlatform.WINDOWS,
            backend,
            { _, _ -> },
            backgroundScope,
            initialDraft = policy,
            timing = ExpertRuntimeTiming(
                clockMs = { testScheduler.currentTime },
                maintenanceIntervalMs = null,
                nextProbeIntervalMs = { 3_000 },
                nextRecheckMs = { cooldown ->
                    asked += cooldown
                    187_000
                },
            ),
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
}
