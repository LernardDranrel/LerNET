package app.lernet.vpn.expert

import app.lernet.engine.policy.EdgeLink
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.ExpertTunnelHealth
import app.lernet.engine.policy.VpnTone
import app.lernet.engine.policy.tunnelHealth
import kotlinx.coroutines.flow.MutableStateFlow

internal enum class ExpertNotificationStatus(val tone: VpnTone, val link: EdgeLink) {
    STARTING(VpnTone.PROGRESS, EdgeLink.CHECKING),
    CHECKING(VpnTone.PROGRESS, EdgeLink.CHECKING),
    APPLYING(VpnTone.PROGRESS, EdgeLink.CHECKING),
    ACTIVE(VpnTone.GOOD, EdgeLink.HEALTHY),
    OFFLINE(VpnTone.WARNING, EdgeLink.LOST),
    RECOVERING(VpnTone.WARNING, EdgeLink.LOST),
    ATTENTION(VpnTone.BAD, EdgeLink.LOST),
    STOPPING(VpnTone.PROGRESS, EdgeLink.INACTIVE),
    FAILED(VpnTone.BAD, EdgeLink.LOST),
    STOPPED(VpnTone.OFF, EdgeLink.INACTIVE),
}

internal fun expertNeedsAttention(status: ExpertNotificationStatus): Boolean =
    status.tone == VpnTone.BAD || status.tone == VpnTone.WARNING

/** Only an acknowledged, functioning revision can be green. A single exit can fail while others still work. */
internal fun expertNotificationStatus(state: ExpertRuntimeState, underlay: Boolean): ExpertNotificationStatus = when {
    state.phase == ExpertSessionPhase.FAILED -> ExpertNotificationStatus.FAILED
    state.phase == ExpertSessionPhase.STOPPED -> ExpertNotificationStatus.STOPPED
    state.phase == ExpertSessionPhase.STOPPING -> ExpertNotificationStatus.STOPPING
    state.phase == ExpertSessionPhase.STARTING -> ExpertNotificationStatus.STARTING
    state.retiredCleanupFailures.isNotEmpty() || (state.networkReason != null && !state.networkRecovering) ->
        ExpertNotificationStatus.ATTENTION
    !underlay -> ExpertNotificationStatus.OFFLINE
    state.networkReason != null && state.networkRecovering -> ExpertNotificationStatus.RECOVERING
    state.tunnelHealth == ExpertTunnelHealth.ERROR -> ExpertNotificationStatus.ATTENTION
    state.applying -> ExpertNotificationStatus.APPLYING
    state.tunnelHealth != ExpertTunnelHealth.HEALTHY -> ExpertNotificationStatus.CHECKING
    else -> ExpertNotificationStatus.ACTIVE
}

/** Service observes this process-lifetime projection, without depending on Compose or ViewModels. */
internal object ExpertNotificationFeed {
    val status = MutableStateFlow(ExpertNotificationStatus.STARTING)

    fun update(state: ExpertRuntimeState, underlay: Boolean) {
        status.value = expertNotificationStatus(state, underlay)
    }
}
