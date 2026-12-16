package app.lernet.desktop

import app.lernet.config.model.FolderConnection
import app.lernet.engine.RunMode
import app.lernet.engine.policy.FolderReadings
import app.lernet.engine.policy.QuickAttempt
import app.lernet.engine.policy.QuickModeGate
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.SessionSource
import app.lernet.engine.policy.VpnStatus

/** A user chooses a cassette or a folder. The review and the eventual command must refer to the same member. */
internal class DesktopChoices(
    private val liveSession: DesktopSession,
    private val changes: DesktopSwitch,
    private val backups: DesktopBackups,
    private val workers: DesktopWorkers,
    private val finishConfirmedStop: () -> Unit,
) {
    private val shelf = liveSession.shelf
    private val connectLock = liveSession.lock
    private val state = liveSession.state
    private val tunnel = liveSession.tunnel

    internal fun selection(saved: StoredState, id: String, folder: Boolean, shown: TunnelSnapshot): WindowsSelection? =
        synchronized(connectLock) {
            val group = if (folder) saved.groups.firstOrNull { it.id == id } ?: return null else null
            val member = if (folder) folderMember(saved, id) ?: return null else id
            val profile = saved.profiles.firstOrNull { it.id == member } ?: return null
            val live = liveSession.active?.takeIf { liveSession.desired && it.nativeAttempt == shown.attemptId }
            val installed = live?.boost?.folderId
            val source = SessionSource(
                live?.profileId ?: saved.selectedProfileId, installed ?: saved.selectedFolderId,
                installed != null || live == null && saved.groups.any { it.id == saved.selectedFolderId && it.connection.boost.enabled }
            )
            WindowsSelection(
                saved, liveSession.generation.get(), profile, group, liveSession.activeOrRecovering(shown), shown.attemptId, source,
            )
        }

    internal fun choiceCurrent(choice: WindowsSelection) = liveSession.choiceCurrent(choice)

    internal fun select(choice: WindowsSelection): Boolean {
        if (choice.restart) return changes.select(choice)
        return synchronized(connectLock) {
            synchronized(shelf) {
                if (!choiceCurrent(choice)) {
                    shelf.showMessage("Сеанс или источник изменился. Выберите источник заново.")
                    false
                } else {
                    choice.before == choice.updated || shelf.change { choice.updated }
                }
            }
        }
    }

    fun select(profileId: String) {
        selection(state.value.saved, profileId, false, tunnel.state.value)?.let { select(it) }
    }

    private fun folderMember(saved: StoredState, id: String): String? {
        val folder = saved.groups.firstOrNull { it.id == id } ?: return null
        val members = saved.profiles.filter { it.groupId == id }.map { it.id }
        val current = saved.selectedProfileId?.takeIf { it in members && liveSession.desired }
        return current ?: folderReadings(saved).order(folder.connection, members, nowMs = System.currentTimeMillis()).firstOrNull()
    }

    internal suspend fun quickSelect(
        id: String,
        folder: Boolean,
        review: QuickModeGate? = null,
        shown: StoredState = state.value.saved,
    ): QuickResult {
        val expected = liveSession.generation.get()
        val ui = synchronized(connectLock) {
            finishConfirmedStop()
            state.value
        }
        val saved = ui.saved
        if (shown != saved) return QuickResult.Refused("Библиотека изменилась. Выберите источник заново.")
        val initial = tunnel.state.value
        val choice = selection(saved, id, folder, initial) ?: return QuickResult.Refused("Источник больше не доступен.")
        val status = ui.vpnStatus(initial)
        refusal(choice, expected, status)?.let { return QuickResult.Refused(it) }
        return useChoice(choice, status, review)
    }

    private fun refusal(choice: WindowsSelection, generation: Long, status: VpnStatus) = when {
        choice.generation != generation -> "Состояние сеанса изменилось."
        liveSession.expertReserved.value -> "Выходами управляет Эксперт."
        status == VpnStatus.STOPPING || status == VpnStatus.STOP_FAILED -> status.text
        workers.busy -> "Уже выполняется переключение."
        else -> null
    }

    private suspend fun useChoice(choice: WindowsSelection, status: VpnStatus, review: QuickModeGate?): QuickResult {
        val member = choice.profile.id
        val saved = choice.before
        val folderId = choice.folder?.id
        val same = if (status == VpnStatus.OFF) saved.selectedProfileId == member else liveSession.running()?.profileId == member
        if (same && saved.selectedFolderId == folderId) return QuickResult.Current
        if (status == VpnStatus.OFF || same && !choice.restart) {
            return if (select(choice)) QuickResult.Selected else QuickResult.Refused(state.value.message)
        }
        val refusal = changes.restriction()?.let { QuickResult.Refused(it) } ?: confirmMode(choice, review)
        if (refusal != null) return refusal
        val attempt = QuickAttempt(member)
        if (!changes.select(choice, attempt)) attempt.refuse("Не удалось начать переключение.")
        return attempt.await()
    }

    private suspend fun confirmMode(choice: WindowsSelection, review: QuickModeGate?): QuickResult? {
        val saved = choice.before
        val member = choice.profile.id
        val folderId = choice.folder?.id
        val activeMode = liveSession.runningMode()
        if (choice.needsElevation &&
            (
                choice.profile.modeOverride == RunMode.FULL_VPN.name ||
                    !DesktopStartup.needsElevation(saved, elevated = false) ||
                    activeMode == RunMode.FULL_VPN
                )
        ) {
            return QuickResult.Refused(
                "Для VPN этого конфига нужны права администратора. Откройте настройки подключения LerNET и запросите права."
            )
        }
        if (activeMode == null || activeMode == choice.mode) return null
        if (review == null) return QuickResult.Refused("Сначала подтверди смену режима в LerNET.")
        val labels = saved.libraryLabels()
        val nameForReview = if (folderId != null) labels.profiles.getValue(member) else labels.standaloneProfiles.getValue(member)
        val accepted = review.confirm(nameForReview, labels.folders[folderId], choice.mode, choice.target.boost)
        // The folder may have been refreshed or connectivity may have changed while the panel was open.
        return when {
            !accepted -> QuickResult.Cancelled
            liveSession.runningMode() != activeMode || !choiceCurrent(choice) ->
                QuickResult.Refused("Сеанс или источник изменился. Выберите источник заново.")
            else -> null
        }
    }

    internal fun folderReadings(saved: StoredState = state.value.saved): FolderReadings = backups.readings(saved)

    /** Set the policy first, then resolve the exact member for the ordinary source-change review. */
    internal fun prepareBoostFolder(
        expected: StoredState,
        shown: TunnelSnapshot,
        id: String,
        autoSwap: Boolean,
        policy: FolderConnection,
    ): WindowsSelection? = shelf.withSession {
        fun changed(): WindowsSelection? {
            shelf.showMessage("Папка или сеанс изменились. Проверьте источник ещё раз.")
            return null
        }
        val group = expected.groups.singleOrNull { it.id == id } ?: return@withSession changed()
        val before = selection(expected, id, true, shown)
        if (before == null || !choiceCurrent(before)) return@withSession changed()
        val enoughMembers = expected.profiles.count { it.groupId == id } >= 2
        if (!enoughMembers || expected.selectedFolderId == id || !policy.boost.enabled || policy.boost.validationError() != null) {
            return@withSession changed()
        }
        val next = group.copy(autoSwap = autoSwap, connection = policy)
        if (next != group && !setFolderConnection(id, autoSwap, policy)) return@withSession null
        val current = state.value.saved
        if (current.groups.singleOrNull { it.id == id } != next) return@withSession changed()
        selection(current, id, true, shown)?.takeIf(::choiceCurrent) ?: changed()
    }

    private fun changedFolder(): Boolean {
        shelf.showMessage("Папка или сеанс изменились. Проверьте источник ещё раз.")
        return false
    }

    fun setFolderConnection(
        id: String,
        autoSwap: Boolean,
        policy: FolderConnection,
        expected: StoredState = state.value.saved,
    ): Boolean = shelf.withSession {
        val current = state.value.saved
        val group = expected.groups.singleOrNull { it.id == id } ?: return@withSession changedFolder()
        fun members(library: StoredState) = library.profiles.filter { it.groupId == id }
        if (group !in current.groups || members(expected) != members(current)) return@withSession changedFolder()
        val updated = group.copy(autoSwap = autoSwap, connection = policy)
        shelf.change { saved ->
            saved.copy(groups = saved.groups.map { if (it.id == id) updated else it })
        }
    }

    /** A later launch of the same cassette, or a later edit to its folder, needs a new review. */
    fun applyFolderConnection(
        id: String,
        autoSwap: Boolean,
        policy: FolderConnection,
        expected: StoredState = state.value.saved,
        shown: TunnelSnapshot = tunnel.state.value,
    ): Boolean = shelf.withSession {
        val active = liveSession.running()
        if (active == null || !liveSession.wants(active.intentGeneration)) return@withSession changedFolder()
        if (shown.status != TunnelStatus.RUNNING || active.nativeAttempt != shown.attemptId) return@withSession changedFolder()
        if (expected != state.value.saved || expected.selectedFolderId != id) return@withSession changedFolder()
        if (!setFolderConnection(id, autoSwap, policy, expected)) return@withSession false
        val offer = WindowsFolderApply(active, state.value.saved, id)
        if (!offer.ready || !changes.apply(offer)) {
            shelf.showMessage("Настройки сохранены. Применим их при следующем подключении.")
        }
        true
    }
}
