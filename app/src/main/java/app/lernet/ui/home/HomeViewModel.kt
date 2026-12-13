package app.lernet.ui.home

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.concurrent.atomic.AtomicLong
import app.lernet.LerNetApp
import app.lernet.R
import app.lernet.config.model.Group
import app.lernet.config.model.GroupLayout
import app.lernet.config.model.Profile
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.subscription.SubscriptionAutoRefresh
import app.lernet.config.repo.DeletedProfile
import app.lernet.engine.ConnectionController
import app.lernet.ui.expert.ExpertCoordinator
import app.lernet.config.policy.PolicyWorkspace
import kotlinx.serialization.json.Json
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.RunMode
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.QuickAttempt
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.QuickSwitch
import kotlinx.coroutines.selects.select
import app.lernet.vpn.expert.ExpertVpnSession
import app.lernet.engine.log.CrashTrail
import app.lernet.engine.log.JournalCeiling
import app.lernet.engine.net.OutboundEndpoint
import app.lernet.engine.policy.ManualFailoverGroup
import app.lernet.engine.redact.LerNetLog
import app.lernet.settings.AppSettings
import app.lernet.settings.SettingsStore
import app.lernet.vpn.AndroidProtectedDialer
import app.lernet.vpn.AlwaysOnOffer
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.compile.LocalListeners
import app.lernet.vpn.expert.AndroidVpnLockdown
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

data class HomeUiState(
    val snapshot: ConnectionSnapshot = ConnectionSnapshot.idle(),
    val settings: AppSettings = AppSettings(),
    val profiles: List<Profile> = emptyList(),
    val groups: List<Group> = emptyList(),
    val activeProfile: Profile? = null,
    val engineAvailable: Boolean = false,
    val loading: Boolean = true,
    val pendingSwitch: Profile? = null,
    val pendingFolder: Group? = null,
    val pendingMode: RunMode? = null,
    val offerLastLogs: Boolean = false,
    val probes: Map<String, ProfileProbe> = emptyMap(),
    val showLockdownHint: Boolean = false,
    /** Notifications are off: the user would not see that VPN stopped or asks for attention. */
    val showNotificationHint: Boolean = false,
    /** Proxy mode: address, login and password the user needs in other apps. */
    val proxyAccess: LocalProxyAccess? = null,
    /** Rules of the active profile that are skipped on Android, with the condition that cannot work here. */
    val skippedRules: List<String> = emptyList(),
) {
    val currentSourceName: String? get() = groups.firstOrNull { it.id == settings.selectedFolderId }?.name ?: activeProfile?.name
    val nextSourceName: String? get() = pendingFolder?.name ?: pendingSwitch?.name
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
)

sealed class HomeIntent {
    data object ToggleConnect : HomeIntent()
    data object Disconnect : HomeIntent()

    data class SetMode(val mode: RunMode) : HomeIntent()

    data class SelectProfile(val id: String) : HomeIntent()
    data class SelectFolder(val id: String) : HomeIntent()
    data class SetFolderConnection(val id: String, val autoSwap: Boolean, val policy: app.lernet.config.model.FolderConnection) : HomeIntent()

    data object ConfirmSwitch : HomeIntent()

    data object DismissSwitch : HomeIntent()

    data object ConfirmModeSwitch : HomeIntent()

    data object DismissModeSwitch : HomeIntent()

    data object DismissBanner : HomeIntent()

    data class DeleteProfile(val id: String) : HomeIntent()

    data object UndoDelete : HomeIntent()

    data class DuplicateProfile(val id: String) : HomeIntent()

    data class RenameProfile(val id: String, val name: String) : HomeIntent()

    data class CreateGroup(val name: String) : HomeIntent()

    data class RenameGroup(val id: String, val name: String) : HomeIntent()

    data class DeleteGroup(val id: String) : HomeIntent()

    data class RefreshSubscription(val url: String) : HomeIntent()

    data class SetGroupAutoFailover(val id: String, val enabled: Boolean) : HomeIntent()

    data class MoveProfile(val id: String, val groupId: String?, val index: Int) : HomeIntent()

    data class MoveGroup(val id: String, val index: Int) : HomeIntent()

    data class ReorderUngrouped(val id: String, val beforeId: String) : HomeIntent()

    data class ProbeProfiles(val ids: List<String>) : HomeIntent()
    data class ProbeProfilesFull(val ids: List<String>) : HomeIntent()

    data object ConfirmApplyRoutes : HomeIntent()

    data object DismissApplyRoutes : HomeIntent()

    data object DismissLastLogs : HomeIntent()

    data object DismissLockdownHint : HomeIntent()

    data object DismissNotificationHint : HomeIntent()

    data object SimulatePipeSilent : HomeIntent()
}

sealed class HomeEvent {
    data object RequestVpnPermission : HomeEvent()
    data object RequestQuickVpnPermission : HomeEvent()

    /** Android 13+: offer the notification permission once, before the first connection. */
    data object RequestNotificationPermission : HomeEvent()

    data class ProfileDeleted(val name: String) : HomeEvent()
}

private data class HomeOverlay(
    /** Titles of rules whose conditions do not work on Android (mockup 10: «Пропущенные условия»). */
    val skippedRules: List<String> = emptyList(),
    val pendingSwitchId: String? = null,
    val pendingFolderId: String? = null,
    val pendingMode: RunMode? = null,
    /** Mode chosen while connected; apply only after VPN consent. */
    val modeAwaitingVpn: RunMode? = null,
    val profileAwaitingVpn: String? = null,
    val offerLastLogs: Boolean = false,
    val probes: Map<String, ProfileProbe> = emptyMap(),
    /** Null until the running VPN service has been asked. */
    val lockdown: AndroidVpnLockdown? = null,
    /** Null until checked; false when Android does not show LerNET notifications. */
    val notificationsEnabled: Boolean? = null,
    /** Connection waiting for the answer to the notification question. */
    val connectAfterNotificationAsk: Boolean = false,
    val profileAwaitingNotifications: String? = null,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val repository: ConfigRepository,
    private val settingsStore: SettingsStore,
    private val controller: ConnectionController,
    private val expertCoordinator: ExpertCoordinator,
    private val subscriptions: SubscriptionAutoRefresh,
) : ViewModel() {
    val boostRuntime get() = controller.boostRuntime
    val siteRows get() = controller.liveFeed.rows
    val sessionTrail get() = controller.sessionTrail
    fun subscriptionEntry(url: String) = subscriptions.entry(url)
    fun siteContext() = controller.siteContext()
    fun siteExitNames() = controller.siteExitNames(state.value.profiles)
    suspend fun siteProbeSession() = controller.siteProbeSession { state.value.profiles }
    val events = MutableSharedFlow<HomeEvent>(extraBufferCapacity = 4)
    val transferMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)

    fun exportTransfer(uri: Uri, groupId: String? = null) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val settings = settingsStore.settings.first()
                    val raw = if (groupId == null) expertCoordinator.exportArchiveRaw(settings.activeProfileId, settings.selectedFolderId)
                    else repository.exportTransfer(groupId, settings.activeProfileId, settings.selectedFolderId)
                    val stream = appContext.contentResolver.openOutputStream(uri, "wt") ?: error("Нет доступа к файлу")
                    stream.bufferedWriter(Charsets.UTF_8).use { it.write(raw) }
                }
            }.onSuccess { transferMessages.emit("Архив LerNET сохранён") }
                .onFailure { transferMessages.emit(app.lernet.engine.text.UserText.withReason("Экспорт не выполнен", it)) }
        }
    }

    fun importTransfer(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val stream = appContext.contentResolver.openInputStream(uri) ?: error("Нет доступа к файлу")
                    val bytes = stream.use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            check(output.size() + count <= 20_000_000) { "Архив больше 20 МБ" }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                    val raw = bytes.toString(Charsets.UTF_8)
                    val format = runCatching { (Json.parseToJsonElement(raw) as? JsonObject)?.get("format")?.jsonPrimitive?.content }.getOrNull()
                    if (format == PolicyWorkspace.FORMAT) {
                        val empty = repository.profiles.first().isEmpty()
                        val restored = expertCoordinator.importArchive(raw)
                        if (empty) restored.selectedProfileId?.let { settingsStore.setActiveProfile(it, restored.selectedFolderId) }
                        null
                    } else {
                        val bundle = repository.importTransfer(raw, settingsStore.settings.first().defaultDnsPolicy) { id, folder ->
                            settingsStore.setActiveProfile(id, folder)
                        }
                        app.lernet.engine.redact.LerNetLog.i(
                            "import",
                            app.lernet.config.redact.DiagnosticJournal.wire(
                                app.lernet.config.redact.DiagEvent.IMPORT_RESULT,
                                app.lernet.config.redact.DiagKind.EDGE,
                                "outcome" to "ok",
                                "code" to bundle.profiles.size.toString(),
                            ),
                        )
                        bundle
                    }
                }
            }.onSuccess { bundle ->
                if (bundle == null) transferMessages.emit(appContext.getString(R.string.expert_import_saved))
                else transferMessages.emit("Добавлено папок: ${bundle.groups.size}, конфигов: ${bundle.profiles.size}, правил: ${bundle.rules.size}")
            }.onFailure {
                app.lernet.engine.redact.LerNetLog.w(
                    "import",
                    app.lernet.config.redact.DiagnosticJournal.wire(
                        app.lernet.config.redact.DiagEvent.IMPORT_RESULT,
                        app.lernet.config.redact.DiagKind.EDGE,
                        "outcome" to "fail",
                    ),
                )
                if (it is SerializationException) transferMessages.emit(appContext.getString(R.string.expert_import_invalid))
                else transferMessages.emit(app.lernet.engine.text.UserText.withReason("Импорт не выполнен", it))
            }
        }
    }

    private val overlay = MutableStateFlow(
        HomeOverlay(offerLastLogs = (appContext as LerNetApp).logStore.offerBanner),
    )
    private val probeRequestIds = AtomicLong()
    private var lastDeleted: DeletedProfile? = null

    init {
        viewModelScope.launch {
            // A tap on the always-on offer: connect to the last profile unless already connected.
            AlwaysOnOffer.connectRequested.collect { requested ->
                if (requested && AlwaysOnOffer.consume() && !isSessionActive(controller.snapshot.value.state)) {
                    // The VPN permission event is dropped if nobody listens yet (cold start from the tap).
                    events.subscriptionCount.first { it > 0 }
                    requestConnection()
                }
            }
        }
        viewModelScope.launch {
            controller.snapshot
                .map { it.state to it.activeProfileId }
                .distinctUntilChanged()
                .collectLatest { (connectionState, profileId) ->
                    if (connectionState == ConnectionState.CONNECTED) {
                        overlay.update { it.copy(lockdown = AndroidVpnLockdown.read(), notificationsEnabled = NotificationHint.enabled(appContext)) }
                    }
                    if (connectionState == ConnectionState.CONNECTED && profileId != null) {
                        probeProfiles(listOf(profileId))
                    }
                }
        }
        viewModelScope.launch {
            // Re-read when the active profile changes or a session starts/stops (rules are edited between sessions).
            combine(settingsStore.settings.map { it.activeProfileId }, controller.snapshot.map { it.state }) { id, st -> id to st }
                .distinctUntilChanged()
                .collectLatest { (activeId, _) ->
                    val skipped = runCatching {
                        val id = activeId ?: repository.profiles.first().firstOrNull()?.id ?: return@runCatching emptyList()
                        val (ownerId, _) = repository.routingOwnerForProfile(id)
                        val nodes = repository.listRuleNodes(ownerId)
                        val inactive = app.lernet.ui.routes.androidInactiveRuleIds(nodes)
                        nodes.filter { it.id in inactive && it.parentId !in inactive }.map { it.title.ifBlank { "без названия" } }
                    }.getOrDefault(emptyList())
                    overlay.update { it.copy(skippedRules = skipped) }
                }
        }
        viewModelScope.launch {
            val legacy = settingsStore.settings.first()
            if (legacy.failoverEnabled && legacy.failoverGroupId != null) {
                repository.setGroupAutoFailover(legacy.failoverGroupId, true)
                settingsStore.setFailover(false, null)
            }
        }
        controller.setFailoverHandlers(
            resolve = { outboundId ->
                val profile = repository.profiles.first().firstOrNull { it.selectedOutboundId == outboundId }
                profile?.let {
                    val (ownerId, _) = repository.routingOwnerForProfile(it.id)
                    it to repository.ensureDefaultElse(ownerId)
                }
            },
            onSelected = { profileId -> settingsStore.setResolvedProfile(profileId) },
        )
        viewModelScope.launch {
            val mb = settingsStore.settings.first().journalMaxMb
            (appContext as LerNetApp).logStore.applyJournalCap(JournalCeiling.bytes(mb))
        }
    }

    val state: StateFlow<HomeUiState> = combine(
        controller.snapshot,
        settingsStore.settings,
        repository.profiles,
        repository.groups,
        overlay,
    ) { snapshot, settings, profiles, groups, extra ->
        val directory = groups.firstOrNull { it.id == settings.selectedFolderId }
        val eligible = if (settings.selectedFolderId != null) profiles.filter { directory?.profileIds?.contains(it.id) == true } else profiles
        val active = eligible.firstOrNull { it.id == settings.activeProfileId } ?: eligible.firstOrNull()
        HomeUiState(
            snapshot = snapshot,
            settings = settings,
            profiles = profiles,
            groups = groups,
            activeProfile = active,
            engineAvailable = controller.engineAvailable,
            loading = false,
            pendingFolder = extra.pendingFolderId?.takeIf { extra.pendingSwitchId != null }?.let { id -> groups.firstOrNull { it.id == id } },
            pendingSwitch = extra.pendingSwitchId?.let { id -> profiles.firstOrNull { it.id == id } },
            pendingMode = extra.pendingMode,
            offerLastLogs = extra.offerLastLogs,
            probes = extra.probes,
            showLockdownHint = LockdownHint.visible(snapshot, settings.lockdownHintDismissed, extra.lockdown),
            showNotificationHint = NotificationHint.visible(snapshot, settings.notificationHintDismissed, extra.notificationsEnabled),
            proxyAccess = LocalListeners.userProxy(snapshot.compiledJson),
            skippedRules = extra.skippedRules,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    init {
        viewModelScope.launch {
            combine(settingsStore.settings, repository.groups, repository.profiles) { settings, groups, profiles ->
                Triple(settings, groups, profiles)
            }.collect { (settings, groups, profiles) ->
                val activeId = settings.activeProfileId ?: profiles.firstOrNull()?.id
                val group = groups.firstOrNull {
                    it.autoFailover && activeId in it.profileIds
                }
                val outboundIds = group?.profileIds.orEmpty().mapNotNull { profileId ->
                    profiles.firstOrNull { it.id == profileId }?.selectedOutboundId
                }
                val labels = profiles.associate { it.selectedOutboundId to it.name }
                controller.updateSettings(
                    reconnect = settings.reconnect,
                    failoverEnabled = group != null,
                    group = group?.let {
                        ManualFailoverGroup(
                            id = it.id,
                            name = it.name,
                            outboundIds = outboundIds,
                            labels = labels,
                            connection = it.connection.remap(profiles.associate { p -> p.id to p.selectedOutboundId }),
                        )
                    },
                )
            }
        }
    }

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
        if (intent is HomeIntent.SetMode || intent is HomeIntent.SelectProfile || intent is HomeIntent.SelectFolder || intent in setOf(
                HomeIntent.ToggleConnect, HomeIntent.Disconnect, HomeIntent.ConfirmSwitch, HomeIntent.ConfirmModeSwitch, HomeIntent.ConfirmApplyRoutes,
            )) expertCoordinator.noteSimpleModeIntent()
        viewModelScope.launch {
            when (intent) {
                HomeIntent.ToggleConnect -> toggleConnect()
                HomeIntent.Disconnect -> disconnect()
                is HomeIntent.SetMode -> requestMode(intent.mode)
                is HomeIntent.SelectProfile -> requestSelect(intent.id)
                is HomeIntent.SelectFolder -> {
                    val folder = state.value.groups.firstOrNull { it.id == intent.id } ?: return@launch
                    val member = folderMember(folder, state.value.profiles) ?: return@launch
                    requestSelect(member, folder.id)
                }
                is HomeIntent.SetFolderConnection -> repository.setFolderConnection(intent.id, intent.autoSwap, intent.policy)
                HomeIntent.ConfirmSwitch -> confirmSwitch()
                HomeIntent.DismissSwitch -> overlay.update { it.copy(pendingSwitchId = null, pendingFolderId = null) }
                HomeIntent.ConfirmModeSwitch -> confirmModeSwitch()
                HomeIntent.DismissModeSwitch -> overlay.update { it.copy(pendingMode = null) }
                HomeIntent.DismissBanner -> {
                    val banner = state.value.snapshot.banner
                    if (banner != null) {
                        settingsStore.dismissBanner("${banner.fromName}->${banner.toName}")
                    }
                }
                is HomeIntent.DeleteProfile -> deleteProfile(intent.id)
                HomeIntent.UndoDelete -> restoreDeleted()
                is HomeIntent.DuplicateProfile -> {
                    val copyId = repository.duplicateProfile(intent.id)
                    val group = repository.groups.first().firstOrNull { intent.id in it.profileIds }
                    if (copyId != null && group != null && !SubscriptionFolders.owned(group.subscriptionUrl)) {
                        val groups = repository.groups.first()
                        repository.replaceAllMemberships(
                            GroupLayout.moveProfile(
                                groups, copyId, group.id,
                                group.profileIds.indexOf(intent.id) + 1
                            )
                        )
                    }
                }
                is HomeIntent.RenameProfile -> {
                    val name = intent.name.trim()
                    if (name.isNotEmpty()) {
                        repository.renameProfile(intent.id, name)
                    }
                }
                is HomeIntent.CreateGroup -> {
                    val name = intent.name.trim()
                    if (name.isNotEmpty()) repository.upsertGroup(name)
                }
                is HomeIntent.RenameGroup -> if (intent.name.isNotBlank()) {
                    repository.renameGroup(intent.id, intent.name)
                }
                is HomeIntent.DeleteGroup -> {
                    val url = repository.groups.first().firstOrNull { it.id == intent.id }?.subscriptionUrl
                    repository.deleteGroup(intent.id)
                    val settings = settingsStore.settings.first()
                    if (settings.selectedFolderId == intent.id) settingsStore.setActiveProfile(
                        settings.activeProfileId?.takeIf { id -> repository.profiles.first().any { it.id == id } })
                    if (SubscriptionFolders.owned(url)) subscriptions.forget(url!!)
                }
                is HomeIntent.RefreshSubscription -> subscriptions.refresh(intent.url)
                is HomeIntent.SetGroupAutoFailover -> repository.setGroupAutoFailover(intent.id, intent.enabled)
                is HomeIntent.MoveProfile -> {
                    val groups = repository.groups.first()
                    if (intent.groupId == null) {
                        if (groups.any { intent.id in it.profileIds }) {
                            repository.replaceAllMemberships(groups.map { it.copy(profileIds = it.profileIds - intent.id) })
                        }
                        val ordered = repository.profiles.first().map { it.id }
                        val grouped = groups.flatMapTo(mutableSetOf()) { it.profileIds } - intent.id
                        repository.reorderProfiles(orderAfterUngroupedMove(ordered, grouped, intent.id, intent.index))
                    } else {
                        repository.replaceAllMemberships(
                            GroupLayout.moveProfile(groups, intent.id, intent.groupId, intent.index),
                        )
                    }
                }
                is HomeIntent.MoveGroup -> {
                    val groups = repository.groups.first()
                    repository.reorderGroups(GroupLayout.moveGroup(groups, intent.id, intent.index).map { it.id })
                }
                is HomeIntent.ReorderUngrouped -> {
                    val profiles = repository.profiles.first().map { it.id }.toMutableList()
                    if (intent.id in profiles && intent.beforeId in profiles && intent.id != intent.beforeId) {
                        profiles.remove(intent.id)
                        profiles.add(profiles.indexOf(intent.beforeId), intent.id)
                        repository.reorderProfiles(profiles)
                    }
                }
                is HomeIntent.ProbeProfiles -> probeProfiles(intent.ids, app.lernet.engine.policy.LinkCheck.Intensity.GENTLE)
                is HomeIntent.ProbeProfilesFull -> probeProfiles(intent.ids, app.lernet.engine.policy.LinkCheck.Intensity.FULL)
                HomeIntent.ConfirmApplyRoutes -> reconnectSameOutbound()
                HomeIntent.DismissApplyRoutes -> Unit
                HomeIntent.DismissLastLogs -> {
                    (appContext as LerNetApp).logStore.clearPending()
                    overlay.update { it.copy(offerLastLogs = false) }
                }
                HomeIntent.SimulatePipeSilent -> controller.simulatePipeSilent()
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
    private suspend fun awaitBudget(id: String, requestId: Long, key: app.lernet.engine.policy.HandshakeKey?): Boolean {
        fun current() = overlay.value.probes[id]?.requestId == requestId
        fun show(waitMs: Long?) = overlay.update { old ->
            val probe = old.probes[id]
            if (probe?.requestId == requestId) old.copy(probes = old.probes + (id to probe.copy(budgetWaitMs = waitMs))) else old
        }
        while (current() && !(key?.let(controller::takeBudget) ?: controller.takeActiveBudget())) {
            val wait = key?.let(controller::budgetWaitMs) ?: controller.activeBudgetWaitMs()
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
        probe: app.lernet.engine.net.TunnelFirstBackupProbe,
        endpoint: OutboundEndpoint,
        outboundJson: String?,
        connected: Boolean,
        id: String,
        requestId: Long,
    ): ProfileProbe? {
        val route = app.lernet.config.net.AppTraffic.route as? app.lernet.config.net.AppTraffic.Route.Through
        val access = route?.access?.takeIf { connected }
        val key = if (access != null) null else app.lernet.engine.policy.HandshakeKey.fromOutboundJson(outboundJson)
        if ((access != null || key != null) && !awaitBudget(id, requestId, key)) return null
        val result = probe.check(endpoint, access, userAsked = true)
        return ProfileProbe(tcpMs = result?.latencyMs, reachable = result?.ok, throughTunnel = result?.throughTunnel == true)
    }

    private suspend fun probeProfiles(ids: List<String>, intensity: app.lernet.engine.policy.LinkCheck.Intensity = app.lernet.engine.policy.LinkCheck.Intensity.GENTLE) {
        val profiles = repository.profiles.first().associateBy { it.id }
        val unique = ids.distinct().filter { it in profiles }
        if (unique.isEmpty()) return
        val requestId = probeRequestIds.incrementAndGet()
        overlay.update { old ->
            old.copy(probes = old.probes + unique.associateWith { ProfileProbe(running = true, requestId = requestId) })
        }
        // One by one with a random pause, not a burst of parallel handshakes to every server.
        // Non-active: direct dial outside the tunnel; FULL = conscious separate path (LinkCheck.DIAGNOSTIC).
        val probe = app.lernet.engine.net.TunnelFirstBackupProbe(AndroidProtectedDialer(), timeoutMs = app.lernet.engine.policy.LinkCheck.TIMEOUT_MS)
        try {
            for ((index, id) in unique.withIndex()) {
                if (index > 0) delay(app.lernet.engine.policy.BackupRotation.buttonGapMs())
                val snapshot = controller.snapshot.value
                val connected = snapshot.state == ConnectionState.CONNECTED
                val endpoint = profiles[id]?.selectedOutbound()?.singBoxJson?.let(OutboundEndpoint::parse)
                val active = connected && snapshot.activeProfileId == id
                // One algorithm with Windows (LinkCheck): budget first, one by one, never a second core.
                val plan = app.lernet.engine.policy.LinkCheck.plan(active, connected,
                    endpoint?.transport == app.lernet.engine.net.ProbeTransport.TCP, intensity)
                val server = when {
                    endpoint == null -> ProfileProbe()
                    // The running config is already connected: measure it through the tunnel only.
                    plan.server == app.lernet.engine.policy.LinkCheck.Server.LIVE ->
                        ProfileProbe(reachable = true, tcpMs = snapshot.serverTcpMs)
                    else -> checkServer(probe, endpoint, profiles[id]?.selectedOutbound()?.singBoxJson, connected, id, requestId)
                }
                // A row that a newer check replaced (null) is left to that check.
                val fullPathNow = plan.fullPath == app.lernet.engine.policy.LinkCheck.FullPath.RUNNING_VPN
                val tunnel = if (fullPathNow && awaitBudget(id, requestId, null)) {
                    AndroidTunnelProbe.measure(LocalListeners.appProxy(snapshot.compiledJson))
                } else {
                    null
                }
                // Полная проверка при выключенном VPN: отдельное рукопожатие к серверу уже в checkServer;
                // временного второго ядра на телефоне нет — путь через туннель честно «при подключении».
                val result = server?.copy(
                    tunnelMs = tunnel?.getOrNull(),
                    measuredAt = tunnel?.let { System.currentTimeMillis() },
                    tunnelChecked = tunnel != null,
                    requestId = requestId,
                )
                overlay.update { old ->
                    if (result != null && old.probes[id]?.requestId == requestId) {
                        old.copy(probes = old.probes + (id to result))
                    } else {
                        old
                    }
                }
            }
        } finally {
            overlay.update { old ->
                old.copy(probes = old.probes.mapValues { (id, probe) ->
                    if (id in unique && probe.requestId == requestId) probe.copy(running = false) else probe
                })
            }
        }
    }

    fun assignImportedToGroup(groupId: String, profileIds: List<String>) {
        viewModelScope.launch {
            val groups = repository.groups.first()
            val target = groups.firstOrNull { it.id == groupId } ?: return@launch
            if (SubscriptionFolders.owned(target.subscriptionUrl)) return@launch
            val movable = profileIds.filter { id ->
                !SubscriptionFolders.owned(repository.getProfile(id)?.subscriptionUrl)
            }
            var next = groups
            movable.forEach { profileId ->
                val group = next.firstOrNull { it.id == groupId } ?: return@launch
                next = app.lernet.config.model.GroupLayout.moveProfile(next, profileId, groupId, group.profileIds.size)
            }
            repository.replaceAllMemberships(next)
        }
    }

    /** The connection goes ahead whatever the answer; a refusal only shows a soft hint. */
    fun onNotificationPermissionResult(granted: Boolean) {
        viewModelScope.launch {
            val connect = overlay.value.connectAfterNotificationAsk
            val profileId = overlay.value.profileAwaitingNotifications
            overlay.update {
                it.copy(connectAfterNotificationAsk = false, profileAwaitingNotifications = null,
                    notificationsEnabled = granted && NotificationHint.enabled(appContext))
            }
            if (connect) requestConnection(profileId)
        }
    }

    fun onVpnPermissionResult(granted: Boolean) {
        viewModelScope.launch {
            CrashTrail.mark("ui vpn permission granted=$granted")
            val awaiting = overlay.value.modeAwaitingVpn
            val profileId = overlay.value.profileAwaitingVpn
            overlay.update { it.copy(modeAwaitingVpn = null, profileAwaitingVpn = null) }
            if (awaiting != null) {
                if (granted) {
                    persistMode(awaiting, profileId)
                    startEngine(profileId)
                }
                return@launch
            }
            if (!granted) {
                controller.onPermissionDenied()
                return@launch
            }
            startEngine(profileId)
        }
    }

    private suspend fun requestSelect(id: String, folderId: String? = null) {
        val current = state.value
        val entersBoost = current.settings.selectedFolderId != folderId && current.groups.any { it.id == folderId && it.connection.boost.enabled }
        if (current.activeProfile?.id == id && !entersBoost) {
            if (current.settings.selectedFolderId != folderId) settingsStore.setActiveProfile(id, folderId)
            return
        }
        if (isSessionActive(current.snapshot.state)) {
            overlay.update { it.copy(pendingSwitchId = id, pendingFolderId = folderId, pendingMode = null) }
            return
        }
        settingsStore.setActiveProfile(id, folderId)
    }

    val quickSwitch = QuickSwitch(viewModelScope)
    private var quickPermission: CompletableDeferred<Boolean>? = null

    fun onQuickVpnPermissionResult(granted: Boolean) {
        val pending = quickPermission ?: return
        quickPermission = null
        pending.complete(granted)
    }

    private suspend fun awaitQuickPermission(attempt: QuickAttempt) {
        if (quickPermission != null) {
            attempt.refuse("Дождитесь ответа на открытый запрос Android.")
            return
        }
        val answer = CompletableDeferred<Boolean>()
        quickPermission = answer
        events.emit(HomeEvent.RequestQuickVpnPermission)
        select<Unit> {
            attempt.result.onAwait { }
            answer.onAwait { granted -> if (!granted) attempt.refuse("Android не разрешил запуск VPN.") }
        }
        // A stopped attempt leaves the launcher occupied until Android returns its own result.
    }

    fun quickSelect(id: String, folder: Boolean, name: String) = quickSwitch.pick(name) {
        val epoch = controller.intentEpoch
        if (ExpertVpnSession.isOwned) return@pick QuickResult.Refused("Выходами управляет Эксперт.")
        val profiles = repository.profiles.first()
        val folderId = id.takeIf { folder }
        val group = if (folder) repository.groups.first().firstOrNull { it.id == id } else null
        val member = if (folder) group?.let { folderMember(it, profiles) }
            else profiles.firstOrNull { it.id == id }?.id
        if (member == null) return@pick QuickResult.Refused("Источник больше не доступен.")
        val before = controller.snapshot.value
        val status = before.vpnStatus
        if (status == VpnStatus.STOPPING || status == VpnStatus.STOP_FAILED) return@pick QuickResult.Refused(status.text)
        val saved = settingsStore.settings.first()
        val same = if (status == VpnStatus.OFF) saved.activeProfileId == member
            else before.activeProfileId == member && isSessionActive(before.state)
        if (same && saved.selectedFolderId == folderId) return@pick QuickResult.Current
        if (epoch != controller.intentEpoch) return@pick QuickResult.Refused("Состояние сеанса изменилось.")
        if ((same && group?.connection?.boost?.enabled != true) || status == VpnStatus.OFF) {
            expertCoordinator.noteSimpleModeIntent()
            settingsStore.setActiveProfile(member, folderId)
            return@pick QuickResult.Selected
        }
        val attempt = controller.reserveQuick(member, epoch)
        try {
            val mode = RunMode.resolve(profiles.first { it.id == member }.modeOverride, saved.mode)
            if (attempt.result.isActive && mode == RunMode.FULL_VPN && android.net.VpnService.prepare(appContext) != null)
                awaitQuickPermission(attempt)
            if (ExpertVpnSession.isOwned) attempt.refuse("Выходами управляет Эксперт.")
            if (attempt.result.isActive) {
                settingsStore.setActiveProfile(member, folderId)
                startEngine(member, attempt)
            }
            attempt.await()
        } finally {
            attempt.refuse("Выбор конфига завершён.")
        }
    }

    private suspend fun requestMode(mode: RunMode) {
        val current = state.value
        if (current.effectiveMode == mode) return
        if (isSessionActive(current.snapshot.state)) {
            overlay.update { it.copy(pendingMode = mode, pendingSwitchId = null) }
            return
        }
        persistMode(mode, current.activeProfile?.id)
    }

    private suspend fun persistMode(mode: RunMode, profileId: String?) {
        val profile = profileId?.let { repository.getProfile(it) }
        if (profile?.modeOverride != null) repository.setModeOverride(profile.id, mode.name)
        else settingsStore.setMode(mode)
    }

    private suspend fun confirmSwitch() {
        val pending = state.value.pendingSwitch ?: return
        val folderId = overlay.value.pendingFolderId
        overlay.update { it.copy(pendingSwitchId = null, pendingFolderId = null) }
        if (folderId != null && repository.groups.first().none { it.id == folderId && pending.id in it.profileIds }) return
        settingsStore.setActiveProfile(pending.id, folderId)
        requestConnection(pending.id)
    }

    private suspend fun confirmModeSwitch() {
        val pending = state.value.pendingMode ?: return
        val profileId = state.value.activeProfile?.id
        overlay.update { it.copy(pendingMode = null) }
        if (pending == RunMode.FULL_VPN) {
            overlay.update { it.copy(modeAwaitingVpn = pending, profileAwaitingVpn = profileId) }
            events.emit(HomeEvent.RequestVpnPermission)
            return
        }
        persistMode(pending, profileId)
        startEngine(profileId)
    }

    private suspend fun deleteProfile(id: String) {
        val deleted = repository.deleteForUndo(id) ?: return
        lastDeleted = deleted
        events.emit(HomeEvent.ProfileDeleted(deleted.name))
    }

    private suspend fun restoreDeleted() {
        val snapshot = lastDeleted ?: return
        repository.undoDelete(snapshot)
        if (lastDeleted === snapshot) lastDeleted = null
    }

    private suspend fun toggleConnect() {
        val current = state.value
        val action = current.snapshot.vpnStatus.action
        if (action == VpnAction.WAIT) return
        if (action == VpnAction.DISCONNECT) {
            disconnect()
            return
        }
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

    private fun folderMember(folder: Group, profiles: List<Profile>): String? {
        val members = folder.profileIds.filter { id -> profiles.any { it.id == id } }
        val live = controller.snapshot.value
        if (isSessionActive(live.state) && live.activeProfileId in members) return live.activeProfileId
        val runtime = controller.folderMeasurements()
        val samples = profiles.mapNotNull { profile -> runtime[profile.selectedOutboundId]?.let { profile.id to it } }.toMap() +
            overlay.value.probes.mapNotNull { (id, probe) ->
            probe.measuredAt?.let { id to app.lernet.config.model.MemberMeasurement(it, probe.tunnelMs) }
        }.toMap()
        return folder.connection.ranked(members, samples = samples, nowMs = System.currentTimeMillis()).firstOrNull()
    }

    private suspend fun readConnectionRequest(profileId: String? = null): HomeConnectionRequest? {
        val settings = settingsStore.settings.first()
        val profiles = repository.profiles.first()
        val folder = repository.groups.first().firstOrNull { it.id == settings.selectedFolderId }
        if (settings.selectedFolderId != null && folder == null) {
            transferMessages.emit("Выбранная папка удалена. Выберите другой источник VPN.")
            return null
        }
        val member = if (folder == null) profileId else {
            profileId?.takeIf { it in folder.profileIds } ?: folderMember(folder, profiles) ?: run {
                transferMessages.emit("В папке «${folder.name}» нет доступных конфигов.")
                return null
            }
        }
        return homeConnectionRequest(settings, profiles, member)
    }

    private suspend fun requestConnection(profileId: String? = null) {
        val request = readConnectionRequest(profileId) ?: return
        if (NotificationHint.shouldAsk(appContext, request.settings.notificationsAsked)) {
            // Ask first and connect after the answer, so two system dialogs never overlap.
            settingsStore.markNotificationsAsked()
            overlay.update { it.copy(connectAfterNotificationAsk = true, profileAwaitingNotifications = profileId) }
            events.emit(HomeEvent.RequestNotificationPermission)
            return
        }
        CrashTrail.mark("ui connect mode=${request.mode} profile=${request.profile.id}")
        LerNetLog.i(TAG, "ui connect mode=${request.mode} profile=${request.profile.id}")
        if (request.mode == RunMode.FULL_VPN) {
            overlay.update { it.copy(profileAwaitingVpn = request.profile.id) }
            events.emit(HomeEvent.RequestVpnPermission)
        } else {
            startEngine(request.profile.id)
        }
    }

    private suspend fun startEngine(profileId: String? = null, quick: QuickAttempt? = null) {
        if (quick?.result?.isCompleted == true) return
        expertCoordinator.noteSimpleModeIntent()
        AlwaysOnOffer.cancel(appContext)
        val request = readConnectionRequest(profileId)
        if (request == null || quick != null && request.profile.id != quick.member) {
            quick?.refuse("Выбранный конфиг больше не доступен.")
            return
        }
        val profile = request.profile
        val settings = request.settings
        (appContext as LerNetApp).logStore.armCrashWatch()
        val (ownerId, _) = repository.routingOwnerForProfile(profile.id)
        val nodes = repository.ensureDefaultElse(ownerId)
        if (settings.activeProfileId != profile.id) {
            settingsStore.setResolvedProfile(profile.id)
        }
        CrashTrail.mark("ui startEngine profile=${profile.id} mode=${request.mode} routes=$ownerId")
        LerNetLog.i(TAG, "ui startEngine profile=${profile.id} mode=${request.mode} routes=$ownerId")
        controller.connect(
            profile, nodes, request.mode, settings.logLevel,
            quick = quick,
            defaults = settings.engineDefaults,
            // A fresh random pair for every connection unless the user saved their own.
            userProxy = LocalProxyAccess.forUserProxy(settings.proxyUsername, settings.proxyPassword),
        )
    }

    private suspend fun reconnectSameOutbound() {
        startEngine()
    }
}

private const val TAG = "LerNet.Home"

internal fun isSessionActive(state: ConnectionState): Boolean =
    state == ConnectionState.CONNECTING ||
        state == ConnectionState.RECONNECTING ||
        state == ConnectionState.CONNECTED
