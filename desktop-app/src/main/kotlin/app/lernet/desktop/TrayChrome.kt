package app.lernet.desktop

import app.lernet.desktop.expert.ExpertPhase
import app.lernet.engine.policy.ExpertTunnelHealth
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.VpnTone
import app.lernet.engine.text.StatusWords

/** Tray / taskbar look outside the window — one mapping for both surfaces. */
internal data class TrayChrome(val icon: String, val tooltip: String)

internal fun DesktopUiState.vpnStatus(tunnel: TunnelSnapshot): VpnStatus {
    val phase = when (tunnel.status) {
        TunnelStatus.STOPPING -> VpnStatus.STOPPING
        TunnelStatus.FAILED -> when {
            tunnel.failure == TunnelFailure.STOP_UNCONFIRMED -> VpnStatus.STOP_FAILED
            changingConnection || recoveryPending -> VpnStatus.RECONNECTING
            else -> VpnStatus.FAILED
        }
        TunnelStatus.STOPPED -> when {
            changingConnection -> VpnStatus.STARTING
            recoveryPending -> VpnStatus.RECONNECTING
            connectionError != null -> VpnStatus.FAILED
            else -> VpnStatus.OFF
        }
        TunnelStatus.STARTING -> VpnStatus.STARTING
        TunnelStatus.RECONNECTING -> VpnStatus.RECONNECTING
        TunnelStatus.RUNNING -> if (changingConnection) VpnStatus.STARTING else VpnStatus.running(reachability)
    }
    return phase.withHold(hold, tried != null, waitingForNetwork)
}

internal fun trayChrome(
    expertPhase: ExpertPhase?,
    expertHealth: ExpertTunnelHealth?,
    vpn: VpnStatus,
): TrayChrome {
    if (expertPhase != null && expertPhase != ExpertPhase.STOPPED) {
        return when (expertPhase) {
            ExpertPhase.FAILED -> TrayChrome(ICON_FAILED, StatusWords.chrome(StatusWords.FAILED))
            ExpertPhase.RUNNING, ExpertPhase.APPLYING -> when (expertHealth) {
                ExpertTunnelHealth.ERROR -> TrayChrome(ICON_FAILED, StatusWords.chrome(StatusWords.NO_REPLY))
                ExpertTunnelHealth.HEALTHY -> TrayChrome(ICON_RUNNING, StatusWords.chrome(StatusWords.EXPERT))
                else -> TrayChrome(ICON_PENDING, StatusWords.chrome("Своя схема · проверяем выход"))
            }
            ExpertPhase.STARTING -> TrayChrome(ICON_PENDING, StatusWords.chrome("Запускаем свою схему…"))
            ExpertPhase.STOPPING -> TrayChrome(ICON_PENDING, StatusWords.chrome("Останавливаем свою схему…"))
            ExpertPhase.STOPPED -> error("unreachable")
        }
    }
    val icon = when (vpn.tone) {
        VpnTone.OFF -> ICON_OFF
        VpnTone.GOOD -> ICON_RUNNING
        VpnTone.PROGRESS, VpnTone.WARNING -> ICON_PENDING
        VpnTone.BAD -> ICON_FAILED
    }
    return TrayChrome(icon, StatusWords.chrome(vpn.text))
}

private const val ICON_OFF = "lernet-icon.png"
private const val ICON_PENDING = "lernet-icon-pending.png"
private const val ICON_RUNNING = "lernet-icon-running.png"
private const val ICON_FAILED = "lernet-icon-failed.png"
