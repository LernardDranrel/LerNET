package app.lernet.desktop.expert

import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.policy.PolicyTemplateChoice
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.policy.VerifiedInterfaceBinding
import app.lernet.desktop.protection.ProtectionState
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertDirectNetworkFacts
import app.lernet.engine.policy.ExpertEditorVersion
import app.lernet.engine.policy.ExpertExitKey
import app.lernet.engine.policy.ExpertFlowPath
import app.lernet.engine.policy.ExpertOutputReading
import app.lernet.engine.policy.ExpertPolicyHistory
import app.lernet.engine.policy.ExpertPult
import app.lernet.engine.policy.ExpertReason
import app.lernet.engine.policy.ExpertTunnelHealth
import app.lernet.engine.policy.FlowInspection
import app.lernet.engine.policy.PolicyControlCapabilities
import app.lernet.engine.policy.PultPhase
import app.lernet.engine.policy.PultStatus
import app.lernet.engine.policy.TunIdentity
import app.lernet.routing.ConnectionNetworkFacts
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyInventory
import app.lernet.routing.policy.PolicyProgram
import app.lernet.routing.policy.PolicyScope

/** Presentation snapshots are supplied by the controller; the UI never owns a network engine. */
data class ExpertUiState(
    val saved: NetworkPolicy,
    val draft: NetworkPolicy = saved,
    val profiles: List<ExpertProfile> = emptyList(),
    val folders: List<ExpertFolder> = emptyList(),
    val selectedScope: PolicyScope = PolicyScope.Device,
    val phase: ExpertPhase = ExpertPhase.STOPPED,
    /** When the core confirmed the shared TUN; drives «Без перерыва». */
    val runningSinceEpochMs: Long? = null,
    val desiredEnabled: Boolean = false,
    val networkReason: String? = null,
    val tunnelHealth: ExpertTunnelHealth = ExpertTunnelHealth.OFF,
    val appliedRevision: Long? = null,
    val applied: NetworkPolicy? = null,
    val tunnelIdentity: String? = null,
    val capabilities: PolicyControlCapabilities = PolicyControlCapabilities.RESTART_ONLY,
    val administrator: Boolean = false,
    val reducedMotion: Boolean = false,
    val busy: Boolean = false,
    /** False until the first successful workspace open; schema edits must wait. */
    val workspaceReady: Boolean = true,
    /** Set when open/decode failed — honest error with retry, not «ещё загружается». */
    val workspaceError: String? = null,
    val error: String? = null,
    val notice: String? = null,
    val inactiveReasons: Map<String, String> = emptyMap(),
    val exits: List<ExpertExit> = emptyList(),
    val connections: List<ExpertConnection> = emptyList(),
    val events: List<ExpertReason> = emptyList(),
    val protection: ExpertProtection = ExpertProtection(),
    val externalProfiles: List<ExpertExternalProfile> = emptyList(),
    val interfaces: List<ExpertInterface> = emptyList(),
    val interfacesLoading: Boolean = false,
    val interfacesNotice: String? = null,
    val externalSavePending: String? = null,
    val externalSaveAck: String? = null,
    val externalSaveError: String? = null,
    val externalSaveErrorRequestId: String? = null,
    val connectionHistoryLimit: Int = 500,
    val connectionHistoryTruncated: Boolean = false,
    val connectionDroppedCount: Long = 0,
    val historyClearing: Boolean = false,
    val historyChange: Long = 0,
    val historyClearIssue: String? = null,
    val directNetwork: ExpertDirectNetworkFacts? = null,
    val selectedTemplateId: String = PolicyWorkspace.DEFAULT_TEMPLATE_ID,
    val templateChoices: List<PolicyTemplateChoice> = listOf(
        PolicyTemplateChoice(PolicyWorkspace.DEFAULT_TEMPLATE_ID, PolicyWorkspace.DEFAULT_TEMPLATE_NAME),
    ),
    val appliedTemplateId: String? = null,
    val outputReading: ExpertOutputReading? = null,
    val appliedProgram: PolicyProgram? = null,
    val nativeTunnel: TunIdentity? = null,
    val policyHistory: ExpertPolicyHistory = ExpertPolicyHistory.Empty,
    val inventoryRevision: Long = 0,
    val draftErrors: List<String>? = null,
    val editReceipt: ExpertEditReceipt? = null,
) {
    override fun toString(): String = "ExpertUiState(phase=$phase, ready=$workspaceReady)"

    internal val editorVersion get() =
        ExpertEditorVersion(
            saved, draft, applied, nativeTunnel, nativeTunnel ?: connections.firstOrNull()?.identity,
        )
    val hasDraftChanges: Boolean get() = draft != saved
    internal val expertInUse: Boolean get() = desiredEnabled ||
        nativeTunnel != null ||
        tunnelIdentity != null ||
        phase !in setOf(ExpertPhase.STOPPED, ExpertPhase.FAILED)
    internal val changingSession: Boolean get() = phase == ExpertPhase.STARTING || phase == ExpertPhase.STOPPING || busy
    internal val waitingForNetwork: Boolean get() = (phase == ExpertPhase.RUNNING || phase == ExpertPhase.APPLYING) &&
        networkReason != null &&
        tunnelHealth == ExpertTunnelHealth.PENDING

    /** The same pult status as on Android: lever word, headline, counter and schema line agree. */
    val pultStatus: PultStatus
        get() = ExpertPult.status(
            when (phase) {
                ExpertPhase.STOPPED -> PultPhase.STOPPED
                ExpertPhase.STARTING -> PultPhase.STARTING
                ExpertPhase.RUNNING -> PultPhase.RUNNING
                ExpertPhase.APPLYING -> PultPhase.APPLYING
                ExpertPhase.STOPPING -> PultPhase.STOPPING
                ExpertPhase.FAILED -> PultPhase.FAILED
            },
            tunnelHealth, waitingForNetwork,
        )
    internal fun controlStatus(reserved: Boolean): PultStatus? =
        ExpertPult.controlStatus(pultStatus, reserved || nativeTunnel != null || tunnelIdentity != null)

    val hasUnappliedChanges: Boolean get() = appliedRevision != saved.revision ||
        (applied != null && applied != saved) ||
        (appliedTemplateId != null && selectedTemplateId != appliedTemplateId)
    fun edit(policy: NetworkPolicy) = ExpertIntent.EditPolicy(policy, draft, selectedTemplateId)

    val inventory: PolicyInventory
        get() = PolicyInventory(
            profiles.map { it.id }.toSet(),
            profiles.groupBy({ it.folderId }, { it.id }).let { members ->
                folders.associate { folder -> folder.id to (folder.members ?: members[folder.id].orEmpty()) }
            },
            profiles.mapNotNull { profile -> profile.requiredPlatform?.let { profile.id to it } }.toMap(),
        )
}

enum class ExpertPhase { STOPPED, STARTING, RUNNING, APPLYING, STOPPING, FAILED }

data class ExpertProfile(
    val id: String,
    val name: String,
    val folderId: String? = null,
    val protocol: String = "",
    val interfaceBinding: VerifiedInterfaceBinding? = null,
    val subscriptionUrl: String? = null,
    val requiredPlatform: RoutePlatform? = null,
    val suggestedTree: PolicyScope = PolicyScope.Profile(id),
) {
    override fun toString(): String = "ExpertProfile(…)"
}
data class ExpertFolder(
    val id: String,
    val name: String,
    val subscriptionUrl: String? = null,
    val members: List<String>? = null,
) {
    override fun toString(): String = "ExpertFolder(…)"
}

data class ExpertExternalProfile(val id: String, val request: ExternalExitRequest, val fingerprint: String = "")

data class ExpertInterface(
    val binding: VerifiedInterfaceBinding,
    val label: String,
    val status: String,
    val eligible: Boolean,
    val reason: String? = null,
)

/** Imported identifiers can contain separators, even in chains of nested channels. */
internal fun ExpertExitKey.displayId(): String = buildString {
    fun part(value: String?) {
        if (value == null) append("-:") else append(value.length).append(':').append(value)
    }
    part(profileId)
    part(folderId)
    part(channelId)
    channelPath.forEach { part(it) }
}

/** A single profile can be live as a standalone exit, in a folder and through several channels. */
internal fun ExpertExitKey.description(
    channels: Map<String, String>,
    folders: Map<String, String>,
    selected: Boolean,
): String = buildList {
    channelId?.let { add("Канал «${channels[it] ?: it}»") }
    folderId?.let { add("Папка «${folders[it] ?: it}»") }
    if (isEmpty()) add("Отдельный конфиг")
    if (selected) add("выбран ядром")
}.joinToString(" · ")

data class ExpertExit(
    val id: String,
    val name: String,
    val targetDescription: String,
    val phase: ExitPhase,
    val profileId: String? = null,
    val folderId: String? = null,
    val channelId: String? = null,
    val latencyMs: Long? = null,
    val activeFlows: Int = 0,
    val pendingFlows: Int = 0,
    val coldStart: Boolean = false,
    val idleRemainingMs: Long? = null,
    val reason: String? = null,
    val lastCheck: String? = null,
    val canWake: Boolean = false,
    val canSleep: Boolean = false,
    val chosen: Boolean = false,
    val drainingFlows: Int = 0,
)

data class ExpertConnection(
    val id: String,
    val application: String,
    val destination: String,
    val protocol: String,
    val decision: String,
    val explanation: String,
    val routeNodeIds: List<String> = emptyList(),
    val exitId: String? = null,
    val uploadedBytes: Long = 0,
    val downloadedBytes: Long = 0,
    val active: Boolean? = null,
    val protected: Boolean = false,
    val policyRevision: Long? = null,
    val startedAtMs: Long? = null,
    val domain: String? = null,
    val destinationIp: String? = null,
    val destinationPort: Int? = null,
    val sourceIp: String? = null,
    val sourcePort: Int? = null,
    val processName: String? = null,
    val processPath: String? = null,
    val network: String? = null,
    val sniffedProtocol: String? = null,
    val geoCountry: String? = null,
    val observedAtMs: Long? = null,
    val closedAtMs: Long? = null,
    val errorReason: String? = null,
    val state: String? = null,
    val lastUpdateAtMs: Long? = null,
    val errorStage: String? = null,
    val closeReason: String? = null,
    val inspection: FlowInspection? = null,
    val physicalNetwork: ConnectionNetworkFacts? = null,
    val path: ExpertFlowPath? = null,
    val countersKnown: Boolean = true,
    val detailsLimited: Boolean = false,
    val identity: TunIdentity? = null,
)

data class ExpertProtection(
    val exitFailureEnforced: Boolean = false,
    val dnsFollowsPolicy: Boolean = false,
    val ipv6Covered: Boolean = false,
    val systemGuardEnforced: Boolean = false,
    val explanation: String =
        "Системная защита от обхода туннеля не подтверждена. Правила внутри работающего туннеля не заменяют защиту при его остановке.",
    val requested: Boolean = systemGuardEnforced,
    val observed: ProtectionState? = if (systemGuardEnforced) ProtectionState.ACTIVE else null,
    val checkedAt: String? = null,
    val changing: Boolean = false,
    val checking: Boolean = false,
    val operation: Long = 0L,
    val failure: String? = null,
    val persistentKeys: Set<String>? = null,
    val preferenceKnown: Boolean = true,
) {
    internal val evidence get() = GuardEvidence(requested, observed, systemGuardEnforced, operation, persistentKeys, preferenceKnown)
    internal val restrictsSimple get() = changing ||
        !preferenceKnown ||
        requested ||
        systemGuardEnforced ||
        observed == ProtectionState.INCOMPLETE ||
        observed == ProtectionState.DISABLED
    internal val canRecover get() = !preferenceKnown || requested || observed != ProtectionState.OFF
}

internal data class GuardEvidence(
    val requested: Boolean,
    val observed: ProtectionState?,
    val enforced: Boolean,
    val operation: Long,
    val persistentKeys: Set<String>?,
    val preferenceKnown: Boolean,
)

data class ExpertEditReceipt(val requestId: String, val failure: String?)

sealed interface ExpertIntent {
    sealed interface Editor : ExpertIntent
    sealed interface SystemGuard : ExpertIntent

    data class EditPolicy(
        val policy: NetworkPolicy,
        val base: NetworkPolicy,
        val templateId: String,
        val requestId: String? = null,
    ) : Editor
    data class UpdateLayout(
        val scope: PolicyScope,
        val points: Map<String, PolicyCanvasPoint> = emptyMap(),
        val clear: Boolean = false,
    ) : Editor
    data class SelectScope(val scope: PolicyScope) : Editor
    data object SaveDraft : Editor
    data object DiscardDraft : Editor
    data object RestoreAppliedToDraft : Editor
    data object ApplySaved : Editor
    data object Start : ExpertIntent
    data object Stop : ExpertIntent
    data object Refresh : ExpertIntent
    data object ClearConnectionHistory : ExpertIntent
    data object OpenNetworkObservation : ExpertIntent
    data object Import : ExpertIntent
    data object Export : ExpertIntent
    data object InspectSystemGuard : SystemGuard
    data object EnableSystemGuard : SystemGuard
    data object DisableSystemGuard : SystemGuard
    data object RecoverSystemGuard : SystemGuard
    data object RefreshInterfaces : ExpertIntent
    data class SaveExternalExit(
        val profileId: String?,
        val request: ExternalExitRequest,
        val requestId: String,
        val expectedFingerprint: String? = null,
    ) : ExpertIntent
    data class WakeExit(val id: String) : ExpertIntent
    data class SleepExit(val id: String) : ExpertIntent
}
