package app.lernet.ui.home

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lernet.LerNetApp
import app.lernet.LibraryIssue
import app.lernet.LibraryMonitor
import app.lernet.R
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.FolderRemoval
import app.lernet.config.model.Group
import app.lernet.config.model.GroupLayout
import app.lernet.config.model.LibraryLabels
import app.lernet.config.model.Profile
import app.lernet.config.net.AppTraffic
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.redact.DiagEvent
import app.lernet.config.redact.DiagKind
import app.lernet.config.redact.DiagnosticJournal
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.repo.EditorConflictException
import app.lernet.config.repo.LibrarySnapshot
import app.lernet.config.repo.ProfileRemoval
import app.lernet.config.repo.RouteOwners
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.engine.AppliedRoutes
import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.EngineCleanup
import app.lernet.engine.FailoverBanner
import app.lernet.engine.RunMode
import app.lernet.engine.SimpleModeOrigin
import app.lernet.engine.applyFolderSelection
import app.lernet.engine.compile.LocalListeners
import app.lernet.engine.log.CrashTrail
import app.lernet.engine.net.OutboundEndpoint
import app.lernet.engine.net.ProbeTransport
import app.lernet.engine.net.TunnelFirstBackupProbe
import app.lernet.engine.pathOrigin
import app.lernet.engine.policy.BackupRotation
import app.lernet.engine.policy.HandshakeKey
import app.lernet.engine.policy.LinkCheck
import app.lernet.engine.policy.QuickAttempt
import app.lernet.engine.policy.QuickModeGate
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.QuickSwitch
import app.lernet.engine.policy.SessionSource
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.redact.LerNetLog
import app.lernet.engine.text.UserText
import app.lernet.settings.AppSettings
import app.lernet.settings.SettingsStore
import app.lernet.subscription.SubscriptionAutoRefresh
import app.lernet.subscription.mountedProfiles
import app.lernet.ui.expert.ExpertCoordinator
import app.lernet.ui.expert.ExpertExportOffer
import app.lernet.ui.importcfg.ArchiveStage
import app.lernet.ui.importcfg.importInto
import app.lernet.ui.importcfg.readLocalArchive
import app.lernet.ui.isPickedDocument
import app.lernet.ui.routes.androidInactiveRuleIds
import app.lernet.vpn.AlwaysOnOffer
import app.lernet.vpn.AndroidProtectedDialer
import app.lernet.vpn.expert.AndroidVpnLockdown
import app.lernet.vpn.expert.ExpertVpnSession
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException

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

data class ProfileProbe(
    val running: Boolean = false,
    val tcpMs: Long? = null,
    /** Null until the endpoint was actually checked (a skipped or cancelled attempt has no result). */
    val reachable: Boolean? = null,
    val tunnelMs: Long? = null,
    val tunnelChecked: Boolean = false,
    val requestId: Long = 0,
    /** The server was reached through the running VPN, not from this network directly. */
    val throughTunnel: Boolean = false,
    /** The check waits for the handshake budget; time left, shown instead of a silent spinner. */
    val budgetWaitMs: Long? = null,
    val measuredAt: Long? = null,
    val diagnostic: Boolean = false,
    val interrupted: Boolean = false,
    val httpStatus: Int? = null,
    /** A manual reading is usable on its own native launch only, even when timestamps tie. */
    val liveGeneration: Long? = null,
)

/** Reuse the controller's single startup measurement and keep newer explicit checks visible. */
internal fun Map<String, ProfileProbe>.withLiveReading(snapshot: ConnectionSnapshot): Map<String, ProfileProbe> {
    val id = snapshot.activeProfileId ?: return this
    if (snapshot.state != ConnectionState.CONNECTED) return this
    val current = get(id)?.takeIf { it.liveGeneration == snapshot.counterGeneration }
    if (current?.running == true) return this
    val latest = snapshot.tunnelMeasuredAt
    if (current?.diagnostic != true &&
        current?.measuredAt != null &&
        current.measuredAt >= (snapshot.runningSinceEpochMs ?: 0L) &&
        current.measuredAt >= (latest ?: 0L)
    ) {
        return this
    }
    if (latest == null) return if (current?.interrupted == true) this else this - id
    return this + (
        id to ProfileProbe(
            tcpMs = snapshot.serverTcpMs, reachable = snapshot.serverTcpMs?.let { true },
            tunnelMs = snapshot.tunnelLatencyMs, tunnelChecked = true, measuredAt = latest, httpStatus = snapshot.tunnelHttpStatus,
            liveGeneration = snapshot.counterGeneration,
        )
        )
}

sealed class HomeIntent {
    // Input may contain a private link, a document URI or a complete configuration.
    final override fun toString(): String = "HomeIntent(${javaClass.simpleName})"

    data object ToggleConnect : HomeIntent()
    data object Disconnect : HomeIntent()
    data class StopSession(val origin: SimpleModeOrigin) : HomeIntent()

    data object RequestModeApply : HomeIntent()

    data class SelectProfile(val id: String) : HomeIntent()
    data class SelectFolder(val id: String) : HomeIntent()
    class ChooseBoostFolder(
        val shown: HomeUiState,
        val id: String,
        val autoSwap: Boolean,
        val policy: FolderConnection,
    ) : HomeIntent()
    class SetFolderConnection(
        val shown: HomeUiState,
        val id: String,
        val autoSwap: Boolean,
        val policy: FolderConnection,
        val reconnect: Boolean = false,
    ) : HomeIntent()

    class AnswerReview(val review: HomeReview, val accepted: Boolean) : HomeIntent()

    data class DismissBanner(val banner: FailoverBanner) : HomeIntent()

    class DeleteProfile(val target: ProfileRemoval) : HomeIntent()

    class DuplicateProfile(val reviewed: Profile) : HomeIntent()

    data class RenameProfile(val id: String, val name: String) : HomeIntent()

    data class CreateGroup(val name: String) : HomeIntent()

    data class RenameGroup(val id: String, val name: String) : HomeIntent()

    class DeleteGroup(val target: FolderRemoval) : HomeIntent()

    data class RefreshSubscription(val url: String) : HomeIntent()

    data class SetGroupAutoFailover(val id: String, val enabled: Boolean) : HomeIntent()

    data class MoveProfile(val id: String, val groupId: String?, val index: Int) : HomeIntent()

    data class MoveGroup(val id: String, val index: Int) : HomeIntent()

    data class ReorderUngrouped(val id: String, val beforeId: String) : HomeIntent()

    data class ProbeProfiles(val ids: List<String>) : HomeIntent()

    /** No private configuration in toString or a saveable Bundle. */
    class ProbeProfileFull(
        val profile: Profile,
        private val origin: AppSettings,
        private val epoch: Long,
        private val network: Long,
    ) : HomeIntent() {
        internal fun current(ticket: Long, snapshot: ConnectionSnapshot, cassette: Profile?, settings: AppSettings?) =
            ticket == epoch &&
                snapshot.networkGeneration == network &&
                snapshot.cleanup == EngineCleanup.NONE &&
                !isSessionActive(snapshot.state) &&
                profile == cassette &&
                settings != null &&
                settings.activeProfileId == origin.activeProfileId &&
                settings.selectedFolderId == origin.selectedFolderId &&
                settings.engineDefaults == origin.engineDefaults &&
                settings.healthUrl == origin.healthUrl
    }

    data object DismissLastLogs : HomeIntent()

    data object DismissLockdownHint : HomeIntent()

    data object DismissNotificationHint : HomeIntent()
}

sealed class HomeEvent {
    data object RequestVpnPermission : HomeEvent()
    data object RequestQuickVpnPermission : HomeEvent()

    /** Android 13+: offer the notification permission once, before the first connection. */
    data object RequestNotificationPermission : HomeEvent()
}

internal class LibraryUndoOffer(
    val message: String,
    internal val changingOwners: Set<String>,
    internal val restore: suspend () -> Boolean,
)

private data class HomeLibrary(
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

/** Identity binds the buttons to the exact resolved member, even if a new question looks the same. */
class HomeReview internal constructor(
    internal val target: HomeActivation,
    internal val purpose: Purpose,
    internal val installed: SessionSource? = null,
) {
    internal enum class Purpose { START, SWITCH, MODE }
}

private data class HomeOverlay(
    val review: HomeReview? = null,
    val offerLastLogs: Boolean = false,
    val probes: Map<String, ProfileProbe> = emptyMap(),
    val probeTargets: Map<String, Profile> = emptyMap(),
    /** Null until the running VPN service has been asked. */
    val lockdown: AndroidVpnLockdown? = null,
    /** Null until checked; false when Android does not show LerNET notifications. */
    val notificationsEnabled: Boolean? = null,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
    private val repository: ConfigRepository,
    private val settingsStore: SettingsStore,
    private val controller: ConnectionController,
    private val expertCoordinator: ExpertCoordinator,
    private val subscriptions: SubscriptionAutoRefresh,
    private val monitor: LibraryMonitor,
) : ViewModel() {
    val boostRuntime get() = controller.boostRuntime
    val siteRows get() = controller.liveFeed.journal
    val sessionTrail get() = controller.sessionTrail
    val subscriptionApproval get() = subscriptions.approval
    val subscriptionNotices get() = subscriptions.notices
    fun subscriptionEntry(url: String) = subscriptions.entry(url)
    suspend fun scheduleSubscription(url: String, hours: Int?) = subscriptions.schedule(url, hours)
    suspend fun waitForSubscriptionConnection(url: String, enabled: Boolean) = subscriptions.waitForConnection(url, enabled)
    val pathReading get() = controller.pathReading
    fun checkPathNow() = controller.checkPathNow()
    fun siteContext() = controller.siteContext()
    fun siteExitNames() = controller.siteExitNames(state.value.profiles)
    suspend fun siteProbeSession() = controller.siteProbeSession { state.value.profiles }
    private val permissions = HomePermissions()
    val events = permissions.requests
    private val changingSource get() = (appContext as LerNetApp).changingSource

    // A cold notification tap can finish before the first composition subscribes.
    private val notices = Channel<String>(capacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val transferMessages = notices.receiveAsFlow()

    private val exportPicker = LibraryExportPicker()

    internal fun offerExport(groupId: String?, visible: HomeUiState): LibraryExportOffer? =
        LibraryExportOffer.capture(groupId, visible, monitor.inventory.value.latest, expertCoordinator.state.value)
            .also { if (it == null) notices.trySend(ArchiveOptions.CHANGED) }

    internal fun beginExport(
        offer: LibraryExportOffer,
        options: ArchiveOptions,
        launch: (String) -> Unit,
    ) {
        if (!exportPicker.launch(offer, options, launch)) {
            notices.trySend(appContext.getString(R.string.expert_picker_missing))
        }
    }

    internal fun finishExport(uri: Uri?) {
        val approval = exportPicker.take()
        if (uri == null) return
        viewModelScope.launch {
            if (approval == null) {
                notices.send(appContext.getString(R.string.expert_archive_stale))
                return@launch
            }
            try {
                withContext(Dispatchers.IO) {
                    val raw = approval.offer.encode(
                        approval.options, repository, settingsStore.settings.first(),
                        expertCoordinator::workspaceForExport
                    )
                    check(uri.isPickedDocument())
                    val stream = appContext.contentResolver.openOutputStream(uri, "wt") ?: error("Нет доступа к файлу")
                    stream.bufferedWriter(Charsets.UTF_8).use { it.write(raw) }
                }
                notices.send("Архив LerNET сохранён")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                notices.send(UserText.withReason("Экспорт не выполнен", error))
            }
        }
    }

    private val stage = MutableStateFlow<ArchiveStage?>(null)
    internal val archive: StateFlow<ArchiveStage?> = stage
    private var readingArchive: Job? = null

    fun importTransfer(uri: Uri, expert: Boolean = false) {
        val reading = ArchiveStage.Reading()
        if (!stage.compareAndSet(null, reading)) return
        val approval = if (expert) ExpertExportOffer(expertCoordinator.state.value) else null
        readingArchive = viewModelScope.launch {
            try {
                val review = withContext(Dispatchers.IO) { repository.reviewTransfer(appContext.readLocalArchive(uri)) }
                stage.compareAndSet(reading, ArchiveStage.Reviewing(review, expert, approval))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (stage.compareAndSet(reading, null)) archiveFailed(failure)
            }
        }
    }

    internal fun dismissArchive(offer: ArchiveStage) {
        if (offer == ArchiveStage.Saving) return
        val job = readingArchive
        if (stage.compareAndSet(offer, null) && offer is ArchiveStage.Reading) job?.cancel()
    }

    internal fun acceptArchive(offer: ArchiveStage.Reviewing, subscriptions: Boolean, replace: Boolean) {
        if (offer.review.empty || (replace && !offer.expert) || !stage.compareAndSet(offer, ArchiveStage.Saving)) return
        viewModelScope.launch {
            try {
                val review = offer.review
                val notice = libraryWrites.withLock {
                    val saved = withContext(Dispatchers.IO) {
                        review.importInto(
                            repository, settingsStore, expertCoordinator, subscriptions, offer.expert, replace, offer.approval
                        )
                    }
                    if (replace) {
                        offered.value = null
                        copied.value = null
                    }
                    saved
                }
                notices.send(
                    notice ?: if (review.workspace || offer.expert) {
                        appContext.getString(R.string.expert_import_saved)
                    } else {
                        appContext.getString(R.string.archive_counts, review.folders, review.profiles, review.rules)
                    }
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                archiveFailed(failure)
            } finally {
                stage.value = null
            }
        }
    }

    private suspend fun archiveFailed(failure: Exception) {
        LerNetLog.w(
            "import",
            DiagnosticJournal.wire(
                DiagEvent.IMPORT_RESULT, DiagKind.EDGE,
                "outcome" to "fail", "code" to failure.javaClass.simpleName
            )
        )
        val generic = appContext.getString(R.string.expert_import_invalid)
        notices.send(
            if (failure is SerializationException) {
                generic
            } else {
                UserText.of(failure, generic)
            }
        )
    }
    private val overlay = MutableStateFlow(
        HomeOverlay(offerLastLogs = (appContext as LerNetApp).logStore.offerBanner),
    )
    private val probeRequestIds = AtomicLong()
    private val probeQueue = Mutex()
    private val libraryWrites get() = (appContext as LerNetApp).libraryWrites
    private val offered = MutableStateFlow<LibraryUndoOffer?>(null)
    internal val libraryUndo: StateFlow<LibraryUndoOffer?> = offered
    private val copied = MutableStateFlow<String?>(null)
    internal val libraryCopy: StateFlow<String?> = copied
    internal fun consumeCopy(id: String) = copied.compareAndSet(id, null)

    init {
        viewModelScope.launch {
            // A tap on the always-on offer: connect to the last profile unless already connected.
            AlwaysOnOffer.connectRequested.collect { requested ->
                if (requested && AlwaysOnOffer.consume() && !isSessionActive(controller.snapshot.value.state)) {
                    requestConnection(fromOffer = true)
                }
            }
        }
        viewModelScope.launch {
            controller.snapshot.map { it.networkGeneration }.distinctUntilChanged().drop(1).collect {
                overlay.update { old -> old.copy(probes = emptyMap(), probeTargets = emptyMap()) }
            }
        }
        // A subscription refresh can reuse the same id with a different server. Revoke both
        // completed readings and queued checks, even when the previous cassette is later restored.
        viewModelScope.launch {
            monitor.inventory.map { it.latest?.profiles }.distinctUntilChanged().collect { rows ->
                if (rows == null || overlay.value.probeTargets.isEmpty()) return@collect
                val indexed = rows.associateBy { it.id }
                overlay.update { old ->
                    val retired = old.probeTargets.filter { (id, original) -> !original.sameProbeTarget(indexed[id]) }.keys
                    if (retired.isEmpty()) {
                        old
                    } else {
                        old.copy(
                            probes = old.probes - retired, probeTargets = old.probeTargets - retired
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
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
        viewModelScope.launch {
            val legacy = monitor.savedSettings.first()
            if (legacy.failoverEnabled && legacy.failoverGroupId != null) {
                try {
                    monitor.inventory.first { it.current != null }
                    libraryWrites.withLock {
                        repository.setGroupAutoFailover(legacy.failoverGroupId, true)
                        settingsStore.setFailover(false, null)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    LerNetLog.w("LerNet.Library", "cannot migrate failover (${failure.javaClass.simpleName})")
                }
            }
        }
    }

    internal val recovery by lazy {
        LibraryRecovery(viewModelScope, libraryWrites, { monitor.inventory.value }) { uri ->
            val file = appContext.getDatabasePath(LerNetDatabase.FILE_NAME)
            require(uri.isPickedDocument())
            checkNotNull(appContext.contentResolver.openOutputStream(uri, "wt")).use { stream ->
                writeLibraryRecovery(file, stream)
            }
        }
    }

    fun retryLibrary() = monitor.retry()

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
        HomeLibrary(
            settings, profiles, groups, active, skipped, loading, issue,
            rules.filter { it.profileId in byId }.groupBy { it.profileId }, rules
        )
    }.flowOn(Dispatchers.Default)

    val state: StateFlow<HomeUiState> = combine(controller.snapshot, library, overlay) { snapshot, saved, extra ->
        val (settings, profiles, groups, active) = saved
        HomeUiState(
            snapshot = snapshot,
            settings = settings,
            profiles = profiles,
            groups = groups,
            activeProfile = active,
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
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    fun refreshHop() {
        val current = state.value
        if (current.snapshot.state in setOf(ConnectionState.CONNECTING, ConnectionState.CONNECTED, ConnectionState.RECONNECTING)) {
            controller.refreshHop()
        } else {
            current.activeProfile?.selectedOutbound()?.singBoxJson
                ?.let(OutboundEndpoint::parse)
                ?.let(controller::previewHop)
        }
    }

    fun cancelHop() = controller.cancelHop()

    fun onIntent(intent: HomeIntent) {
        if (intent == HomeIntent.RequestModeApply ||
            intent is HomeIntent.SelectProfile ||
            intent is HomeIntent.SelectFolder ||
            intent is HomeIntent.ChooseBoostFolder ||
            intent == HomeIntent.ToggleConnect ||
            intent == HomeIntent.Disconnect
        ) {
            expertCoordinator.noteSimpleModeIntent()
        }
        viewModelScope.launch {
            when (intent) {
                HomeIntent.ToggleConnect -> toggleConnect()
                HomeIntent.Disconnect -> disconnect()
                is HomeIntent.StopSession -> {
                    if (controller.disconnectIfCurrent(intent.origin, expertCoordinator::noteSimpleModeIntent)) {
                        (appContext as LerNetApp).logStore.markClean()
                    } else {
                        notices.send(appContext.getString(R.string.home_stop_changed))
                    }
                }
                HomeIntent.RequestModeApply -> requestModeApply()
                is HomeIntent.SelectProfile -> requestSelect(intent.id)
                is HomeIntent.SelectFolder -> {
                    val folder = state.value.groups.firstOrNull { it.id == intent.id } ?: return@launch
                    val member = folderMember(folder, state.value.profiles) ?: return@launch
                    requestSelect(member, folder.id)
                }
                is HomeIntent.SetFolderConnection -> saveFolder(intent)
                is HomeIntent.ChooseBoostFolder -> chooseBoostFolder(intent)
                is HomeIntent.AnswerReview -> answerReview(intent)
                is HomeIntent.DismissBanner -> controller.dismissBanner(intent.banner)
                is HomeIntent.DeleteProfile -> writeLibrary {
                    val target = intent.target
                    if (inUse(setOf(target.id))) {
                        notices.send(appContext.getString(R.string.library_cassette_active))
                        return@writeLibrary
                    }
                    val before = LibrarySource(settingsStore.settings.first())
                    val deleted = repository.deleteForUndo(target.id, target)
                    if (deleted == null) {
                        notices.send(appContext.getString(R.string.library_cassette_changed))
                        return@writeLibrary
                    }
                    offerUndo(appContext.getString(R.string.profile_deleted, deleted.name), before) { repository.undoDelete(deleted) }
                }
                is HomeIntent.DuplicateProfile -> writeLibrary {
                    val expected = intent.reviewed
                    val id = try {
                        withContext(Dispatchers.IO) { repository.duplicateProfile(expected.id, expected) }
                    } catch (_: EditorConflictException) {
                        notices.send(appContext.getString(R.string.profile_copy_changed))
                        return@writeLibrary
                    }
                    if (id == null) {
                        notices.send(appContext.getString(R.string.library_copy_failed))
                    } else {
                        copied.value = id
                    }
                }
                is HomeIntent.RenameProfile -> writeLibrary {
                    val name = intent.name.trim()
                    if (name.isNotEmpty()) {
                        repository.renameProfile(intent.id, name)
                    }
                }
                is HomeIntent.CreateGroup -> writeLibrary {
                    val name = intent.name.trim()
                    if (name.isNotEmpty()) repository.upsertGroup(name)
                }
                is HomeIntent.RenameGroup -> if (intent.name.isNotBlank()) {
                    writeLibrary {
                        repository.renameGroup(intent.id, intent.name)
                    }
                }
                is HomeIntent.DeleteGroup -> writeLibrary {
                    val target = intent.target
                    val ids = target.profileIds.toSet()
                    if (inUse(ids) || target.id in expertCoordinator.activeLibrary?.mountedFolders.orEmpty()) {
                        notices.send(
                            appContext.getString(
                                if (target.subscription) {
                                    R.string.library_subscription_active
                                } else {
                                    R.string.library_owner_active
                                }
                            )
                        )
                        return@writeLibrary
                    }
                    if (target.subscription) {
                        val result = subscriptions.removeLocked(target)
                        if (result.removed) offered.value = null
                        result.message?.let { notices.send(it) }
                        return@writeLibrary
                    }
                    val before = LibrarySource(settingsStore.settings.first())
                    val removed = repository.removeFolder(target)
                    if (removed == null) {
                        notices.send(appContext.getString(R.string.library_folder_changed))
                    } else if (removed.canUndo) {
                        offerUndo(appContext.getString(R.string.library_folder_deleted, removed.name), before, ids) {
                            repository.restoreFolder(removed)
                        }
                    }
                }
                is HomeIntent.RefreshSubscription -> {
                    val result = try {
                        subscriptions.refresh(intent.url)
                    } catch (
                        cancelled: CancellationException
                    ) {
                        throw cancelled
                    } catch (failure: Exception) {
                        UserText.of(failure, "Не удалось обновить подписку.")
                    }
                    notices.send(result)
                }
                is HomeIntent.SetGroupAutoFailover -> writeLibrary { repository.setGroupAutoFailover(intent.id, intent.enabled) }
                is HomeIntent.MoveProfile -> moveProfile(intent.id, intent.groupId, intent.index)
                is HomeIntent.MoveGroup -> writeLibrary {
                    val groups = repository.groups.first()
                    repository.reorderGroups(GroupLayout.moveGroup(groups, intent.id, intent.index).map { it.id })
                }
                is HomeIntent.ReorderUngrouped -> moveProfile(intent.id, null, 0, intent.beforeId)
                is HomeIntent.ProbeProfiles -> probeProfiles(intent.ids)
                is HomeIntent.ProbeProfileFull -> probeProfiles(listOf(intent.profile.id), intent)
                HomeIntent.DismissLastLogs -> {
                    (appContext as LerNetApp).logStore.clearPending()
                    overlay.update { it.copy(offerLastLogs = false) }
                }
                HomeIntent.DismissLockdownHint -> settingsStore.dismissLockdownHint()
                HomeIntent.DismissNotificationHint -> settingsStore.dismissNotificationHint()
            }
        }
    }

    /**
     * Waits until the handshake budget allows one more connection ([key]'s server, or the active one
     * when null) and takes it. Meanwhile the row of [id] shows how long, refreshed every second.
     * False when a newer check of the same row replaced this one (nothing is taken then).
     */
    private suspend fun awaitBudget(
        id: String,
        requestId: Long,
        key: HandshakeKey?,
        current: () -> Boolean,
    ): Boolean {
        fun show(waitMs: Long?) = overlay.update { old ->
            val probe = old.probes[id]
            if (probe?.requestId == requestId) old.copy(probes = old.probes + (id to probe.copy(budgetWaitMs = waitMs))) else old
        }
        while (key != null && current() && !controller.takeBudget(key)) {
            val wait = controller.budgetWaitMs(key)
            show(wait)
            delay(wait.coerceIn(200L, 1_000L))
        }
        show(null)
        return current()
    }

    /**
     * «Проверить» for a config that is not the running one. Always dials that server directly
     * (outside the live tunnel): a ride on the active tunnel would not say anything about the backup.
     * Null when a newer check replaced this one while it waited for the budget.
     */
    private suspend fun checkServer(
        probe: TunnelFirstBackupProbe,
        endpoint: OutboundEndpoint,
        outboundJson: String?,
        connected: Boolean,
        id: String,
        requestId: Long,
        current: () -> Boolean,
    ): ProfileProbe? {
        val route = AppTraffic.route as? AppTraffic.Route.Through
        val access = route?.access?.takeIf { connected }
        val key = HandshakeKey.fromOutboundJson(outboundJson)
        if (!awaitBudget(id, requestId, key, current)) return null
        val result = probe.check(endpoint, access, userAsked = true)
        return ProfileProbe(tcpMs = result?.latencyMs, reachable = result?.ok, throughTunnel = result?.throughTunnel == true)
    }

    private suspend fun probeProfiles(ids: List<String>, full: HomeIntent.ProbeProfileFull? = null) {
        val intensity = if (full == null) {
            LinkCheck.Intensity.GENTLE
        } else {
            LinkCheck.Intensity.FULL
        }
        fun approved() = full == null ||
            (
                !ExpertVpnSession.isOwned &&
                    full.current(
                        controller.intentEpoch, controller.snapshot.value,
                        monitor.inventory.value.current?.profiles?.firstOrNull { it.id == full.profile.id },
                        monitor.preferences.value.current
                    )
                )
        if (!approved()) return changed()
        val snapshot = controller.snapshot.value
        val origin = snapshot.pathOrigin(controller.intentEpoch)
        val binding = AppTraffic.bind()
        val connected = snapshot.state == ConnectionState.CONNECTED
        val liveId = snapshot.activeProfileId.takeIf { connected }
        fun sameSession() = origin == controller.snapshot.value.pathOrigin(controller.intentEpoch) &&
            !origin.waiting &&
            origin.session.cleanup == EngineCleanup.NONE &&
            (connected || !isSessionActive(snapshot.state))
        val profiles = repository.profiles.first().associateBy { it.id }
        if (full != null && full.profile != profiles[full.profile.id]) return changed()
        val unique = ids.distinct().filter { it in profiles }
        if (unique.isEmpty()) return
        val requestId = probeRequestIds.incrementAndGet()
        overlay.update { old ->
            old.copy(
                probes = old.probes + unique.associateWith { id ->
                    ProfileProbe(running = true, requestId = requestId, liveGeneration = snapshot.counterGeneration.takeIf { id == liveId })
                },
                probeTargets = old.probeTargets + unique.associateWith { profiles.getValue(it) }
            )
        }
        // One by one with a random pause, not a burst of parallel handshakes to every server.
        // Non-active: direct dial outside the tunnel; FULL = conscious separate path (LinkCheck.DIAGNOSTIC).
        val probe = TunnelFirstBackupProbe(
            AndroidProtectedDialer(),
            timeoutMs = LinkCheck.TIMEOUT_MS
        )
        try {
            probeQueue.withLock {
                for ((index, id) in unique.withIndex()) {
                    fun requested() = overlay.value.probes[id]?.requestId == requestId
                    if (!requested()) continue
                    if (index > 0) delay(BackupRotation.buttonGapMs())
                    if (!requested()) continue
                    if (!approved()) return changed()
                    val profile = profiles.getValue(id)
                    val outbound = profile.selectedOutbound() ?: continue
                    val active = liveId == id
                    val source = if (active) AppliedRoutes.source(profile) else null
                    fun current(): Boolean = requested() &&
                        approved() &&
                        sameSession() &&
                        (!active || binding.current && controller.ownsLivePath(origin, source))
                    val endpoint = OutboundEndpoint.parse(outbound.singBoxJson)
                    // One algorithm with Windows (LinkCheck): budget first, one by one, never a second core.
                    val plan = LinkCheck.plan(
                        active, connected,
                        endpoint?.transport == ProbeTransport.TCP, intensity
                    )
                    val diagnostic = plan.fullPath == LinkCheck.FullPath.DIAGNOSTIC
                    val ticket = controller.beginMeasurement(outbound)
                    val server = when {
                        diagnostic -> ProfileProbe(diagnostic = true)
                        // The running config is already connected: measure it through the tunnel only.
                        plan.server == LinkCheck.Server.LIVE ->
                            ProfileProbe(reachable = snapshot.serverTcpMs?.let { true }, tcpMs = snapshot.serverTcpMs)
                        endpoint?.transport != ProbeTransport.TCP -> ProfileProbe()
                        else -> checkServer(probe, endpoint, outbound.singBoxJson, connected, id, requestId, ::current)
                    }
                    if (!requested()) continue
                    if (current() && !active && server?.reachable != null) controller.measuredServer(ticket, server.tcpMs)
                    val fullPathNow = plan.fullPath == LinkCheck.FullPath.RUNNING_VPN
                    var httpStatus: Int? = null
                    val tunnel = when {
                        fullPathNow -> {
                            val access = LocalListeners.appProxy(snapshot.compiledJson)
                            val key = HandshakeKey.fromOutboundJson(outbound.singBoxJson)
                            if (access != null &&
                                (binding.route as? AppTraffic.Route.Through)?.access == access &&
                                awaitBudget(id, requestId, key, ::current)
                            ) {
                                AndroidTunnelProbe.measure(controller.sessionHealthUrl, access, snapshot.networkGeneration)
                                    .takeUnless { it.exceptionOrNull() is AppTraffic.PathChangedException }
                                    ?.map {
                                        httpStatus = it.httpStatus
                                        it.latencyMs
                                    }
                            } else {
                                null
                            }
                        }
                        diagnostic && !isSessionActive(snapshot.state) -> {
                            val key = HandshakeKey.fromOutboundJson(outbound.singBoxJson)
                            if (awaitBudget(id, requestId, key, ::current)) {
                                if (profiles[id] != repository.profiles.first().firstOrNull { it.id == id }) return changed()
                                val settings = settingsStore.settings.first()
                                if (full == null || !full.current(controller.intentEpoch, controller.snapshot.value, profile, settings)) {
                                    return changed()
                                }
                                controller.diagnose(profile, settings.engineDefaults, settings.healthUrl, ::current)
                            } else {
                                null
                            }
                        }
                        else -> null
                    }
                    val accepted = !fullPathNow ||
                        tunnel != null &&
                        controller.recordLivePath(origin, source, ticket, tunnel.getOrNull(), ::current)
                    val generation = snapshot.counterGeneration.takeIf { active }
                    val result = if (server == null || !accepted || !current()) {
                        ProfileProbe(
                            requestId = requestId, interrupted = true, diagnostic = diagnostic, liveGeneration = generation,
                        )
                    } else {
                        server.copy(
                            liveGeneration = generation,
                            tunnelMs = tunnel?.getOrNull(),
                            httpStatus = httpStatus,
                            measuredAt = tunnel?.let { System.currentTimeMillis() },
                            tunnelChecked = tunnel != null,
                            interrupted = (diagnostic || fullPathNow) && tunnel == null,
                            requestId = requestId,
                        )
                    }
                    overlay.update { old ->
                        if (old.probes[id]?.requestId == requestId) {
                            old.copy(probes = old.probes + (id to result))
                        } else {
                            old
                        }
                    }
                }
            }
        } finally {
            overlay.update { old ->
                old.copy(
                    probes = old.probes.mapValues { (id, probe) ->
                        if (id in unique && probe.requestId == requestId) probe.copy(running = false) else probe
                    }
                )
            }
        }
    }

    /** A notification refusal is not a VPN refusal. Only the waiting request may continue. */
    fun onNotificationPermissionResult(granted: Boolean) {
        permissions.complete(HomeEvent.RequestNotificationPermission, granted)
        overlay.update { it.copy(notificationsEnabled = granted && NotificationHint.enabled(appContext)) }
    }

    fun onVpnPermissionResult(granted: Boolean) {
        if (permissions.complete(HomeEvent.RequestVpnPermission, granted)) CrashTrail.mark("ui vpn permission granted=$granted")
    }

    private suspend fun saveFolder(intent: HomeIntent.SetFolderConnection) {
        val shown = intent.shown
        val group = shown.groups.singleOrNull { it.id == intent.id } ?: return changed()
        val path = shown.snapshot.pathOrigin(shown.intentEpoch)
        if (intent.reconnect &&
            (
                !path.live ||
                    path != controller.snapshot.value.pathOrigin(controller.intentEpoch) ||
                    shown.settings.selectedFolderId != group.id ||
                    ExpertVpnSession.isOwned
                )
        ) {
            return changed()
        }
        val stored = try {
            libraryWrites.withLock {
                repository.setFolderConnectionIfCurrent(group, shown.profiles, intent.autoSwap, intent.policy)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            notices.send("Не удалось сохранить настройки папки. Подключение оставлено без изменений.")
            return
        }
        if (!stored) return notices.send("Папка изменилась. Откройте настройки заново.")
        if (!intent.reconnect) return
        val profile = shown.profiles.singleOrNull { it.id == path.session.profileId } ?: return changed()
        val next = group.copy(autoFailover = intent.autoSwap, connection = intent.policy)
        val target = HomeActivation(shown.intentEpoch, shown.settings, profile, next, shown.snapshot, shown.inventory, restartAt = path)
        val saved = settingsStore.settings.first()
        if (target.mode != path.session.mode || saved.mode != shown.settings.mode) {
            notices.send("Настройки сохранены. Режим изменился, применим их при следующем подключении.")
            return
        }
        if (!valid(target) || !controller.ownsLivePath(path, AppliedRoutes.source(profile))) {
            notices.send("Настройки сохранены. Сеанс изменился, применим их при следующем подключении.")
            return
        }
        requestConnection(target)
    }

    private fun installed(live: ConnectionSnapshot, settings: AppSettings): SessionSource {
        val installed = controller.boostFolderForSession
        return SessionSource(live.activeProfileId, installed ?: settings.selectedFolderId, installed != null)
    }

    private suspend fun requestSelect(id: String, folderId: String? = null) {
        val shown = state.value
        val live = controller.snapshot.value
        if (live.cleanup != EngineCleanup.NONE) return notices.send(live.vpnStatus.text)
        val profile = shown.profiles.firstOrNull { it.id == id } ?: return changed()
        val folder = folderId?.let { key -> shown.groups.firstOrNull { it.id == key && id in it.profileIds } ?: return changed() }
        val target = HomeActivation(controller.intentEpoch, shown.settings, profile, folder, live, shown.inventory)
        writeLibrary { selectOrReview(target) }
    }

    private suspend fun chooseBoostFolder(intent: HomeIntent.ChooseBoostFolder) {
        val shown = intent.shown
        val epoch = shown.intentEpoch
        writeLibrary {
            val current = shown.groups.singleOrNull { it.id == intent.id } ?: return@writeLibrary changed()
            if (current.id == shown.settings.selectedFolderId ||
                current.profileIds.distinct().size < 2 ||
                !intent.policy.boost.enabled ||
                intent.policy.boost.validationError() != null
            ) {
                return@writeLibrary changed()
            }

            val next = current.copy(autoFailover = intent.autoSwap, connection = intent.policy)
            val member = folderMember(next, shown.profiles)
            val profile = shown.profiles.firstOrNull { it.id == member } ?: return@writeLibrary changed()
            fun target(folder: Group) = HomeActivation(epoch, shown.settings, profile, folder, shown.snapshot, shown.inventory)
            if (!valid(target(current)) ||
                !repository.setFolderConnectionIfCurrent(current, shown.profiles, intent.autoSwap, intent.policy)
            ) {
                return@writeLibrary changed()
            }

            // Room may not have published the saved policy to the UI yet. Review that exact
            // revision and the member it selected, including when it is already running on its own.
            selectOrReview(target(next))
        }
    }

    /** Caller holds libraryWrites. Neither a folder pick nor a policy save consents to restarting. */
    private suspend fun selectOrReview(target: HomeActivation) {
        if (!valid(target)) return changed()
        val saved = target.origin
        val current = installed(controller.snapshot.value, saved)
        if (target.replacing && current.needsRestartFor(target.source)) {
            overlay.update { it.copy(review = HomeReview(target, HomeReview.Purpose.SWITCH, current)) }
        } else if (saved.selectedFolderId != target.folder?.id || saved.activeProfileId != target.profile.id) {
            if (!persistSelection(target)) changed()
        }
    }

    val quickSwitch = QuickSwitch(viewModelScope)

    fun onQuickVpnPermissionResult(granted: Boolean) {
        permissions.complete(HomeEvent.RequestQuickVpnPermission, granted)
    }

    private suspend fun awaitQuickPermission(attempt: QuickAttempt) {
        val answer = permissions.request(HomeEvent.RequestQuickVpnPermission) ?: run {
            attempt.refuse(WAIT_FOR_ANDROID)
            return
        }
        select<Unit> {
            attempt.result.onAwait { }
            answer.onAwait { granted -> if (!granted) attempt.refuse("Android не разрешил запуск VPN.") }
        }
        // A stopped attempt leaves the launcher occupied until Android returns its own result.
    }

    fun quickSelect(id: String, folder: Boolean, name: String, review: QuickModeGate, shown: HomeUiState) = quickSwitch
        .pick(name, id, folder) {
            val epoch = shown.intentEpoch
            if (ExpertVpnSession.isOwned) return@pick QuickResult.Refused("Выходами управляет Эксперт.")
            val current = repository.readLibrary()
            val (profiles, library) = current
            val folderId = id.takeIf { folder }
            val group = if (folder) library.firstOrNull { it.id == id } else null
            val member = if (folder) {
                group?.let { folderMember(it, profiles) }
            } else {
                profiles.firstOrNull { it.id == id }?.id
            }
            if (member == null) return@pick QuickResult.Refused("Источник больше не доступен.")
            val before = controller.snapshot.value
            val status = before.vpnStatus
            if (status == VpnStatus.STOPPING || status == VpnStatus.STOP_FAILED) return@pick QuickResult.Refused(status.text)
            val saved = settingsStore.settings.first()
            val reviewed = shown.profiles.firstOrNull { it.id == member } ?: return@pick QuickResult.Refused(SOURCE_CHANGED)
            val displayed = shown.groups.firstOrNull { it.id == folderId }
            val target = HomeActivation(epoch, shown.settings, reviewed, displayed, shown.snapshot, shown.inventory)
            if (group != displayed || !target.current(controller.intentEpoch, before, saved, current)) {
                return@pick QuickResult.Refused(SOURCE_CHANGED)
            }
            val same = if (status == VpnStatus.OFF) {
                saved.activeProfileId == member
            } else {
                before.activeProfileId == member && target.replacing
            }
            if (epoch != controller.intentEpoch) return@pick QuickResult.Refused(SOURCE_CHANGED)
            if (same && saved.selectedFolderId == folderId) return@pick QuickResult.Current
            if (status == VpnStatus.OFF || same && !installed(before, saved).needsRestartFor(target.source)) {
                expertCoordinator.noteSimpleModeIntent()
                if (!valid(target) || !persistSelection(target)) return@pick QuickResult.Refused(SOURCE_CHANGED)
                return@pick QuickResult.Selected
            }
            if (before.mode != target.mode) {
                val labels = LibraryLabels(profiles, library)
                val nameForReview = if (folder) labels.profiles.getValue(member) else labels.standaloneProfiles.getValue(member)
                if (!review.confirm(nameForReview, labels.folders[folderId], target.mode, target.source.boost)) {
                    return@pick QuickResult.Cancelled
                }
                if (!valid(target)) return@pick QuickResult.Refused(SOURCE_CHANGED)
            }
            if (!changingSource.tryLock()) return@pick QuickResult.Refused(WAIT_FOR_ANDROID)
            val attempt = controller.reserveQuick(member, epoch)
            try {
                try {
                    if (attempt.result.isActive && target.mode == RunMode.FULL_VPN) awaitQuickPermission(attempt)
                    if (attempt.result.isActive && !startEngine(target, attempt)) attempt.refuse(SOURCE_CHANGED)
                } finally {
                    changingSource.unlock()
                }
                attempt.await()
            } finally {
                attempt.refuse("Выбор конфига завершён.")
            }
        }

    private suspend fun requestModeApply() {
        val shown = state.value
        val live = controller.snapshot.value
        val profile = shown.activeProfile ?: return
        if (live.state != ConnectionState.CONNECTED ||
            live.activeProfileId != profile.id ||
            live.waitingForNetwork ||
            live.mode == shown.effectiveMode
        ) {
            return changed()
        }
        val folder = shown.settings.selectedFolderId?.let { id ->
            shown.groups.firstOrNull { it.id == id && profile.id in it.profileIds } ?: return changed()
        }
        val target = HomeActivation(controller.intentEpoch, shown.settings, profile, folder, live, shown.inventory)
        overlay.update { it.copy(review = HomeReview(target, HomeReview.Purpose.MODE)) }
    }

    private suspend fun answerReview(intent: HomeIntent.AnswerReview) {
        val shown = overlay.getAndUpdate { if (it.review === intent.review) it.copy(review = null) else it }
        if (shown.review !== intent.review || !intent.accepted) return
        requestConnection(intent.review.target)
    }

    private fun inUse(ids: Set<String>): Boolean {
        val expert = expertCoordinator.activeLibrary?.mountedProfiles.orEmpty()
        return expert.any { it in ids } || controller.mountedProfiles(state.value.settings.activeProfileId).any { it in ids }
    }

    private suspend fun writeLibrary(action: suspend () -> Unit) {
        try {
            libraryWrites.withLock { action() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            notices.send(UserText.of(failure, appContext.getString(R.string.library_write_failed)))
        }
    }

    private suspend fun moveProfile(id: String, folder: String?, index: Int, before: String? = null) = writeLibrary {
        if (inUse(setOf(id)) && repository.groups.first().firstOrNull { id in it.profileIds }?.id != folder) {
            notices.send(appContext.getString(R.string.library_owner_active))
            return@writeLibrary
        }
        val selection = LibrarySource(settingsStore.settings.first())
        val move = repository.moveInLibrary(id, folder, index, beforeId = before) ?: return@writeLibrary
        val message = when {
            move.from.folderId == move.to.folderId -> appContext.getString(R.string.library_reordered)
            folder == null -> appContext.getString(R.string.library_detached)
            else -> appContext.getString(
                R.string.library_moved,
                state.value.groups.firstOrNull { it.id == folder }?.name.orEmpty()
            )
        }
        val owners = if (move.from.folderId == move.to.folderId) emptySet() else setOf(id)
        offerUndo(message, selection, owners) { repository.moveInLibrary(id, move.from.folderId, 0, move) != null }
    }

    private suspend fun resolved(source: LibrarySource) =
        repository.readLibrary().let { source.resolve(it.profiles, it.groups) }

    private suspend fun reconcile(before: LibrarySource): LibrarySource? {
        val after = resolved(before)
        return after.takeIf {
            it != before &&
                settingsStore.reconcileSelection(before.profile, before.folder, after.profile, after.folder)
        }
    }

    private suspend fun offerUndo(
        message: String,
        before: LibrarySource,
        changingOwners: Set<String> = emptySet(),
        restore: suspend () -> Boolean,
    ) {
        // Keep the inverse available even when a separate preferences write fails.
        var automatic: LibrarySource? = null
        copied.value = null
        offered.value = LibraryUndoOffer(message, changingOwners) {
            if (!restore()) {
                false
            } else {
                val expected = automatic
                if (expected != null && !isSessionActive(controller.snapshot.value.state)) {
                    val original = resolved(before)
                    settingsStore.reconcileSelection(expected.profile, expected.folder, original.profile, original.folder)
                }
                true
            }
        }
        automatic = reconcile(before)
    }

    internal fun dismissUndo(offer: LibraryUndoOffer) {
        offered.compareAndSet(offer, null)
    }

    internal fun undo(offer: LibraryUndoOffer) {
        viewModelScope.launch {
            writeLibrary {
                if (offered.value !== offer) return@writeLibrary
                if (inUse(offer.changingOwners)) {
                    notices.send(appContext.getString(R.string.library_owner_active))
                    return@writeLibrary
                }
                if (!offered.compareAndSet(offer, null)) return@writeLibrary
                if (!offer.restore()) notices.send(appContext.getString(R.string.library_undo_conflict))
            }
        }
    }

    private suspend fun toggleConnect() {
        val current = state.value
        val action = current.snapshot.vpnStatus.action
        if (action == VpnAction.WAIT) return
        // The connect / retry key may outlive its frame. It never means "stop".
        if (action == VpnAction.DISCONNECT) return changed()
        CrashTrail.mark("ui connect tap")
        requestConnection()
    }

    private suspend fun disconnect() {
        val snapshot = controller.snapshot.value
        if (snapshot.vpnStatus.action != VpnAction.DISCONNECT) return
        LerNetLog.i(TAG, "ui disconnect state=${snapshot.state}")
        controller.disconnect()
        (appContext as LerNetApp).logStore.markClean()
    }

    fun folderReadings() = controller.folderReadings(state.value.profiles)

    private fun folderMember(folder: Group, profiles: List<Profile>): String? {
        val available = profiles.mapTo(mutableSetOf()) { it.id }
        val members = folder.profileIds.filter { id -> id in available }
        val live = controller.snapshot.value
        if (isSessionActive(live.state) && live.activeProfileId in members) return live.activeProfileId
        return controller.folderReadings(profiles).order(folder.connection, members, nowMs = System.currentTimeMillis()).firstOrNull()
    }

    private suspend fun readConnectionRequest(): Pair<HomeConnectionRequest, LibrarySnapshot>? {
        val settings = settingsStore.settings.first()
        val current = repository.readLibrary()
        val (profiles, groups) = current
        val folder = settings.selectedFolderId?.let { id ->
            groups.firstOrNull { it.id == id } ?: run {
                notices.send("Выбранная папка удалена. Выберите другой источник.")
                return null
            }
        }
        val member = folder?.let {
            folderMember(it, profiles) ?: run {
                notices.send("В папке «${folder.name}» нет доступных конфигов.")
                return null
            }
        }
        val request = homeConnectionRequest(settings, profiles, member) ?: run {
            notices.send(appContext.getString(R.string.home_choose_before_connect))
            return null
        }
        return request.copy(folder = folder) to current
    }

    private suspend fun changed() = notices.send(SOURCE_CHANGED)

    private suspend fun valid(target: HomeActivation): Boolean {
        val current = repository.readLibrary()
        val saved = settingsStore.settings.first()
        return !ExpertVpnSession.isOwned && target.current(controller.intentEpoch, controller.snapshot.value, saved, current)
    }

    private suspend fun persistSelection(target: HomeActivation) = settingsStore.selectIfCurrent(
        target.origin, target.profile.id, target.folder?.id,
    ) { controller.intentEpoch == target.epoch && !ExpertVpnSession.isOwned }

    private suspend fun requestConnection(candidate: HomeActivation? = null, fromOffer: Boolean = false) {
        if (!changingSource.tryLock()) return notices.send(WAIT_FOR_ANDROID)
        try {
            val target = candidate ?: run {
                val epoch = controller.intentEpoch
                val live = controller.snapshot.value
                if (isSessionActive(live.state)) return changed()
                val (request, inventory) = readConnectionRequest() ?: return
                if (fromOffer) {
                    if (!request.isMountedSource) return notices.send(appContext.getString(R.string.always_on_select))
                    if (request.mode != RunMode.FULL_VPN) return notices.send(appContext.getString(R.string.always_on_proxy))
                }
                HomeActivation(epoch, request.settings, request.profile, request.folder, live, inventory)
            }
            if (!valid(target)) return changed()
            // The folder policy can choose a different cassette at launch than the last one shown.
            if (candidate == null && !fromOffer && target.folder != null && target.mode != state.value.effectiveMode) {
                overlay.update { it.copy(review = HomeReview(target, HomeReview.Purpose.START)) }
                return
            }
            if (NotificationHint.shouldAsk(appContext, target.origin.notificationsAsked)) {
                settingsStore.markNotificationsAsked()
                val answer = permissions.request(HomeEvent.RequestNotificationPermission)
                    ?: return notices.send(WAIT_FOR_ANDROID)
                answer.await()
                if (!valid(target)) return changed()
            }
            CrashTrail.mark("ui connect mode=${target.mode} profile=${target.profile.id}")
            if (target.mode == RunMode.FULL_VPN) {
                val answer = permissions.request(HomeEvent.RequestVpnPermission)
                    ?: return notices.send(WAIT_FOR_ANDROID)
                if (!answer.await()) {
                    if (!valid(target)) return changed()
                    if (target.replacing) {
                        notices.send("Android не разрешил запуск VPN. Источник не изменён.")
                    } else {
                        controller.onPermissionDenied(target.epoch)
                    }
                    return
                }
            }
            if (!startEngine(target)) changed()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            notices.send(UserText.of(failure, "Не удалось подключиться"))
        } finally {
            changingSource.unlock()
        }
    }

    private suspend fun startEngine(target: HomeActivation, quick: QuickAttempt? = null): Boolean {
        if (quick?.result?.isCompleted == true || !valid(target)) return false
        val profile = target.profile
        val routes = repository.profileRoutes(profile.id)?.takeIf { it.profile == profile } ?: return false
        val ownerId = routes.owner
        val nodes = routes.effective
        if (quick?.result?.isCompleted == true || !persistSelection(target)) return false
        val library = repository.readLibrary()
        if (!routes.matches(library)) return false
        val (profiles, groups) = library
        val settings = settingsStore.settings.first()
        if (ExpertVpnSession.isOwned ||
            quick?.result?.isCompleted == true ||
            !target.current(controller.intentEpoch, controller.snapshot.value, settings, library, selected = true)
        ) {
            return false
        }
        expertCoordinator.noteSimpleModeIntent()
        AlwaysOnOffer.cancel(appContext)
        CrashTrail.mark("ui startEngine profile=${profile.id} mode=${target.mode} routes=$ownerId")
        LerNetLog.i(TAG, "ui startEngine profile=${profile.id} mode=${target.mode} routes=$ownerId")
        controller.applyFolderSelection(settings, groups, profiles, profile.id)
        target.restartAt?.let { return controller.reapplyRoutes(profile, nodes, it) }
        controller.connect(
            profile, nodes, target.mode, settings.logLevel,
            quick = quick, expectedEpoch = target.epoch,
            defaults = settings.engineDefaults,
            healthUrl = settings.healthUrl,
            userProxy = LocalProxyAccess.forUserProxy(settings.proxyUsername, settings.proxyPassword),
        )
        return true
    }
}

internal fun Profile.sameProbeTarget(other: Profile?) = other != null &&
    id == other.id &&
    selectedOutboundId == other.selectedOutboundId &&
    selectedOutbound() == other.selectedOutbound() &&
    dnsJson == other.dnsJson &&
    dnsPolicy == other.dnsPolicy

private const val SOURCE_CHANGED = "Сеанс или источник изменился. Выберите источник заново."
private const val WAIT_FOR_ANDROID = "Дождитесь ответа на открытый запрос Android."
private const val TAG = "LerNet.Home"

internal fun isSessionActive(state: ConnectionState): Boolean =
    state == ConnectionState.CONNECTING ||
        state == ConnectionState.RECONNECTING ||
        state == ConnectionState.CONNECTED
