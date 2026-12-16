package app.lernet.engine.policy

import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.InactivePolicyProtection
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyHealthSettings
import app.lernet.routing.policy.PolicyInventory
import app.lernet.routing.policy.PolicyProgram
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** A physical exit has a stable profile identity and, optionally, an isolated channel identity. */
data class ExpertExitKey(
    val profileId: String,
    val channelId: String? = null,
    val channelPath: List<String> = listOfNotNull(channelId),
    val folderId: String? = null,
)

data class ExpertTunnelAck(val identity: TunIdentity, val revision: Long)

/** Order belongs to the controller, not an individual lifecycle machine. A
 * recreated machine starts at ticket 1 and must never replay an older command. */
data class ExpertExitCommand(val owner: ExpertTunnelAck, val order: Long) {
    fun checkCurrent(identity: TunIdentity?, revision: Long, previous: Long) {
        check(owner.identity == identity && owner.revision == revision && order > previous) {
            "Подключение или состояние выхода изменилось. Обновите список выходов."
        }
    }
}
data class ExpertRetiredCleanupFailure(
    val revision: Long,
    val reasonCode: String,
    val exitTags: List<String> = emptyList(),
)
data class ExpertProbeResult(val httpsLatencyMs: Long?, val reason: String? = null) {
    val healthy: Boolean get() = httpsLatencyMs?.let { it > 0 } == true
}

/** A failed response after a possible native commit is not evidence that the previous rules remain active. */
class ExpertStateUncertainException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

/** Platform adapters own credentials and native handles. Acknowledgements describe actual native state. */
interface ExpertRuntimeBackend {
    val capabilities: PolicyControlCapabilities

    /** Query a host before opening its ingress; a bundled file alone does not prove live capabilities. */
    suspend fun negotiateCapabilities(): PolicyControlCapabilities = capabilities
    val events: Flow<ExpertBackendEvent> get() = emptyFlow()

    suspend fun start(program: PolicyProgram): ExpertTunnelAck
    suspend fun apply(program: PolicyProgram, expected: TunIdentity): ExpertTunnelAck
    suspend fun stop(expected: TunIdentity?)

    /** In-memory backends need no extra purge. Platform backends must acknowledge the native copy. */
    suspend fun clearClosed(expected: TunIdentity, revision: Long, ids: Set<String>) = Unit
    suspend fun wakeExit(key: ExpertExitKey, command: ExpertExitCommand, lifecycle: ExitLifecyclePolicy)

    /** Recreate this exit's transport after failed end-to-end checks; an ordinary wake of READY is not recovery. */
    suspend fun recoverExit(
        key: ExpertExitKey,
        command: ExpertExitCommand,
        lifecycle: ExitLifecyclePolicy
    ): Unit = throw UnsupportedOperationException("Обработчик не поддерживает восстановление отдельного выхода.")
    suspend fun sleepExit(key: ExpertExitKey, command: ExpertExitCommand)

    /** The platform must pass this budget into the actual network call, including blocking JNI. */
    suspend fun probeExit(key: ExpertExitKey, timeoutMs: Long, expected: ExpertTunnelAck): ExpertProbeResult
}

sealed interface ExpertBackendEvent {
    val identity: TunIdentity? get() = null

    /** Snapshot events belong to the acknowledged revision. Per-flow observations can span a hot apply. */
    val revision: Long? get() = null
    data class UserTraffic(val key: ExpertExitKey, val flowId: String, override val identity: TunIdentity? = null) : ExpertBackendEvent
    data class FlowClosed(val key: ExpertExitKey, val flowId: String, override val identity: TunIdentity? = null) : ExpertBackendEvent
    data class Health(
        val key: ExpertExitKey,
        val result: ExpertProbeResult,
        override val identity: TunIdentity? = null
    ) : ExpertBackendEvent
    data class TunnelLost(override val identity: TunIdentity, val reason: String) : ExpertBackendEvent

    /** Native physical-network epoch, captured with the actual tunnel acknowledgement. */
    data class NetworkChanged(
        override val identity: TunIdentity,
        override val revision: Long,
        val epoch: Long,
    ) : ExpertBackendEvent

    /** Current network evidence; underlay loss does not revoke Start. */
    data class NetworkStatus(
        override val identity: TunIdentity,
        override val revision: Long,
        val reason: String?,
        val recovering: Boolean = false,
    ) : ExpertBackendEvent
    data class Observation(val connection: ExpertConnectionObservation, override val identity: TunIdentity? = null) : ExpertBackendEvent
    data class DirectNetworkSnapshot(
        val facts: ExpertDirectNetworkFacts,
        override val identity: TunIdentity,
        override val revision: Long,
    ) : ExpertBackendEvent

    /** Native history is bounded independently of the shared UI history. */
    data class ObservationHistory(
        val droppedCount: Long,
        val limit: Int = 500,
        override val identity: TunIdentity? = null,
        val visibleFlowIds: Set<String>? = null,
        /** All observations in one native read, including sockets still on an older policy. */
        val connections: List<ExpertConnectionObservation> = emptyList(),
        /** Revision of the read itself. Individual connections carry their admission revision. */
        override val revision: Long? = null,
    ) : ExpertBackendEvent

    /** Native queue counts are factual; polling a native cold exit does not manufacture a Kotlin flow. */
    data class ExitStatus(
        val state: ExpertExitState,
        override val identity: TunIdentity? = null,
        override val revision: Long? = null,
    ) : ExpertBackendEvent
    data class ExitsSnapshot(
        val exits: List<ExpertExitState>,
        override val identity: TunIdentity? = null,
        override val revision: Long? = null,
        /** Same poll and revision as the counters. Null preserves a legacy partial update. */
        val selections: Map<String, ExpertExitKey>? = null,
    ) : ExpertBackendEvent
    data class FolderSelectionsSnapshot(
        val selections: Map<String, ExpertExitKey>,
        override val identity: TunIdentity? = null,
        override val revision: Long? = null,
    ) : ExpertBackendEvent

    /** Failed retirement belongs to an older generation, independently of the current exit health. */
    data class RetiredCleanupSnapshot(
        val failures: List<ExpertRetiredCleanupFailure>,
        override val identity: TunIdentity,
        override val revision: Long,
    ) : ExpertBackendEvent
}

data class ExpertConnectionObservation(
    val id: String,
    val application: String? = null,
    val destination: String,
    val protocol: String,
    val nodeIds: List<String> = emptyList(),
    val exit: ExpertExitKey? = null,
    val decision: String,
    val uploadedBytes: Long = 0,
    val downloadedBytes: Long = 0,
    val active: Boolean? = null,
    val startedAtMs: Long? = null,
    val policyRevision: Long? = null,
    val sourceIp: String? = null,
    val sourcePort: Int? = null,
    val destinationIp: String? = null,
    val destinationPort: Int? = null,
    val domain: String? = null,
    val processName: String? = null,
    /** Transport and sniffed application protocol are separate facts. `protocol` retains its legacy transport meaning. */
    val network: String? = null,
    val sniffedProtocol: String? = null,
    val geoCountry: String? = null,
    val observedAtMs: Long? = null,
    val lastUpdateAtMs: Long? = null,
    val closedAtMs: Long? = null,
    val state: String? = null,
    val errorReason: String? = null,
    val errorStage: String? = null,
    val closeReason: String? = null,
    val packageNames: List<String> = emptyList(),
    val inspection: FlowInspection? = null,
    val identity: TunIdentity? = null,
    val physicalNetwork: ConnectionNetworkFacts? = null,
    val path: ExpertFlowPath? = null,
    val countersKnown: Boolean = true,
    val detailsLimited: Boolean = false,
)

enum class ExpertSessionPhase { STOPPED, STARTING, RUNNING, STOPPING, FAILED }
enum class ExpertReasonLevel { INFO, WARNING, ERROR }

/** [atMs] is Unix time in milliseconds. Use [sequence] for ordering across clock corrections. */
data class ExpertReason(val sequence: Long, val atMs: Long, val level: ExpertReasonLevel, val message: String)
data class ExpertExitState(
    val key: ExpertExitKey,
    val phase: ExitPhase,
    val latencyMs: Long? = null,
    val reason: String? = null,
    val activeFlows: Int = 0,
    val pendingFlows: Int = 0,
    /** Unix time in milliseconds for the latest completed check, including failures. */
    val lastCheckMs: Long? = null,
    /** Included in activeFlows. These sockets were opened under a previous policy. */
    val drainingFlows: Int = 0,
) {
    val canWake get() = phase == ExitPhase.SLEEPING || phase == ExitPhase.FAILED || phase == ExitPhase.DEGRADED
    val canSleep get() = phase == ExitPhase.READY && activeFlows == 0 && pendingFlows == 0
}

/** Bind a command to what was visible, independent of traffic and probe refreshes. */
class ExpertEditorVersion(
    private val saved: NetworkPolicy,
    private val draft: NetworkPolicy,
    private val active: NetworkPolicy?,
    private val tunnel: TunIdentity?,
    private val historyOwner: TunIdentity? = tunnel,
) {
    internal fun requireSameExit(state: ExpertRuntimeState, key: ExpertExitKey) {
        require(
            active != null &&
                active == state.appliedPolicy &&
                tunnel != null &&
                tunnel == state.tun &&
                !state.applying &&
                state.phase == ExpertSessionPhase.RUNNING &&
                state.exits.any { it.key == key }
        ) {
            "Выход или действующая схема изменились. Проверьте текущий список выходов."
        }
    }

    internal fun requireSameHistory(state: ExpertRuntimeState) {
        require(
            tunnel == state.tun &&
                historyOwner == (state.tun ?: state.connections.firstOrNull()?.identity) &&
                state.phase !in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)
        ) {
            "Подключение изменилось. Проверьте список соединений ещё раз."
        }
    }

    internal fun requireCurrent(state: ExpertRuntimeState) {
        require(
            saved == state.saved &&
                draft == state.draft &&
                active == state.appliedPolicy &&
                tunnel == state.tun &&
                !state.applying &&
                state.phase !in setOf(ExpertSessionPhase.STARTING, ExpertSessionPhase.STOPPING)
        ) {
            "Схема или подключение изменились. Проверьте текущую версию и повторите действие."
        }
    }
}

data class ExpertRuntimeState(
    val phase: ExpertSessionPhase = ExpertSessionPhase.STOPPED,
    val desiredEnabled: Boolean = false,
    val networkReason: String? = null,
    val networkRecovering: Boolean = false,
    val capabilities: PolicyControlCapabilities = PolicyControlCapabilities.RESTART_ONLY,
    val saved: NetworkPolicy,
    val draft: NetworkPolicy = saved,
    val appliedRevision: Long? = null,
    val appliedPolicy: NetworkPolicy? = null,
    val tun: TunIdentity? = null,
    val applying: Boolean = false,
    val errors: List<String> = emptyList(),
    val draftErrors: List<String> = emptyList(),
    /** Only a successful durable workspace write clears this failure. Native ACKs are independent. */
    val draftPersistenceError: String? = null,
    val inactiveNodeIds: Set<String> = emptySet(),
    val inactiveProtections: List<InactivePolicyProtection> = emptyList(),
    val exits: List<ExpertExitState> = emptyList(),
    val selectedFolderProfiles: Map<String, String> = emptyMap(),
    val actualFolderSelections: Map<String, ExpertExitKey> = emptyMap(),
    val retiredCleanupFailures: List<ExpertRetiredCleanupFailure> = emptyList(),
    val connections: List<ExpertConnectionObservation> = emptyList(),
    val connectionHistoryLimit: Int = 500,
    val connectionHistoryTruncated: Boolean = false,
    val connectionDroppedCount: Long = 0,
    val historyClearing: Boolean = false,
    /** Changes at an explicit history purge or a newly acknowledged TUN. */
    val historyChange: Long = 0,
    val historyClearIssue: String? = null,
    val directNetwork: ExpertDirectNetworkFacts? = null,
    val reasons: List<ExpertReason> = emptyList(),
    /** Wall-clock time the shared TUN was confirmed up; hot schema applies keep it. Shown as «Без перерыва». */
    val runningSinceEpochMs: Long? = null,
    /** Exact program accepted by this TUN. A saved edit can have a different inventory or platform projection. */
    val appliedProgram: PolicyProgram? = null,
    /** Typed physical selections for the Kotlin admission path. Native selections have opaque map keys. */
    val admittedFolderExits: Set<ExpertExitKey> = emptySet(),
    val policyHistory: ExpertPolicyHistory = ExpertPolicyHistory.Empty,
) {
    val hasDraftChanges: Boolean get() = saved != draft

    val workspaceBusy: Boolean
        get() = applying || phase == ExpertSessionPhase.STARTING || phase == ExpertSessionPhase.STOPPING

    val runningSaved: Boolean
        get() = phase == ExpertSessionPhase.RUNNING && appliedRevision == saved.revision && appliedPolicy == saved

    fun recordedPolicy(flow: ExpertConnectionObservation): NetworkPolicy? {
        if (flow.identity != null) return policyHistory.policy(flow.identity, flow.policyRevision)
        return appliedPolicy?.takeIf { it.revision == flow.policyRevision }
            ?: saved.takeIf { it.revision == flow.policyRevision }
    }

    fun protectedRule(flow: ExpertConnectionObservation): Boolean =
        policyHistory.protected(flow.identity, flow.policyRevision, flow.nodeIds)

    val editorVersion get() = ExpertEditorVersion(saved, draft, appliedPolicy, tun, tun ?: connections.firstOrNull()?.identity)
    val evidence: ExpertExitEvidence by lazy(LazyThreadSafetyMode.PUBLICATION) { ExpertExitEvidence(this) }

    /** A live exit can belong to the previous revision, or be selected before the first flow. */
    val mountedProfiles: Set<String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (!holdingLibrary) {
            emptySet()
        } else {
            buildSet {
                appliedProgram?.rules?.forEach { rule ->
                    (rule.target.target as? PolicyTarget.Profile)?.id?.let(::add)
                }
                addAll(selectedFolderProfiles.values)
                actualFolderSelections.values.mapTo(this) { it.profileId }
                admittedFolderExits.mapTo(this) { it.profileId }
                exits.forEach { exit ->
                    if (exit.phase != ExitPhase.SLEEPING || exit.activeFlows > 0 || exit.pendingFlows > 0) add(exit.key.profileId)
                }
                connections.forEach { if (it.active == true) it.exit?.profileId?.let(::add) }
            }
        }
    }

    val mountedFolders: Set<String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (!holdingLibrary) {
            emptySet()
        } else {
            buildSet {
                appliedProgram?.rules?.forEach { rule ->
                    (rule.target.target as? PolicyTarget.Folder)?.id?.let(::add)
                }
                addAll(selectedFolderProfiles.keys)
                actualFolderSelections.values.mapNotNullTo(this) { it.folderId }
                admittedFolderExits.mapNotNullTo(this) { it.folderId }
                exits.forEach { exit -> if (exit.key.profileId in mountedProfiles) exit.key.folderId?.let(::add) }
            }
        }
    }
    private val holdingLibrary: Boolean get() = tun != null ||
        applying ||
        desiredEnabled ||
        phase == ExpertSessionPhase.RUNNING ||
        phase == ExpertSessionPhase.STARTING ||
        phase == ExpertSessionPhase.STOPPING
}

sealed interface ExpertIntent {
    /** Editor commands are serialized with tunnel transitions but never launch the backend. */
    sealed interface Workspace : ExpertIntent

    data object Start : ExpertIntent
    data object Stop : ExpertIntent
    data class Edit(val policy: NetworkPolicy) : Workspace
    data class EditChecked(val base: NetworkPolicy, val policy: NetworkPolicy) : Workspace
    data class UpdateLayout(
        val scope: PolicyScope,
        val points: Map<String, PolicyCanvasPoint> = emptyMap(),
        val clear: Boolean = false,
    ) : Workspace
    data object SaveDraft : Workspace
    data object DiscardDraft : Workspace
    data object RestoreAppliedToDraft : Workspace
    data object ApplySaved : ExpertIntent
    data class InventoryChanged(val inventory: PolicyInventory) : Workspace
    data class WorkspaceChanged(val saved: NetworkPolicy, val draft: NetworkPolicy, val inventory: PolicyInventory) : Workspace
    data class WakeExit(val key: ExpertExitKey) : ExpertIntent
    data class SleepExit(val key: ExpertExitKey) : ExpertIntent
    data object NetworkChanged : ExpertIntent
    data object Tick : ExpertIntent
    data object ClearConnectionHistory : ExpertIntent
}

sealed interface ExpertExitResolution {
    data class Ready(val key: ExpertExitKey) : ExpertExitResolution
    data object Direct : ExpertExitResolution
    data class Blocked(val reason: String) : ExpertExitResolution
}

fun interface ExpertPolicyPersistence {
    /** Must complete durable storage before returning; failures must propagate. Drafts may be invalid. */
    fun persist(saved: NetworkPolicy, draft: NetworkPolicy)
}

data class ExpertProbeSchedule(
    val minimumIntervalMs: Long = 20_000,
    val maximumIntervalMs: Long = 60_000,
    val activeTimeoutMs: Long = 4_000,
    val candidateTimeoutMs: Long = 30_000,
    val failedChecksBeforeRecovery: Int = 2,
) {
    init {
        require(minimumIntervalMs > 0 && maximumIntervalMs >= minimumIntervalMs)
        require(activeTimeoutMs > 0 && candidateTimeoutMs > 0 && failedChecksBeforeRecovery > 0)
    }

    companion object {
        fun fromHealth(settings: PolicyHealthSettings): ExpertProbeSchedule = ExpertProbeSchedule(
            minimumIntervalMs = settings.minimumIntervalMs,
            maximumIntervalMs = settings.maximumIntervalMs,
            activeTimeoutMs = settings.activeTimeoutMs,
            failedChecksBeforeRecovery = settings.failedChecksBeforeRecovery,
        )
    }
}
