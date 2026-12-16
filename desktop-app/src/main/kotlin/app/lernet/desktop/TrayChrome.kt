package app.lernet.desktop

import app.lernet.desktop.expert.ExpertPhase
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.engine.policy.ExpertTunnelHealth
import app.lernet.engine.policy.PultStatus
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.VpnTone
import app.lernet.engine.text.StatusWords

/** Tray / taskbar look outside the window — one mapping for both surfaces. */
internal data class TrayChrome(val icon: TrayMark, val tooltip: String)

internal enum class TrayStart(val label: String) {
    CONNECT("Подключить"),
    FIRST_PROFILE("Добавить конфиг"),
    REVIEW_SCHEME("Проверить схему"),
}

/** A delayed click in the native menu belongs only to the session that supplied its caption. */
internal class TrayCommand(
    private val expert: ExpertUiState?,
    reserved: Boolean,
    ui: DesktopUiState,
    tunnel: TunnelSnapshot,
) {
    val control = expert?.controlStatus(reserved)
    val phase = when (control) {
        null -> null
        PultStatus.STOPPING -> ExpertPhase.STOPPING
        else -> expert?.phase
    }
    val action = trayAction(phase, ui.vpnStatus(tunnel).action)
    private val attempt = tunnel.attemptId
    private val source = ui.saved.takeIf { action == VpnAction.CONNECT }
    val start = when {
        action != VpnAction.CONNECT -> null
        ui.resumeIssue?.expert == true -> TrayStart.REVIEW_SCHEME
        ui.saved.profiles.none { it.id == ui.saved.selectedProfileId } -> TrayStart.FIRST_PROFILE
        else -> TrayStart.CONNECT
    }

    fun current(other: TrayCommand): Boolean {
        if (action != other.action || start != other.start || (phase == null) != (other.phase == null)) return false
        if (phase == null) return attempt == other.attempt && source == other.source
        return expert?.nativeTunnel == other.expert?.nativeTunnel &&
            expert?.tunnelIdentity == other.expert?.tunnelIdentity &&
            expert?.runningSinceEpochMs == other.expert?.runningSinceEpochMs
    }
}

internal fun DesktopUiState.vpnStatus(tunnel: TunnelSnapshot): VpnStatus {
    if (connectionWork == ConnectionWork.STOPPING && tunnel.failure != TunnelFailure.STOP_UNCONFIRMED) {
        return VpnStatus.STOPPING
    }
    val recovering = recoveryPending || reserveNotBeforeMs != null
    val phase = when (tunnel.status) {
        TunnelStatus.STOPPING -> VpnStatus.STOPPING
        TunnelStatus.FAILED -> when {
            tunnel.failure == TunnelFailure.STOP_UNCONFIRMED -> VpnStatus.STOP_FAILED
            changingConnection || recovering -> VpnStatus.RECONNECTING
            else -> VpnStatus.FAILED
        }
        TunnelStatus.STOPPED -> when {
            changingConnection -> VpnStatus.STARTING
            recovering -> VpnStatus.RECONNECTING
            connectionError != null -> VpnStatus.FAILED
            else -> VpnStatus.OFF
        }
        TunnelStatus.STARTING -> VpnStatus.STARTING
        TunnelStatus.RECONNECTING -> VpnStatus.RECONNECTING
        TunnelStatus.RUNNING -> if (changingConnection) VpnStatus.STARTING else VpnStatus.running(reachability)
    }
    return phase.withHold(hold, tried != null, waitingForNetwork, reserveNotBeforeMs != null)
}

internal fun trayChrome(
    expertPhase: ExpertPhase?,
    expertHealth: ExpertTunnelHealth?,
    vpn: VpnStatus,
    waitingForNetwork: Boolean = false,
): TrayChrome {
    if (expertPhase != null && expertPhase != ExpertPhase.STOPPED) {
        return when (expertPhase) {
            ExpertPhase.FAILED -> TrayChrome(TrayMark.FAILED, StatusWords.chrome(StatusWords.FAILED))
            ExpertPhase.RUNNING, ExpertPhase.APPLYING -> when {
                expertHealth == ExpertTunnelHealth.ERROR -> TrayChrome(TrayMark.FAILED, StatusWords.chrome(StatusWords.EXPERT_FAULT))
                waitingForNetwork -> TrayChrome(TrayMark.PENDING, StatusWords.chrome(StatusWords.EXPERT_WAIT))
                expertPhase == ExpertPhase.APPLYING -> TrayChrome(TrayMark.PENDING, StatusWords.chrome(StatusWords.EXPERT_APPLY))
                expertHealth == ExpertTunnelHealth.HEALTHY -> TrayChrome(TrayMark.RUNNING, StatusWords.chrome(StatusWords.EXPERT))
                else -> TrayChrome(TrayMark.PENDING, StatusWords.chrome(StatusWords.EXPERT_CHECK))
            }
            ExpertPhase.STARTING -> TrayChrome(TrayMark.PENDING, StatusWords.chrome("Запускаем свою схему…"))
            ExpertPhase.STOPPING -> TrayChrome(TrayMark.PENDING, StatusWords.chrome("Останавливаем свою схему…"))
            ExpertPhase.STOPPED -> error("unreachable")
        }
    }
    val icon = when (vpn.tone) {
        VpnTone.OFF -> TrayMark.OFF
        VpnTone.GOOD -> TrayMark.RUNNING
        VpnTone.PROGRESS, VpnTone.WARNING -> TrayMark.PENDING
        VpnTone.BAD -> TrayMark.FAILED
    }
    return TrayChrome(icon, StatusWords.chrome(vpn.text))
}
