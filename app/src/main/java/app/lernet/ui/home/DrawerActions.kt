package app.lernet.ui.home

import app.lernet.config.model.FolderConnection
import app.lernet.config.model.FolderRemoval
import app.lernet.config.model.Profile
import app.lernet.config.repo.ProfileRemoval
import app.lernet.config.subscription.SubscriptionEntry
import app.lernet.config.subscription.SubscriptionNotices
import app.lernet.engine.boost.BoostRuntime
import app.lernet.ui.controls.BoostLaunch
import kotlinx.coroutines.flow.Flow

data class DrawerActions(
    val files: DrawerFiles,
    val profiles: DrawerProfiles,
    val folders: DrawerFolders,
    val onProbe: (List<String>) -> Unit,
    val connection: DrawerConnection = DrawerConnection(),
    val subscriptions: DrawerSubscriptions = DrawerSubscriptions(),
    val managementOnly: Boolean = false,
    val expertActive: Boolean = false,
) {
    fun openProfile(id: String) {
        if (managementOnly) profiles.onConfig(id) else profiles.onSelect(id)
    }
}

data class DrawerFiles(
    val onImport: () -> Unit,
    val onImportIntoGroup: (String) -> Unit,
    val onImportArchive: () -> Unit,
    val onExportAll: () -> Unit,
    val onExportGroup: (String) -> Unit,
)

data class DrawerProfiles(
    val onSelect: (String) -> Unit,
    val onConfig: (String) -> Unit,
    val onRoutes: (String) -> Unit,
    val onDelete: (ProfileRemoval) -> Unit,
    val onDuplicate: (Profile) -> Unit,
    val onRename: (String, String) -> Unit,
    val onMoveProfile: (String, String?, Int) -> Unit,
    val onReorderUngrouped: (String, String) -> Unit,
)

data class DrawerFolders(
    val onCreateGroup: (String) -> Unit,
    val onGroupRoutes: (String) -> Unit,
    val onRenameGroup: (String, String) -> Unit,
    val onDeleteGroup: (FolderRemoval) -> Unit,
    val onSetAutoFailover: (String, Boolean) -> Unit,
    val onMoveGroup: (String, Int) -> Unit,
    val onSelectFolder: (String) -> Unit = {},
)

class DrawerConnection(
    val onFolderSettings: (String, Boolean, FolderConnection) -> Unit = { _, _, _ -> },
    val onApplyFolder: ((String, Boolean, FolderConnection) -> Unit)? = null,
    val onChooseBoost: ((String, Boolean, FolderConnection) -> Unit)? = null,
    val boostRuntime: BoostRuntime? = null,
    val boostLaunch: BoostLaunch? = null,
)

class DrawerSubscriptions(
    val onRefreshSubscription: (String) -> Unit = {},
    val subscriptionEntry: (String) -> SubscriptionEntry? = { null },
    val scheduleSubscription: (suspend (String, Int?) -> SubscriptionEntry)? = null,
    val waitForConnection: (suspend (String, Boolean) -> SubscriptionEntry)? = null,
    val subscriptionNotices: Flow<SubscriptionNotices>? = null,
)
