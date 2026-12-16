package app.lernet.desktop

import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.engine.RunMode

internal class DesktopModes(private val liveSession: DesktopSession, private val changes: DesktopSwitch) {
    private val shelf = liveSession.shelf
    private val state = liveSession.state
    private val connectLock = liveSession.lock

    fun setMode(mode: RunMode) = switchMode(null, mode)
    fun effectiveMode(profile: StoredProfile? = null) = liveSession.effectiveMode(profile)

    fun switchMode(profile: StoredProfile?, mode: RunMode) {
        shelf.change { it.withMode(profile, mode) }
    }

    /** Persist the requested VPN mode before UAC starts a second process. */
    fun prepareVpnElevation(profile: StoredProfile?): Boolean = synchronized(connectLock) {
        shelf.change { it.withMode(profile, RunMode.FULL_VPN) }
    }

    private fun StoredState.withMode(profile: StoredProfile?, mode: RunMode): StoredState =
        if (profile?.modeOverride != null && !SubscriptionFolders.owned(profile.subscriptionUrl)) {
            copy(
                profiles = profiles.map {
                    if (it.id == profile.id) it.copy(modeOverride = mode.name) else it
                }
            )
        } else {
            copy(mode = mode.name)
        }

    fun clearModeOverride(expected: StoredProfile): Boolean = synchronized(shelf) {
        val saved = state.value.saved
        if (expected.modeOverride == null || SubscriptionFolders.owned(expected.subscriptionUrl)) return false
        if (saved.selectedProfileId != expected.id || saved.profiles.firstOrNull { it.id == expected.id } != expected) {
            shelf.showMessage("Кассета изменилась. Проверьте её режим ещё раз.")
            return false
        }
        return shelf.change { current ->
            current.copy(
                profiles = current.profiles.map {
                    if (it.id == expected.id) it.copy(modeOverride = null) else it
                }
            )
        }
    }

    internal fun offerModeApply(): WindowsModeApply? = synchronized(connectLock) {
        val source = liveSession.active ?: return null
        val saved = state.value.saved
        val profile = saved.profiles.firstOrNull { it.id == source.profileId } ?: return null
        WindowsModeApply(source, saved, effectiveMode(profile)).takeIf { it.ready && changes.restartAllowed(it) }
    }

    internal fun applyMode(offer: WindowsModeApply) = changes.apply(offer)
}
