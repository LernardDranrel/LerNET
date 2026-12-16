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
    val onSelect: (String) -> Unit,
    val onImport: () -> Unit,
    val onImportIntoGroup: (String) -> Unit,
    val onImportArchive: () -> Unit,
    val onExportAll: () -> Unit,
    val onExportGroup: (String) -> Unit,
    val onCreateGroup: (String) -> Unit,
    val onGroupRoutes: (String) -> Unit,
    val onRoutes: (String) -> Unit,
    val onConfig: (String) -> Unit,
    val onDelete: (ProfileRemoval) -> Unit,
    val onDuplicate: (Profile) -> Unit,
    val onRename: (String, String) -> Unit,
    val onProbe: (List<String>) -> Unit,
    val onMoveProfile: (String, String?, Int) -> Unit,
    val onRenameGroup: (String, String) -> Unit,
    val onDeleteGroup: (FolderRemoval) -> Unit,
    val onSetAutoFailover: (String, Boolean) -> Unit,
    val onMoveGroup: (String, Int) -> Unit,
    val onReorderUngrouped: (String, String) -> Unit,
    val onRefreshSubscription: (String) -> Unit = {},
    val managementOnly: Boolean = false,
    val onSelectFolder: (String) -> Unit = {},
    val onFolderSettings: (String, Boolean, FolderConnection) -> Unit = { _, _, _ -> },
    val onApplyFolder: ((String, Boolean, FolderConnection) -> Unit)? = null,
    val onChooseBoost: ((String, Boolean, FolderConnection) -> Unit)? = null,
    val boostRuntime: BoostRuntime? = null,
    val subscriptionEntry: (String) -> SubscriptionEntry? = { null },
    val scheduleSubscription: (suspend (String, Int?) -> SubscriptionEntry)? = null,
    val waitForConnection: (suspend (String, Boolean) -> SubscriptionEntry)? = null,
    val expertActive: Boolean = false,
    val boostLaunch: BoostLaunch? = null,
    val subscriptionNotices: Flow<SubscriptionNotices>? = null,
) {
    fun openProfile(id: String) {
        if (managementOnly) onConfig(id) else onSelect(id)
    }
}
