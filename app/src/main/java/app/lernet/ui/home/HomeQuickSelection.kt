package app.lernet.ui.home

import app.lernet.config.model.LibraryLabels
import app.lernet.config.repo.LibrarySnapshot
import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.RunMode
import app.lernet.engine.policy.QuickAttempt
import app.lernet.engine.policy.QuickModeGate
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.QuickSwitch
import app.lernet.engine.policy.VpnStatus
import app.lernet.settings.AppSettings
import app.lernet.ui.expert.ExpertCoordinator
import app.lernet.vpn.expert.ExpertVpnSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

/** Reserve the Android permission launcher only when the reviewed source requires a restart. */
internal class HomeQuickSelection(
    private val library: HomeLibrary,
    private val controller: ConnectionController,
    private val launch: HomeLaunch,
    private val permissions: HomePermissions,
    private val expertCoordinator: ExpertCoordinator,
    scope: CoroutineScope,
) {
    val progress = QuickSwitch(scope)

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

    fun choose(id: String, folder: Boolean, name: String, review: QuickModeGate, shown: HomeUiState) =
        progress.pick(name, id, folder) {
            val epoch = shown.intentEpoch
            if (ExpertVpnSession.isOwned) return@pick QuickResult.Refused("Выходами управляет Эксперт.")
            val current = library.repository.readLibrary()
            val (profiles, groups) = current
            val folderId = id.takeIf { folder }
            val group = if (folder) groups.firstOrNull { it.id == id } else null
            val member = if (folder) {
                group?.let { launch.folderMember(it, profiles) }
            } else {
                profiles.firstOrNull { it.id == id }?.id
            }
            if (member == null) return@pick QuickResult.Refused("Источник больше не доступен.")
            val before = controller.snapshot.value
            val status = before.vpnStatus
            if (status == VpnStatus.STOPPING || status == VpnStatus.STOP_FAILED) return@pick QuickResult.Refused(status.text)
            val saved = library.settingsStore.settings.first()
            val reviewed = shown.profiles.firstOrNull { it.id == member } ?: return@pick QuickResult.Refused(SOURCE_CHANGED)
            val displayed = shown.groups.firstOrNull { it.id == folderId }
            val target = HomeActivation(epoch, shown.settings, reviewed, displayed, shown.snapshot, shown.inventory)
            if (group != displayed || !target.current(controller.intentEpoch, before, saved, current)) {
                return@pick QuickResult.Refused(SOURCE_CHANGED)
            }
            change(target, current, saved, before, review)
        }

    private suspend fun change(
        target: HomeActivation,
        current: LibrarySnapshot,
        saved: AppSettings,
        before: ConnectionSnapshot,
        review: QuickModeGate,
    ): QuickResult {
        val folderId = target.folder?.id
        val member = target.profile.id
        val status = before.vpnStatus
        val same = if (status == VpnStatus.OFF) {
            saved.activeProfileId == member
        } else {
            before.activeProfileId == member && target.replacing
        }
        if (target.epoch != controller.intentEpoch) return QuickResult.Refused(SOURCE_CHANGED)
        if (same && saved.selectedFolderId == folderId) return QuickResult.Current
        if (status == VpnStatus.OFF || same && !launch.installed(before, saved).needsRestartFor(target.source)) {
            expertCoordinator.noteSimpleModeIntent()
            return if (launch.valid(target) && launch.persistSelection(target)) {
                QuickResult.Selected
            } else {
                QuickResult.Refused(SOURCE_CHANGED)
            }
        }
        return restart(target, current, before.mode, review)
    }

    private suspend fun restart(
        target: HomeActivation,
        current: LibrarySnapshot,
        mode: RunMode,
        review: QuickModeGate,
    ): QuickResult {
        if (mode != target.mode) {
            val labels = LibraryLabels(current.profiles, current.groups)
            val profiles = if (target.folder == null) labels.standaloneProfiles else labels.profiles
            val folder = labels.folders[target.folder?.id]
            if (!review.confirm(profiles.getValue(target.profile.id), folder, target.mode, target.source.boost)) {
                return QuickResult.Cancelled
            }
            if (!launch.valid(target)) return QuickResult.Refused(SOURCE_CHANGED)
        }
        if (!launch.changingSource.tryLock()) return QuickResult.Refused(WAIT_FOR_ANDROID)
        val attempt = controller.reserveQuick(target.profile.id, target.epoch)
        return try {
            try {
                if (attempt.result.isActive && target.mode == RunMode.FULL_VPN) awaitQuickPermission(attempt)
                if (attempt.result.isActive && !launch.startEngine(target, attempt)) attempt.refuse(SOURCE_CHANGED)
            } finally {
                launch.changingSource.unlock()
            }
            attempt.await()
        } finally {
            attempt.refuse("Выбор конфига завершён.")
        }
    }
}
