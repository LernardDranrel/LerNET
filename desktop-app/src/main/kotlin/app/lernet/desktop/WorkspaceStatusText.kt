package app.lernet.desktop

import app.lernet.desktop.expert.ExpertPhase
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.engine.policy.PultStatus
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.VpnTone
import app.lernet.engine.text.StatusWords

/** One owner for the tray command, including the time spent shutting the expert tunnel down. */
internal fun trayAction(phase: ExpertPhase?, vpn: VpnAction): VpnAction = when (phase) {
    null, ExpertPhase.STOPPED -> vpn
    ExpertPhase.STOPPING -> VpnAction.WAIT
    ExpertPhase.STARTING, ExpertPhase.RUNNING, ExpertPhase.APPLYING, ExpertPhase.FAILED -> VpnAction.DISCONNECT
}

/** One status line for the window strip; the words match the phone's status strip. */
internal fun workspaceStatus(
    expertUi: ExpertUiState?,
    tunnel: TunnelSnapshot,
    ui: DesktopUiState,
    reserved: Boolean = false,
): WorkspaceStatus {
    val words = StatusWords
    val pult = expertUi?.controlStatus(reserved) ?: PultStatus.OFF
    return when (pult) {
        PultStatus.OFF -> basicWorkspaceStatus(ui, tunnel)
        PultStatus.WORKING -> {
            val active = expertUi?.connections.orEmpty().count { it.active == true }
            WorkspaceStatus("Своя схема работает · ${connectionCount(active)}", StatusTone.OK)
        }
        PultStatus.CHECKING -> WorkspaceStatus(
            if (expertUi?.waitingForNetwork == true) words.EXPERT_WAIT else words.EXPERT_CHECK,
            StatusTone.HOLD
        )
        PultStatus.HOLDING -> WorkspaceStatus(words.EXPERT_FAULT, StatusTone.PROBLEM)
        PultStatus.STARTING -> WorkspaceStatus("Своя схема включается…", StatusTone.PROGRESS)
        PultStatus.APPLYING -> WorkspaceStatus(words.EXPERT_APPLY, StatusTone.PROGRESS)
        PultStatus.STOPPING -> WorkspaceStatus("Своя схема выключается…", StatusTone.PROGRESS)
        PultStatus.PROBLEM -> WorkspaceStatus("Своя схема: сбой", StatusTone.PROBLEM)
    }
}

private fun basicWorkspaceStatus(ui: DesktopUiState, tunnel: TunnelSnapshot): WorkspaceStatus {
    val profile = ui.saved.profiles.firstOrNull { it.id == ui.saved.selectedProfileId }?.name
    val vpn = ui.vpnStatus(tunnel)
    val text = if (vpn == VpnStatus.ONLINE) StatusWords.connected(profile, false) else vpn.text
    return WorkspaceStatus(
        text,
        when (vpn.tone) {
            VpnTone.OFF -> StatusTone.NEUTRAL
            VpnTone.PROGRESS -> StatusTone.PROGRESS
            VpnTone.WARNING -> StatusTone.HOLD
            VpnTone.GOOD -> StatusTone.OK
            VpnTone.BAD -> StatusTone.PROBLEM
        }
    )
}

internal fun connectionCount(n: Int): String {
    val word = when {
        n % 100 in 11..14 -> "соединений"
        n % 10 == 1 -> "соединение"
        n % 10 in 2..4 -> "соединения"
        else -> "соединений"
    }
    return "$n $word"
}
