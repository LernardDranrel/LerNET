package app.lernet.ui.home

import android.content.Context
import app.lernet.LerNetApp
import app.lernet.R
import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.repo.LibrarySnapshot
import app.lernet.config.repo.ProfileRoutes
import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionSettings
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.RunMode
import app.lernet.engine.applyFolderSelection
import app.lernet.engine.log.CrashTrail
import app.lernet.engine.policy.QuickAttempt
import app.lernet.engine.policy.SessionSource
import app.lernet.engine.redact.LerNetLog
import app.lernet.engine.text.UserText
import app.lernet.settings.AppSettings
import app.lernet.ui.expert.ExpertCoordinator
import app.lernet.vpn.AlwaysOnOffer
import app.lernet.vpn.expert.ExpertVpnSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/** One start path for the console, the quick panel and an always-on notification. */
internal class HomeLaunch(
    private val appContext: Context,
    library: HomeLibrary,
    private val controller: ConnectionController,
    private val expertCoordinator: ExpertCoordinator,
    private val permissions: HomePermissions,
    private val state: StateFlow<HomeUiState>,
    private val overlay: MutableStateFlow<HomeOverlay>,
    private val notices: SendChannel<String>,
) {
    private val repository = library.repository
    private val settingsStore = library.settingsStore
    val changingSource get() = (appContext as LerNetApp).changingSource

    fun installed(live: ConnectionSnapshot, settings: AppSettings): SessionSource {
        val installed = controller.boostFolderForSession
        return SessionSource(live.activeProfileId, installed ?: settings.selectedFolderId, installed != null)
    }

    fun folderMember(folder: Group, profiles: List<Profile>): String? {
        val available = profiles.mapTo(mutableSetOf()) { it.id }
        val members = folder.profileIds.filter { id -> id in available }
        val live = controller.snapshot.value
        if (isSessionActive(live.state) && live.activeProfileId in members) return live.activeProfileId
        return controller.diagnostics.folderReadings(profiles)
            .order(folder.connection, members, nowMs = System.currentTimeMillis()).firstOrNull()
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

    suspend fun valid(target: HomeActivation): Boolean {
        val current = repository.readLibrary()
        val saved = settingsStore.settings.first()
        return !ExpertVpnSession.isOwned && target.current(controller.intentEpoch, controller.snapshot.value, saved, current)
    }

    suspend fun persistSelection(target: HomeActivation) = settingsStore.selectIfCurrent(
        target.origin, target.profile.id, target.folder?.id,
    ) { controller.intentEpoch == target.epoch && !ExpertVpnSession.isOwned }

    suspend fun requestConnection(candidate: HomeActivation? = null, fromOffer: Boolean = false) {
        if (!changingSource.tryLock()) return notices.send(WAIT_FOR_ANDROID)
        try {
            val target = candidate ?: resolveTarget(fromOffer) ?: return
            if (!valid(target)) return changed()
            // The folder policy can choose a different cassette at launch than the last one shown.
            if (candidate == null && !fromOffer && target.folder != null && target.mode != state.value.effectiveMode) {
                overlay.update { it.copy(review = HomeReview(target, HomeReview.Purpose.START)) }
            } else {
                askPermissionsAndStart(target)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            notices.send(UserText.of(failure, "Не удалось подключиться"))
        } finally {
            changingSource.unlock()
        }
    }

    private suspend fun resolveTarget(fromOffer: Boolean): HomeActivation? {
        val epoch = controller.intentEpoch
        val live = controller.snapshot.value
        if (isSessionActive(live.state)) {
            changed()
            return null
        }
        val (request, inventory) = readConnectionRequest() ?: return null
        val issue = when {
            !fromOffer -> null
            !request.isMountedSource -> R.string.always_on_select
            request.mode != RunMode.FULL_VPN -> R.string.always_on_proxy
            else -> null
        }
        if (issue != null) {
            notices.send(appContext.getString(issue))
            return null
        }
        return HomeActivation(epoch, request.settings, request.profile, request.folder, live, inventory)
    }

    private suspend fun askPermissionsAndStart(target: HomeActivation) {
        if (NotificationHint.shouldAsk(appContext, target.origin.notificationsAsked)) {
            settingsStore.markNotificationsAsked()
            val answer = permissions.request(HomeEvent.RequestNotificationPermission) ?: return notices.send(WAIT_FOR_ANDROID)
            answer.await()
            if (!valid(target)) return changed()
        }
        CrashTrail.mark("ui connect mode=${target.mode} profile=${target.profile.id}")
        if (target.mode == RunMode.FULL_VPN && !vpnPermission(target)) return
        if (!startEngine(target)) changed()
    }

    private suspend fun vpnPermission(target: HomeActivation): Boolean {
        val answer = permissions.request(HomeEvent.RequestVpnPermission)
        if (answer == null) {
            notices.send(WAIT_FOR_ANDROID)
            return false
        }
        if (answer.await()) return true
        when {
            !valid(target) -> changed()
            target.replacing -> notices.send("Android не разрешил запуск VPN. Источник не изменён.")
            else -> controller.onPermissionDenied(target.epoch)
        }
        return false
    }

    /** Re-check the mounted owner and revision at the last suspension point before handing over to the engine. */
    suspend fun startEngine(target: HomeActivation, quick: QuickAttempt? = null): Boolean {
        val profile = target.profile
        val routes = selectRoutes(target, quick) ?: return false
        val ownerId = routes.owner
        val nodes = routes.effective
        val library = repository.readLibrary()
        val (profiles, groups) = library
        val settings = settingsStore.settings.first()
        if (!routes.matches(library) ||
            ExpertVpnSession.isOwned ||
            quick?.result?.isCompleted == true ||
            !target.current(controller.intentEpoch, controller.snapshot.value, settings, library, selected = true)
        ) {
            return false
        }
        expertCoordinator.noteSimpleModeIntent()
        AlwaysOnOffer.cancel(appContext)
        CrashTrail.mark("ui startEngine profile=${profile.id} mode=${target.mode} routes=$ownerId")
        LerNetLog.i("LerNet.Home", "ui startEngine profile=${profile.id} mode=${target.mode} routes=$ownerId")
        controller.applyFolderSelection(settings, groups, profiles, profile.id)
        target.restartAt?.let { return controller.reapplyRoutes(profile, nodes, it) }
        controller.connect(
            profile,
            nodes,
            target.mode,
            settings = ConnectionSettings(
                logLevel = settings.logLevel,
                defaults = settings.engineDefaults,
                healthUrl = settings.healthUrl,
            ),
            quick = quick,
            expectedEpoch = target.epoch,
            userProxy = LocalProxyAccess.forUserProxy(settings.proxyUsername, settings.proxyPassword),
        )
        return true
    }

    private suspend fun selectRoutes(target: HomeActivation, quick: QuickAttempt?): ProfileRoutes? {
        if (quick?.result?.isCompleted == true || !valid(target)) return null
        val profile = target.profile
        val routes = repository.routes.profileRoutes(profile.id)?.takeIf { it.profile == profile } ?: return null
        if (quick?.result?.isCompleted == true || !persistSelection(target)) return null
        return routes
    }
}

internal const val SOURCE_CHANGED = "Сеанс или источник изменился. Выберите источник заново."
internal const val WAIT_FOR_ANDROID = "Дождитесь ответа на открытый запрос Android."

internal fun isSessionActive(state: ConnectionState): Boolean =
    state == ConnectionState.CONNECTING ||
        state == ConnectionState.RECONNECTING ||
        state == ConnectionState.CONNECTED
