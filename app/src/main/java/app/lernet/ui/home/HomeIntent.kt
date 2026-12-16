package app.lernet.ui.home

import app.lernet.config.model.FolderConnection
import app.lernet.config.model.FolderRemoval
import app.lernet.config.model.Profile
import app.lernet.config.repo.ProfileRemoval
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.EngineCleanup
import app.lernet.engine.FailoverBanner
import app.lernet.engine.SimpleModeOrigin
import app.lernet.settings.AppSettings

sealed class HomeIntent {
    // Input may contain a private link, a document URI or a complete configuration.
    final override fun toString(): String = "HomeIntent(${javaClass.simpleName})"

    /** A direct selection invalidates any queued Expert start immediately, before dispatch. */
    sealed class Connection : HomeIntent()

    data object ToggleConnect : Connection()
    data object Disconnect : Connection()
    data object RequestModeApply : Connection()
    data class SelectProfile(val id: String) : Connection()
    data class SelectFolder(val id: String) : Connection()
    class ChooseBoostFolder(
        val shown: HomeUiState,
        val id: String,
        val autoSwap: Boolean,
        val policy: FolderConnection,
    ) : Connection()

    data class StopSession(val origin: SimpleModeOrigin) : HomeIntent()
    class SetFolderConnection(
        val shown: HomeUiState,
        val id: String,
        val autoSwap: Boolean,
        val policy: FolderConnection,
        val reconnect: Boolean = false,
    ) : HomeIntent()

    class AnswerReview(val review: HomeReview, val accepted: Boolean) : HomeIntent()

    data class DismissBanner(val banner: FailoverBanner) : HomeIntent()

    sealed class Library : HomeIntent()

    class DeleteProfile(val target: ProfileRemoval) : Library()
    class DuplicateProfile(val reviewed: Profile) : Library()
    data class RenameProfile(val id: String, val name: String) : Library()
    data class CreateGroup(val name: String) : Library()
    data class RenameGroup(val id: String, val name: String) : Library()
    class DeleteGroup(val target: FolderRemoval) : Library()
    data class RefreshSubscription(val url: String) : Library()
    data class SetGroupAutoFailover(val id: String, val enabled: Boolean) : Library()
    data class MoveProfile(val id: String, val groupId: String?, val index: Int) : Library()
    data class MoveGroup(val id: String, val index: Int) : Library()
    data class ReorderUngrouped(val id: String, val beforeId: String) : Library()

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
