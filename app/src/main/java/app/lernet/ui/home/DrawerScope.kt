package app.lernet.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import app.lernet.config.model.Group
import app.lernet.config.model.LibraryLabels
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.config.subscription.SubscriptionNotices

/** Current library revision and its UI controls. Saveable fields are owned by the drawer, never by the catalog. */
internal class DrawerScope(
    val catalog: DrawerCatalog,
    val actions: DrawerActions,
    val window: DrawerWindow,
    val names: LibraryLabels,
    val search: DrawerSearch,
    val dialogs: DrawerDialogs,
    val subscriptionNotices: SubscriptionNotices?,
) {
    val profiles get() = catalog.profiles
    val groups get() = catalog.groups
    val choosingSource get() = window.choosingSource
    val hasItems get() = profiles.isNotEmpty() || groups.isNotEmpty()

    fun canMove(id: String) = profiles.any { it.id == id && !SubscriptionFolders.owned(it.subscriptionUrl) }

    fun activateFolder(group: Group) {
        search.finishSearch()
        val moving = dialogs.movingId
        when {
            moving != null -> {
                if (canMove(moving) && !SubscriptionFolders.owned(group.subscriptionUrl)) {
                    actions.profiles.onMoveProfile(moving, group.id, Int.MAX_VALUE)
                }
                dialogs.movingId = null
            }
            actions.managementOnly -> dialogs.openFolderSettings(group.id)
            group.profileIds.isNotEmpty() -> actions.folders.onSelectFolder(group.id)
            group.subscriptionUrl != null -> dialogs.openFolderSettings(group.id)
            else -> actions.files.onImportIntoGroup(group.id)
        }
    }

    fun activateProfile(id: String, folder: Group?) {
        search.finishSearch()
        val moving = dialogs.movingId
        if (moving == null) {
            actions.openProfile(id)
            return
        }
        dialogs.movingId = null
        if (!canMove(moving) || moving == id) return
        if (folder == null) {
            actions.profiles.onReorderUngrouped(moving, id)
        } else if (!SubscriptionFolders.owned(folder.subscriptionUrl)) {
            val target = folder.profileIds.indexOf(id)
            val source = folder.profileIds.indexOf(moving)
            if (target >= 0) actions.profiles.onMoveProfile(moving, folder.id, target - if (source in 0 until target) 1 else 0)
        }
    }

    fun handleKey(key: KeyEvent): Boolean = when {
        !window.visible || key.type != KeyEventType.KeyDown -> false
        key.isCtrlPressed && key.key == Key.F && hasItems -> {
            search.start()
            true
        }
        key.key == Key.Escape && dialogs.movingId != null -> {
            dialogs.movingId = null
            true
        }
        key.key == Key.Escape && search.searching -> {
            search.finishSearch()
            true
        }
        else -> false
    }
}

@Composable
internal fun rememberDrawerScope(catalog: DrawerCatalog, window: DrawerWindow, actions: DrawerActions): DrawerScope {
    val names = rememberLibraryLabels(catalog.profiles, catalog.groups)
    val search = rememberDrawerSearch(window.visible)
    val dialogs = rememberDrawerDialogs()
    val subscribed = !window.choosingSource && catalog.groups.any { SubscriptionFolders.owned(it.subscriptionUrl) }
    val notices = if (subscribed) actions.subscriptions.subscriptionNotices?.collectAsState(null)?.value else null
    val scope = DrawerScope(catalog, actions, window, names, search, dialogs, notices)
    LaunchedEffect(window.visible, window.choosingSource, dialogs.movingId, catalog.profiles) {
        val invalid = dialogs.movingId?.let { !scope.canMove(it) } == true
        if (!window.visible || window.choosingSource || invalid) dialogs.movingId = null
    }
    BackHandler(window.visible && (dialogs.movingId != null || search.searching || window.onClose != null)) {
        when {
            dialogs.movingId != null -> dialogs.movingId = null
            search.searching -> search.finishSearch()
            else -> window.onClose?.invoke()
        }
    }
    return scope
}
