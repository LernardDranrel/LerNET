package app.lernet.desktop

import app.lernet.engine.RunMode
import app.lernet.engine.policy.SessionSource

/** The member shown to the user stays fixed even if the preferred folder order changes meanwhile. */
internal class WindowsSelection(
    val before: StoredState,
    val generation: Long,
    val profile: StoredProfile,
    val folder: StoredGroup?,
    val active: Boolean,
    val attempt: Long,
    val installed: SessionSource,
) {
    val target = SessionSource(profile.id, folder?.id, folder?.connection?.boost?.enabled == true)
    val restart = active && installed.needsRestartFor(target)
    val updated = before.copy(selectedProfileId = profile.id, selectedFolderId = folder?.id)
    val mode = DesktopRunMode.effective(profile.modeOverride ?: before.mode, WindowsElevation.isElevated)
    val needsElevation = (profile.modeOverride ?: before.mode) == RunMode.FULL_VPN.name && mode == RunMode.PROXY

    /** The member chosen from a folder can have a different mode from the cassette on the console. */
    val needsStartReview = needsElevation ||
        folder != null &&
        (mode == RunMode.FULL_VPN) != DesktopStartup.needsElevation(before, elevated = false)

    fun current(saved: StoredState, ticket: Long, tunnel: TunnelSnapshot, wanted: Boolean) =
        ticket == generation &&
            before == saved &&
            tunnel.attemptId == attempt &&
            wanted == active &&
            tunnel.status != TunnelStatus.STOPPING &&
            tunnel.failure != TunnelFailure.STOP_UNCONFIRMED &&
            mode == DesktopRunMode.effective(profile.modeOverride ?: saved.mode, WindowsElevation.isElevated)
}

/** A save does not itself authorize a stop. A restart is tied to the exact launch and saved revision. */
internal sealed interface WindowsRestart {
    val source: WindowsSimpleConnection
    val saved: StoredState
    val ready: Boolean
    val generation get() = source.intentGeneration

    fun canApply(
        current: WindowsSimpleConnection?,
        launch: WindowsLaunchSnapshot?,
        generation: Long,
        wanted: Boolean,
        state: StoredState
    ) =
        ready && current === source && source.launch === launch && generation == this.generation && wanted && saved == state
}

internal class WindowsModeApply(
    override val source: WindowsSimpleConnection,
    override val saved: StoredState,
    val mode: RunMode,
) : WindowsRestart {
    override val ready = source.mode != mode && source.profileId == saved.selectedProfileId
}

internal class WindowsFolderApply(
    override val source: WindowsSimpleConnection,
    override val saved: StoredState,
    folderId: String,
) : WindowsRestart {
    // The same selectors serve local proxy and VPN. restartAllowed checks the exact active mode again.
    override val ready = source.profileId == saved.selectedProfileId &&
        saved.selectedFolderId == folderId &&
        sameEndpoint(folderId)

    private fun sameEndpoint(folderId: String): Boolean {
        val previous = source.desiredSnapshot
        val active = previous.profiles.singleOrNull { it.id == source.profileId } ?: return false
        val next = saved.profiles.singleOrNull { it.id == source.profileId && it.groupId == folderId } ?: return false
        val endpoint = active.outbounds.singleOrNull { it.id == active.selectedOutboundId } ?: return false
        return endpoint.id == next.selectedOutboundId &&
            endpoint in next.outbounds &&
            active.dnsJson == next.dnsJson &&
            active.dnsPolicy == next.dnsPolicy
    }
}
