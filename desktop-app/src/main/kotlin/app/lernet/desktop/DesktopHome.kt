package app.lernet.desktop

import app.lernet.config.model.LibraryLabels
import app.lernet.engine.RunMode
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.policy.VpnStatus

/** One frame of the home desk. [selected] owns the rules, [member] is the exit serving the current attempt. */
internal class DesktopHome(
    val controller: DesktopController,
    val connection: HomeConnection,
    val evidence: HomeEvidence,
    val navigation: HomeCommands,
    val library: HomeLibraryActions,
    val session: HomeSessionReadings,
    val selected: StoredProfile,
    val names: LibraryLabels,
) {
    val saved = connection.saved
    val tunnel = connection.tunnel
    val vpn = connection.vpn
    val expertControl = connection.expertControl
    val runningProfileId = connection.runningProfileId
    val active = expertControl == null && vpn.action != VpnAction.CONNECT
    val mode = controller.liveSession.runningMode() ?: controller.modes.effectiveMode(selected)
    val proxyMode = mode == RunMode.PROXY
    val changeMode = if (active && mode != controller.modes.effectiveMode(selected)) controller.modes.offerModeApply() else null
    val holding = evidence.tried != null
    val group = saved.groups.firstOrNull { it.id == selected.groupId }
    val member = if (expertControl == null &&
        tunnel.status == TunnelStatus.RUNNING &&
        group != null &&
        group.id == saved.selectedFolderId
    ) {
        saved.profiles.firstOrNull { it.id == runningProfileId && it.groupId == group.id } ?: selected
    } else {
        selected
    }
    val currentProbe = connection.probes[member.id]?.takeUnless {
        vpn == VpnStatus.WAITING_NETWORK ||
            it.liveAttempt != null &&
            it.liveAttempt != tunnel.attemptId
    }
    val endpoint = currentProbe?.endpointObservation()
    val failed = vpn == VpnStatus.FAILED
    val changed = evidence.replacement?.takeIf {
        expertControl == null && tunnel.status == TunnelStatus.RUNNING && it.profileId == runningProfileId
    }
}
