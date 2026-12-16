package app.lernet.ui.home

import android.content.Context
import app.lernet.LibraryIssue
import app.lernet.LibraryMonitor
import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.repo.RouteOwners
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionState
import app.lernet.engine.compile.LocalListeners
import app.lernet.settings.AppSettings
import app.lernet.ui.routes.androidInactiveRuleIds
import app.lernet.vpn.expert.AndroidVpnLockdown
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private data class VisibleLibrary(
    val settings: AppSettings,
    val profiles: List<Profile>,
    val groups: List<Group>,
    val active: Profile?,
    val skippedRules: List<String>,
    val loading: Boolean,
    val issue: LibraryIssue?,
    val personalRules: Map<String, List<RuleNodeRecord>>,
    val routeInventory: List<RuleNodeRecord>,
)

internal class HomeProjection(
    private val appContext: Context,
    private val monitor: LibraryMonitor,
    private val controller: ConnectionController,
    private val overlay: MutableStateFlow<HomeOverlay>,
    scope: CoroutineScope,
) {
    init {
        scope.launch {
            controller.snapshot
                .map { Triple(it.state, it.activeProfileId, it.tried) }
                .distinctUntilChanged()
                .collectLatest { (connectionState, _, tried) ->
                    val report = if (connectionState == ConnectionState.CONNECTED || tried != null) {
                        AndroidVpnLockdown.read()
                    } else {
                        AndroidVpnLockdown.UNKNOWN
                    }
                    overlay.update { it.copy(lockdown = report, notificationsEnabled = NotificationHint.enabled(appContext)) }
                    // The controller already checks the live path on startup. A second request here
                    // would spend another handshake and double-count the first successful check.
                }
        }
    }

    // A traffic sample must not rescan all profiles or reuse stale route warnings.
    private val library = combine(monitor.preferences, monitor.inventory) { preferences, inventory ->
        val loading = preferences.latest == null || inventory.latest == null
        val issue = when {
            inventory.failed -> inventory.failure
            preferences.failed -> preferences.failure
            !loading && (preferences.pending || inventory.pending) -> LibraryIssue.RETRYING
            else -> null
        }
        val settings = preferences.latest ?: AppSettings()
        val profiles = inventory.latest?.profiles.orEmpty()
        val groups = inventory.latest?.groups.orEmpty()
        val rules = inventory.latest?.rules.orEmpty()
        val byId = profiles.associateBy { it.id }
        val directory = settings.selectedFolderId?.let { id -> groups.firstOrNull { it.id == id } }
        val active = if (settings.selectedFolderId == null) {
            byId[settings.activeProfileId] ?: profiles.firstOrNull()
        } else {
            directory?.profileIds?.let { ids ->
                byId[settings.activeProfileId]?.takeIf { it.id in ids } ?: ids.firstNotNullOfOrNull(byId::get)
            }
        }
        val owner = active?.let { profile ->
            (directory ?: groups.firstOrNull { profile.id in it.profileIds })?.let { RouteOwners.group(it.id) } ?: profile.id
        }
        val nodes = rules.filter { it.profileId == owner }
        val inactive = androidInactiveRuleIds(nodes)
        val skipped = nodes.filter { it.id in inactive && it.parentId !in inactive }.map { it.title.ifBlank { "без названия" } }
        VisibleLibrary(
            settings, profiles, groups, active, skipped, loading, issue,
            rules.filter { it.profileId in byId }.groupBy { it.profileId }, rules
        )
    }.flowOn(Dispatchers.Default)

    val state: StateFlow<HomeUiState> = combine(controller.snapshot, library, overlay) { snapshot, saved, extra ->
        val settings = saved.settings
        HomeUiState(
            snapshot = snapshot,
            settings = settings,
            profiles = saved.profiles,
            groups = saved.groups,
            activeProfile = saved.active,
            engineAvailable = controller.engineAvailable,
            loading = saved.loading,
            libraryIssue = saved.issue,
            personalRules = saved.personalRules,
            routeInventory = saved.routeInventory,
            intentEpoch = controller.intentEpoch,
            review = extra.review,
            offerLastLogs = extra.offerLastLogs,
            probes = extra.probes.withLiveReading(snapshot),
            reportedLockdown = extra.lockdown ?: AndroidVpnLockdown.UNKNOWN,
            showLockdownHint = LockdownHint.visible(snapshot, settings.lockdownHintDismissed, extra.lockdown),
            showNotificationHint = NotificationHint.visible(snapshot, settings.notificationHintDismissed, extra.notificationsEnabled),
            proxyAccess = LocalListeners.userProxy(snapshot.compiledJson),
            skippedRules = saved.skippedRules,
        )
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), HomeUiState())
}
