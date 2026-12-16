package app.lernet.ui.home

import app.lernet.LibraryIssue
import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.repo.LibrarySnapshot
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.RunMode
import app.lernet.engine.policy.SessionSource
import app.lernet.settings.AppSettings
import app.lernet.vpn.expert.AndroidVpnLockdown

data class HomeUiState(
    val snapshot: ConnectionSnapshot = ConnectionSnapshot.idle(),
    val settings: AppSettings = AppSettings(),
    val profiles: List<Profile> = emptyList(),
    val groups: List<Group> = emptyList(),
    val activeProfile: Profile? = null,
    val engineAvailable: Boolean = false,
    val loading: Boolean = true,
    val libraryIssue: LibraryIssue? = null,
    val review: HomeReview? = null,
    val offerLastLogs: Boolean = false,
    val probes: Map<String, ProfileProbe> = emptyMap(),
    val showLockdownHint: Boolean = false,
    val reportedLockdown: AndroidVpnLockdown = AndroidVpnLockdown.UNKNOWN,
    /** Notifications are off: the user would not see that VPN stopped or asks for attention. */
    val showNotificationHint: Boolean = false,
    /** Proxy mode: address, login and password the user needs in other apps. */
    val proxyAccess: LocalProxyAccess? = null,
    /** Rules of the active profile that are skipped on Android, with the condition that cannot work here. */
    val skippedRules: List<String> = emptyList(),
    val personalRules: Map<String, List<RuleNodeRecord>> = emptyMap(),
    private val routeInventory: List<RuleNodeRecord> = emptyList(),
    /** Captured only for a new, explicit diagnostic connection. */
    val intentEpoch: Long = 0L,
) {
    internal val inventory get() = LibrarySnapshot(profiles, groups, routeInventory)
    override fun toString(): String = "HomeUiState(loading=$loading, profiles=${profiles.size})"

    val currentSourceName: String? get() = groups.firstOrNull { it.id == settings.selectedFolderId }?.name ?: activeProfile?.name
    val nextSourceName: String? get() = review?.target?.let { it.folder?.name ?: it.profile.name }
    val effectiveMode: RunMode get() = RunMode.resolve(activeProfile?.modeOverride, settings.mode)
}

/** Identity binds the buttons to the exact resolved member, even if a new question looks the same. */
class HomeReview internal constructor(
    internal val target: HomeActivation,
    internal val purpose: Purpose,
    internal val installed: SessionSource? = null,
) {
    internal enum class Purpose { START, SWITCH, MODE }
}

internal data class HomeOverlay(
    val review: HomeReview? = null,
    val offerLastLogs: Boolean = false,
    val probes: Map<String, ProfileProbe> = emptyMap(),
    val probeTargets: Map<String, Profile> = emptyMap(),
    /** Null until the running VPN service has been asked. */
    val lockdown: AndroidVpnLockdown? = null,
    /** Null until checked; false when Android does not show LerNET notifications. */
    val notificationsEnabled: Boolean? = null,
) {
    override fun toString() = "HomeOverlay(offerLastLogs=$offerLastLogs, probes=${probes.size})"
}
