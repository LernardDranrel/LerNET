package app.lernet.ui.home

import android.content.Context
import app.lernet.LerNetApp
import app.lernet.config.model.Group
import app.lernet.engine.AppliedRoutes
import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionState
import app.lernet.engine.EngineCleanup
import app.lernet.engine.SimplePathOrigin
import app.lernet.engine.log.CrashTrail
import app.lernet.engine.pathOrigin
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.redact.LerNetLog
import app.lernet.vpn.expert.ExpertVpnSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/** Decide whether a selection is a preference change, an edited folder or a request to restart. */
internal class HomeSelection(
    private val appContext: Context,
    private val library: HomeLibrary,
    private val controller: ConnectionController,
    private val launch: HomeLaunch,
    private val overlay: MutableStateFlow<HomeOverlay>,
    private val state: StateFlow<HomeUiState>,
    private val notices: SendChannel<String>,
) {
    private suspend fun changed() = notices.send(SOURCE_CHANGED)

    suspend fun handle(intent: HomeIntent.Connection) {
        when (intent) {
            HomeIntent.ToggleConnect -> toggleConnect()
            HomeIntent.Disconnect -> disconnect()
            HomeIntent.RequestModeApply -> requestModeApply()
            is HomeIntent.SelectProfile -> requestSelect(intent.id)
            is HomeIntent.SelectFolder -> {
                val shown = state.value
                val folder = shown.groups.firstOrNull { it.id == intent.id } ?: return
                val member = launch.folderMember(folder, shown.profiles) ?: return
                requestSelect(member, folder.id)
            }
            is HomeIntent.ChooseBoostFolder -> chooseBoostFolder(intent)
        }
    }

    suspend fun saveFolder(intent: HomeIntent.SetFolderConnection) {
        val shown = intent.shown
        val group = shown.groups.singleOrNull { it.id == intent.id } ?: return changed()
        val path = shown.snapshot.pathOrigin(shown.intentEpoch)
        if (intent.reconnect && !canReconnect(path, group.id, shown)) return changed()
        val stored = try {
            library.writes.withLock {
                library.repository.folders.setConnectionIfCurrent(group, shown.profiles, intent.autoSwap, intent.policy)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            notices.send("Не удалось сохранить настройки папки. Подключение оставлено без изменений.")
            return
        }
        if (!stored) {
            notices.send("Папка изменилась. Откройте настройки заново.")
        } else if (intent.reconnect) {
            try {
                applySavedFolder(intent, group, path)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notices.send("Настройки сохранены. Не удалось проверить текущий сеанс. Проверьте подключение на пульте.")
            }
        }
    }

    private fun canReconnect(path: SimplePathOrigin, groupId: String, shown: HomeUiState) =
        path.live && path == controller.snapshot.value.pathOrigin(controller.intentEpoch) &&
            shown.settings.selectedFolderId == groupId && !ExpertVpnSession.isOwned

    private suspend fun applySavedFolder(intent: HomeIntent.SetFolderConnection, group: Group, path: SimplePathOrigin) {
        val shown = intent.shown
        val profile = shown.profiles.singleOrNull { it.id == path.session.profileId } ?: return changed()
        val next = group.copy(autoFailover = intent.autoSwap, connection = intent.policy)
        val target = HomeActivation(shown.intentEpoch, shown.settings, profile, next, shown.snapshot, shown.inventory, restartAt = path)
        val saved = library.settingsStore.settings.first()
        if (target.mode != path.session.mode || saved.mode != shown.settings.mode) {
            notices.send("Настройки сохранены. Режим изменился, применим их при следующем подключении.")
            return
        }
        if (!launch.valid(target) || !controller.diagnostics.ownsLivePath(path, AppliedRoutes.source(profile))) {
            notices.send("Настройки сохранены. Сеанс изменился, применим их при следующем подключении.")
            return
        }
        launch.requestConnection(target)
    }

    private suspend fun requestSelect(id: String, folderId: String? = null) {
        val shown = state.value
        val live = controller.snapshot.value
        if (live.cleanup != EngineCleanup.NONE) return notices.send(live.vpnStatus.text)
        val profile = shown.profiles.firstOrNull { it.id == id } ?: return changed()
        val folder = folderId?.let { key -> shown.groups.firstOrNull { it.id == key && id in it.profileIds } ?: return changed() }
        val target = HomeActivation(controller.intentEpoch, shown.settings, profile, folder, live, shown.inventory)
        library.write { selectOrReview(target) }
    }

    private suspend fun chooseBoostFolder(intent: HomeIntent.ChooseBoostFolder) {
        val shown = intent.shown
        val epoch = shown.intentEpoch
        library.write {
            val current = shown.groups.singleOrNull { it.id == intent.id } ?: return@write changed()
            if (current.id == shown.settings.selectedFolderId ||
                current.profileIds.distinct().size < 2 ||
                !intent.policy.boost.enabled ||
                intent.policy.boost.validationError() != null
            ) {
                return@write changed()
            }

            val next = current.copy(autoFailover = intent.autoSwap, connection = intent.policy)
            val member = launch.folderMember(next, shown.profiles)
            val profile = shown.profiles.firstOrNull { it.id == member } ?: return@write changed()
            fun target(folder: Group) = HomeActivation(epoch, shown.settings, profile, folder, shown.snapshot, shown.inventory)
            if (!launch.valid(target(current)) ||
                !library.repository.folders.setConnectionIfCurrent(current, shown.profiles, intent.autoSwap, intent.policy)
            ) {
                return@write changed()
            }

            // Room may not have published the saved policy to the UI yet. Review that exact
            // revision and the member it selected, including when it is already running on its own.
            selectOrReview(target(next))
        }
    }

    /** Caller holds libraryWrites. Neither a folder pick nor a policy save consents to restarting. */
    private suspend fun selectOrReview(target: HomeActivation) {
        if (!launch.valid(target)) return changed()
        val saved = target.origin
        val current = launch.installed(controller.snapshot.value, saved)
        if (target.replacing && current.needsRestartFor(target.source)) {
            overlay.update { it.copy(review = HomeReview(target, HomeReview.Purpose.SWITCH, current)) }
        } else if (saved.selectedFolderId != target.folder?.id || saved.activeProfileId != target.profile.id) {
            if (!launch.persistSelection(target)) changed()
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

    suspend fun answerReview(intent: HomeIntent.AnswerReview) {
        val shown = overlay.getAndUpdate { if (it.review === intent.review) it.copy(review = null) else it }
        if (shown.review !== intent.review || !intent.accepted) return
        launch.requestConnection(intent.review.target)
    }

    private suspend fun toggleConnect() {
        val current = state.value
        val action = current.snapshot.vpnStatus.action
        if (action == VpnAction.WAIT) return
        // The connect / retry key may outlive its frame. It never means "stop".
        if (action == VpnAction.DISCONNECT) return changed()
        CrashTrail.mark("ui connect tap")
        launch.requestConnection()
    }

    private suspend fun disconnect() {
        val snapshot = controller.snapshot.value
        if (snapshot.vpnStatus.action != VpnAction.DISCONNECT) return
        LerNetLog.i("LerNet.Home", "ui disconnect state=${snapshot.state}")
        controller.disconnect()
        (appContext as LerNetApp).logStore.markClean()
    }
}
