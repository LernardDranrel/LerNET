package app.lernet.desktop.expert

import androidx.compose.ui.graphics.ImageBitmap
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.policy.PolicyTemplateChoice
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.policy.VerifiedInterfaceBinding
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertDirectNetworkFacts
import app.lernet.engine.policy.ExpertTunnelHealth
import app.lernet.engine.policy.FlowInspection
import app.lernet.engine.policy.PolicyControlCapabilities
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyInventory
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
    val events: List<ExpertEvent> = emptyList(),
    val applications: List<ExpertApplication> = emptyList(),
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
    val directNetwork: ExpertDirectNetworkFacts? = null,
    val selectedTemplateId: String = PolicyWorkspace.DEFAULT_TEMPLATE_ID,
    val templateChoices: List<PolicyTemplateChoice> = listOf(
        PolicyTemplateChoice(PolicyWorkspace.DEFAULT_TEMPLATE_ID, PolicyWorkspace.DEFAULT_TEMPLATE_NAME),
    ),
    val appliedTemplateId: String? = null,
) {
    val hasDraftChanges: Boolean get() = draft != saved
    /** The same pult status as on Android: lever word, headline, counter and schema line agree. */
    val pultStatus: app.lernet.engine.policy.PultStatus
        get() = app.lernet.engine.policy.ExpertPult.status(
            when (phase) {
                ExpertPhase.STOPPED -> app.lernet.engine.policy.PultPhase.STOPPED
                ExpertPhase.STARTING -> app.lernet.engine.policy.PultPhase.STARTING
                ExpertPhase.RUNNING -> app.lernet.engine.policy.PultPhase.RUNNING
                ExpertPhase.APPLYING -> app.lernet.engine.policy.PultPhase.APPLYING
                ExpertPhase.STOPPING -> app.lernet.engine.policy.PultPhase.STOPPING
                ExpertPhase.FAILED -> app.lernet.engine.policy.PultPhase.FAILED
            },
            tunnelHealth,
        )
    val hasUnappliedChanges: Boolean get() = appliedRevision != saved.revision
    val inventory: PolicyInventory
        get() = PolicyInventory(
            profiles.map { it.id }.toSet(),
            folders.associate { folder ->
                folder.id to profiles.filter { it.folderId == folder.id }.map { it.id }
            }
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
)
data class ExpertFolder(val id: String, val name: String, val subscriptionUrl: String? = null)

data class ExpertExternalProfile(val id: String, val request: ExternalExitRequest, val fingerprint: String = "")

data class ExpertInterface(
    val binding: VerifiedInterfaceBinding,
    val label: String,
    val status: String,
    val eligible: Boolean,
    val reason: String? = null,
)
data class ExpertApplication(
    val name: String,
    val executable: String,
    val installed: Boolean,
    val running: Boolean,
    val icon: ImageBitmap? = null,
)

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
    val physicalNetwork: app.lernet.routing.ConnectionNetworkFacts? = null,
)

data class ExpertEvent(
    val id: String,
    val time: String,
    val title: String,
    val explanation: String,
    val warning: Boolean = false,
)

data class ExpertProtection(
    val exitFailureEnforced: Boolean = false,
    val dnsFollowsPolicy: Boolean = false,
    val ipv6Covered: Boolean = false,
    val systemGuardEnforced: Boolean = false,
    val explanation: String =
        "Системная защита от обхода туннеля не подтверждена. Правила внутри работающего туннеля не заменяют защиту при его остановке.",
)

sealed interface ExpertIntent {
    data class EditPolicy(val policy: NetworkPolicy) : ExpertIntent
    data class UpdateLayout(
        val scope: PolicyScope,
        val points: Map<String, app.lernet.routing.policy.PolicyCanvasPoint> = emptyMap(),
        val clear: Boolean = false,
    ) : ExpertIntent
    data class SelectScope(val scope: PolicyScope) : ExpertIntent
    data object SaveDraft : ExpertIntent
    data object DiscardDraft : ExpertIntent
    data object RestoreAppliedToDraft : ExpertIntent
    data object ApplySaved : ExpertIntent
    data object Start : ExpertIntent
    data object Stop : ExpertIntent
    data object Refresh : ExpertIntent
    data object ClearConnectionHistory : ExpertIntent
    data object OpenNetworkObservation : ExpertIntent
    data object Import : ExpertIntent
    data object Export : ExpertIntent
    data object ChooseExecutable : ExpertIntent
    data object EnableSystemGuard : ExpertIntent
    data object DisableSystemGuard : ExpertIntent
    data object RecoverSystemGuard : ExpertIntent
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
