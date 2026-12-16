package app.lernet.ui.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lernet.LerNetApp
import app.lernet.LibraryMonitor
import app.lernet.R
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.repo.ConfigRepository
import app.lernet.engine.ConnectionController
import app.lernet.engine.log.CrashTrail
import app.lernet.settings.SettingsStore
import app.lernet.subscription.SubscriptionAutoRefresh
import app.lernet.ui.expert.ExpertCoordinator
import app.lernet.ui.isPickedDocument
import app.lernet.vpn.AlwaysOnOffer
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class HomeViewModel @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
    repository: ConfigRepository,
    private val settingsStore: SettingsStore,
    private val controller: ConnectionController,
    private val expertCoordinator: ExpertCoordinator,
    private val subscriptions: SubscriptionAutoRefresh,
    private val monitor: LibraryMonitor,
) : ViewModel() {
    val subscriptionApproval get() = subscriptions.approval
    val subscriptionNotices get() = subscriptions.notices
    fun subscriptionEntry(url: String) = subscriptions.entry(url)
    suspend fun scheduleSubscription(url: String, hours: Int?) = subscriptions.schedule(url, hours)
    suspend fun waitForSubscriptionConnection(url: String, enabled: Boolean) = subscriptions.waitForConnection(url, enabled)

    private val permissions = HomePermissions()
    val events = permissions.requests

    // A cold notification tap can finish before the first composition subscribes.
    private val notices = Channel<String>(capacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val transferMessages = notices.receiveAsFlow()
    private val overlay = MutableStateFlow(
        HomeOverlay(offerLastLogs = (appContext as LerNetApp).logStore.offerBanner),
    )

    private val library = HomeLibrary(
        repository, settingsStore, monitor, (appContext as LerNetApp).libraryWrites,
        notices, appContext.getString(R.string.library_write_failed),
    )
    val state = HomeProjection(appContext, monitor, controller, overlay, viewModelScope).state
    internal val diagnostics = HomeDiagnostics(controller, state)
    internal val edits = HomeLibraryEdits(
        appContext, library, controller, expertCoordinator, subscriptions, state, notices, viewModelScope,
    )
    internal val archives = HomeArchives(appContext, library, expertCoordinator, notices, viewModelScope, edits::replaced)
    private val probes = HomeProbes(library, controller, overlay, notices, viewModelScope)
    private val launcher = HomeLaunch(appContext, library, controller, expertCoordinator, permissions, state, overlay, notices)
    private val selection = HomeSelection(appContext, library, controller, launcher, overlay, state, notices)
    internal val quick = HomeQuickSelection(library, controller, launcher, permissions, expertCoordinator, viewModelScope)

    init {
        viewModelScope.launch { library.migrateLegacyFailover() }
        viewModelScope.launch {
            // A tap on the always-on offer: connect to the last profile unless already connected.
            AlwaysOnOffer.connectRequested.collect { requested ->
                if (requested && AlwaysOnOffer.consume() && !isSessionActive(controller.snapshot.value.state)) {
                    launcher.requestConnection(fromOffer = true)
                }
            }
        }
    }

    internal val recovery by lazy {
        LibraryRecovery(viewModelScope, library.writes, { monitor.inventory.value }) { uri ->
            val file = appContext.getDatabasePath(LerNetDatabase.FILE_NAME)
            require(uri.isPickedDocument())
            checkNotNull(appContext.contentResolver.openOutputStream(uri, "wt")).use { stream ->
                writeLibraryRecovery(file, stream)
            }
        }
    }

    fun retryLibrary() = monitor.retry()

    fun onIntent(intent: HomeIntent) {
        if (intent is HomeIntent.Connection) expertCoordinator.noteSimpleModeIntent()
        viewModelScope.launch { dispatch(intent) }
    }

    private suspend fun dispatch(intent: HomeIntent) {
        when (intent) {
            is HomeIntent.Connection -> selection.handle(intent)
            is HomeIntent.Library -> edits.apply(intent)
            is HomeIntent.StopSession -> stopSession(intent)
            is HomeIntent.SetFolderConnection -> selection.saveFolder(intent)
            is HomeIntent.AnswerReview -> selection.answerReview(intent)
            is HomeIntent.DismissBanner -> controller.dismissBanner(intent.banner)
            is HomeIntent.ProbeProfiles -> probes.check(intent.ids)
            is HomeIntent.ProbeProfileFull -> probes.check(listOf(intent.profile.id), intent)
            HomeIntent.DismissLastLogs -> {
                (appContext as LerNetApp).logStore.clearPending()
                overlay.update { it.copy(offerLastLogs = false) }
            }
            HomeIntent.DismissLockdownHint -> settingsStore.dismissLockdownHint()
            HomeIntent.DismissNotificationHint -> settingsStore.dismissNotificationHint()
        }
    }

    private suspend fun stopSession(intent: HomeIntent.StopSession) {
        if (controller.disconnectIfCurrent(intent.origin, expertCoordinator::noteSimpleModeIntent)) {
            (appContext as LerNetApp).logStore.markClean()
        } else {
            notices.send(appContext.getString(R.string.home_stop_changed))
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

    fun onQuickVpnPermissionResult(granted: Boolean) {
        permissions.complete(HomeEvent.RequestQuickVpnPermission, granted)
    }
}
