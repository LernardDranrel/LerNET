package app.lernet.engine.policy

import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyInventory
import app.lernet.routing.policy.PolicyProgram
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
abstract class ExpertRuntimeFixture {
    protected val inventory = PolicyInventory(setOf("a", "b"), mapOf("folder" to listOf("a", "b")))

    protected fun TestScope.controller(
        backend: FakeBackend,
        initial: NetworkPolicy = NetworkPolicy(),
        persist: ExpertPolicyPersistence = ExpertPolicyPersistence { _, _ -> },
        probeSchedule: ExpertProbeSchedule? = null,
        lines: MutableList<String> = mutableListOf(),
        wallClock: () -> Long = System::currentTimeMillis,
    ): ExpertRuntimeController = ExpertRuntimeController(
        initial,
        inventory,
        RoutePlatform.WINDOWS,
        backend,
        persist,
        backgroundScope,
        initialDraft = initial,
        onDiagnostic = lines::add,
        timing = ExpertRuntimeTiming(
            clockMs = { testScheduler.currentTime },
            maintenanceIntervalMs = null,
            nextProbeIntervalMs = { 3_000 },
            probeSchedule = probeSchedule,
            wallClockMs = wallClock,
        ),
    )

    protected suspend fun ExpertRuntimeController.startWithLiveEvidence() {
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

    protected fun coldPolicy(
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

    protected class FakeBackend : ExpertRuntimeBackend {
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
        var applies = 0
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
            applies++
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
