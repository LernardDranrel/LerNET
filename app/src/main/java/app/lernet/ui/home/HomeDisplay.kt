package app.lernet.ui.home

import app.lernet.config.model.Group
import app.lernet.config.repo.RouteOwners
import app.lernet.engine.ConnectionState
import app.lernet.engine.RunMode
import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.policy.VpnStatus
import app.lernet.ui.controls.ConsoleLink
import app.lernet.ui.controls.ExpertControl

/** One rendering of the selected source. Only an installed launch determines the current mode and exit. */
internal class HomeDisplay(val state: HomeUiState, val expertControl: ExpertControl?) {
    val snapshot = state.snapshot
    val vpn = snapshot.vpnStatus
    val attempts = snapshot.tried.takeUnless { vpn == VpnStatus.RESERVE_WAIT }
    val liveMode = if (isSessionActive(snapshot.state) || snapshot.tried != null) snapshot.mode else state.effectiveMode
    val selectedFolder = state.groups.firstOrNull { it.id == state.settings.selectedFolderId }
    val path = state.selectedPathEvidence()
    val emptyFolder = selectedFolder?.takeIf { it.subscriptionUrl == null && state.activeProfile == null }
    val firstProfile = (state.profiles.isEmpty() || emptyFolder != null) && vpn.action == VpnAction.CONNECT
    val owner = homeRouteOwnerId(state)
    val cassette = state.profiles.firstOrNull { it.id == path.profileId } ?: state.activeProfile
    val partial = vpn == VpnStatus.ONLINE && snapshot.reportedChannel == ChannelHealth.PIPE_SILENT
    val waits = snapshot.liveReplies?.takeIf { partial && it.delayed > 0 }
    val showLink = expertControl == null && attempts == null && state.profiles.isNotEmpty()
    val showProxy = expertControl == null && snapshot.state == ConnectionState.CONNECTED && liveMode == RunMode.PROXY
    val canChangeMode = expertControl == null && !snapshot.waitingForNetwork
    val changedMode = canChangeMode && liveMode != state.effectiveMode && snapshot.state == ConnectionState.CONNECTED
}

internal fun homeRouteOwnerId(state: HomeUiState): String? {
    val profileId = (if (isSessionActive(state.snapshot.state)) state.snapshot.activeProfileId else null)
        ?.takeIf { activeId -> state.profiles.any { it.id == activeId } }
        ?: state.activeProfile?.id
        ?: return null
    return state.groups.firstOrNull { profileId in it.profileIds }
        ?.let { RouteOwners.group(it.id) }
        ?: profileId
}

internal class HeroReading(
    val vpn: VpnStatus,
    val status: String,
    val runningSinceEpochMs: Long? = null,
    val connectionHint: String? = null,
    val link: ConsoleLink? = null,
    val delayed: Boolean = false,
)

internal class MountedProfile(
    val name: String?,
    val group: Group?,
    val empty: Boolean,
    val proxyMode: Boolean = false,
    val sourceId: String = name.orEmpty(),
    val folderSource: Boolean = false,
    val assignedCountry: String? = null,
    val outboundJson: String? = null,
    val folderName: String? = group?.name,
)
