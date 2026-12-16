package app.lernet.desktop

import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.transfer.ArchiveReview
import app.lernet.engine.policy.FailoverAttempt as SharedFailoverAttempt
import app.lernet.engine.policy.FailoverReport as SharedFailoverReport
import app.lernet.engine.policy.LinkHold
import app.lernet.engine.policy.TunnelReachability

data class ConnectionError(val message: String, val routeOwnerId: String? = null)

class DesktopArchive internal constructor(
    val review: ArchiveReview,
    val expert: Boolean,
    internal val approval: DesktopArchiveOffer? = null,
)

internal sealed interface DesktopImportResult {
    data object Saved : DesktopImportResult
    data class Refused(val reason: String, val refreshReview: Boolean = false) : DesktopImportResult
}

internal typealias WorkspaceImport = suspend (String, Boolean) -> Unit

enum class ConnectionWork { IDLE, PREPARING, STOPPING }

internal enum class ProfileWrite { SAVED, PROFILE_CHANGED, PATH_CHANGED, FAILED }

/** A second action can finish with the same words while the first close event is queued. */
class DesktopFeedback internal constructor(internal val text: String)

/** Labels belong to the change, even if a subscription later renames these entries. */
class DesktopReplacement internal constructor(
    val profileId: String,
    val fromName: String,
    val toName: String,
    val groupName: String,
)

data class DesktopUiState(
    val saved: StoredState = StoredState(),
    val archiveBusy: Boolean = false,
    val message: String = "",
    val connectionError: ConnectionError? = null,
    val networkWarning: String = "",
    val probes: Map<String, ProbeResult> = emptyMap(),
    val healthMessage: String = "",
    val reachability: TunnelReachability = TunnelReachability.UNCHECKED,
    val recoveryPending: Boolean = false,
    val waitingForNetwork: Boolean = false,
    /** HTTP response time measured by sing-box through the selected outbound. */
    val tunnelLatencyMs: Long? = null,
    /** Shown only when the VPN-mode guard could not close Windows outside LerNET. */
    val guardProblem: String? = null,
    /** Proxy mode: login and password the running local proxy requires. */
    val localProxy: LocalProxyAccess? = null,
    /** Honest failover report: which configs were tried, why they failed and when the next attempt is. */
    val tried: FailoverReport? = null,
    /** The connection is held without a restart: replies are jammed, or no server answers at all. */
    val hold: LinkHold? = null,
    val connectionWork: ConnectionWork = ConnectionWork.IDLE,
    val archive: DesktopArchive? = null,
    val startup: WindowsAutostart.Feedback? = null,
    val resumeIssue: ResumeIssue? = null,
    val reserveNotBeforeMs: Long? = null,
    val replacement: DesktopReplacement? = null,
    private val feedback: DesktopFeedback? = null,
) {
    override fun toString(): String = "DesktopUiState(work=$connectionWork, busy=$busy)"

    internal val action: DesktopFeedback? get() = feedback?.takeIf { it.text == message }

    internal fun report(text: String): DesktopUiState = copy(
        message = text,
        feedback = text.takeIf(String::isNotBlank)?.let(::DesktopFeedback)
    )

    val resumeWarning: String? get() = resumeIssue?.message
    val changingConnection: Boolean get() = connectionWork != ConnectionWork.IDLE
    val busy: Boolean get() = changingConnection || archiveBusy
}

typealias FailoverAttempt = SharedFailoverAttempt
typealias FailoverReport = SharedFailoverReport
