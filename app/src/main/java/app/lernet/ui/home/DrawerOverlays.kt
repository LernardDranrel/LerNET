package app.lernet.ui.home

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import app.lernet.R
import app.lernet.config.model.FolderRemoval
import app.lernet.config.model.ProfileFacts
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.engine.boost.SavedBoostExits
import app.lernet.engine.text.ShelfReadings
import app.lernet.ui.controls.BoostSession
import app.lernet.ui.controls.CompareProfiles
import app.lernet.ui.controls.ComparisonSlot
import app.lernet.ui.controls.FolderBench
import app.lernet.ui.controls.FolderBenchState
import app.lernet.ui.controls.FolderConnectionDialog
import app.lernet.ui.controls.FolderControls
import app.lernet.ui.controls.FolderLibrary
import app.lernet.ui.controls.FolderPage
import app.lernet.ui.controls.FolderSession
import app.lernet.ui.controls.FolderSource
import app.lernet.ui.controls.MoveProfileDialog
import app.lernet.ui.controls.NameplateDialog
import app.lernet.ui.controls.RemoveLibraryFolder
import app.lernet.ui.controls.ShelfOrder
import app.lernet.ui.controls.SubscriptionActions
import app.lernet.ui.controls.SubscriptionDetails

@Composable
internal fun DrawerScope.DrawerOverlays() {
    CompareDialog()
    ConnectionDialog()
    FolderMenu()
    SubscriptionDialog()
    MoveDialog()
    FolderNameDialogs()
}

@Composable
private fun DrawerScope.CompareDialog() {
    dialogs.comparing?.let { origin ->
        val slots = remember(profiles, groups) {
            profiles.map { profile ->
                val outbound = profile.selectedOutbound()
                ComparisonSlot(
                    profile.id, names.profiles.getValue(profile.id),
                    names.owner(profile.id) ?: "Без папки",
                    outbound?.type?.uppercase().orEmpty()
                ) {
                    ProfileFacts.of(
                        outbound, profile.outbounds.size, profile.modeOverride,
                        profile.dnsPolicy.name, !profile.dnsJson.isNullOrBlank(), !profile.extensionsJson.isNullOrBlank(),
                        SubscriptionFolders.owned(profile.subscriptionUrl)
                    )
                }
            }
        }
        CompareProfiles(origin, slots) { dialogs.comparing = null }
    }
}

@Composable
private fun DrawerScope.ConnectionDialog() {
    groups.firstOrNull { it.id == dialogs.settingsGroup }?.let { group ->
        val members = remember(names, group.profileIds) {
            group.profileIds.mapNotNull { id -> names.profiles[id]?.let { id to it } }
        }
        FolderConnectionDialog(
            FolderSource(
                names.folders.getValue(group.id),
                members = members,
                initial = group.connection,
                autoSwap = group.autoFailover,
            ),
            session = FolderSession(
                folderId = group.id,
                boostRuntime = actions.connection.boostRuntime,
                boostSession = boostSession(remember(profiles) { SavedBoostExits.from(profiles) }),
                readings = catalog.folderReadings,
                liveProfileId = catalog.liveProfileId,
            ),
            initialPage = dialogs.folderPage,
            applyNow = actions.connection.onApplyFolder?.let { apply ->
                { swap, policy ->
                    apply(group.id, swap, policy)
                    dialogs.settingsGroup = null
                }
            },
            chooseFolder = actions.connection.onChooseBoost?.takeUnless { actions.managementOnly }?.let { choose ->
                { swap, policy ->
                    choose(group.id, swap, policy)
                    dialogs.settingsGroup = null
                }
            },
            close = { dialogs.settingsGroup = null },
        ) { swap, policy ->
            actions.connection.onFolderSettings(group.id, swap, policy)
            dialogs.settingsGroup = null
        }
    }
}

@Composable
private fun DrawerScope.FolderMenu() {
    groups.firstOrNull { it.id == dialogs.folderBench }?.let { group ->
        val position = groups.indexOfFirst { it.id == group.id }
        val url = group.subscriptionUrl?.takeIf { SubscriptionFolders.owned(it) }
        val readings = remember(group.profileIds, catalog.probes) { ShelfReadings.of(group.profileIds) { catalog.probes[it].shelfCheck() } }
        FolderBench(
            FolderBenchState(
                names.folders.getValue(group.id),
                readings = readings,
                autoSwap = group.autoFailover,
                folderId = group.id,
                members = group.profileIds,
                connection = group.connection,
                session = boostSession(),
                runtime = actions.connection.boostRuntime,
            ),
            controls = FolderControls(
                close = { dialogs.folderBench = null },
                probe = { actions.onProbe(group.profileIds) },
                settings = { dialogs.openFolderSettings(group.id) },
                boost = { dialogs.openFolderSettings(group.id, FolderPage.BOOST) },
                swap = { actions.folders.onSetAutoFailover(group.id, it) },
                rules = { actions.folders.onGroupRoutes(group.id) },
            ),
            library = FolderLibrary(
                add = if (url == null) ({ actions.files.onImportIntoGroup(group.id) }) else null,
                subscription = url?.let { { dialogs.subscriptionInfo = group.id } },
                refresh = url?.let { source -> { actions.subscriptions.onRefreshSubscription(source) } },
                export = { actions.files.onExportGroup(group.id) },
                rename = { dialogs.renameGroup = group.id },
                remove = { dialogs.deleteGroup = FolderRemoval(group) },
            ),
            order = ShelfOrder(
                earlier = if (position > 0) ({ actions.folders.onMoveGroup(group.id, position - 1) }) else null,
                later = if (position < groups.lastIndex) ({ actions.folders.onMoveGroup(group.id, position + 1) }) else null,
            ),
        )
    }
}

@Composable
private fun DrawerScope.SubscriptionDialog() {
    groups.firstOrNull { it.id == dialogs.subscriptionInfo }?.let { group ->
        group.subscriptionUrl?.let { url ->
            SubscriptionDetails(
                names.folders.getValue(group.id),
                url,
                group.profileIds.size,
                SubscriptionActions(
                    read = actions.subscriptions.subscriptionEntry,
                    request = actions.subscriptions.onRefreshSubscription,
                    schedule = actions.subscriptions.scheduleSubscription,
                    waitForConnection = actions.subscriptions.waitForConnection,
                ),
                subscriptionNotices,
            ) { dialogs.subscriptionInfo = null }
        }
    }
}

@Composable
private fun DrawerScope.MoveDialog() {
    profiles.firstOrNull { it.id == dialogs.chooseFolderFor }?.let { profile ->
        val destinations = groups.filterNot { SubscriptionFolders.owned(it.subscriptionUrl) }
        val from = destinations.firstOrNull { profile.id in it.profileIds }?.id
        MoveProfileDialog(
            names.profiles.getValue(profile.id), from,
            destinations.map { it.id to names.folders.getValue(it.id) },
            { dialogs.chooseFolderFor = null }, { target ->
                actions.profiles.onMoveProfile(profile.id, target, Int.MAX_VALUE)
                dialogs.chooseFolderFor = null
            }, choosePosition = {
                dialogs.chooseFolderFor = null
                search.finishSearch()
                dialogs.movingId = profile.id
            }
        )
    }
}

@Composable
private fun DrawerScope.FolderNameDialogs() {
    groups.firstOrNull { it.id == dialogs.renameGroup }?.let { group ->
        NameplateDialog(
            stringResource(R.string.rename), group.name, stringResource(R.string.save),
            { dialogs.renameGroup = null }
        ) { name ->
            actions.folders.onRenameGroup(group.id, name)
            dialogs.renameGroup = null
        }
    }
    dialogs.deleteGroup?.let { target ->
        RemoveLibraryFolder(target, { dialogs.deleteGroup = null }) {
            actions.folders.onDeleteGroup(target)
            dialogs.deleteGroup = null
        }
    }
    if (dialogs.creatingGroup) {
        NameplateDialog(
            stringResource(R.string.drawer_new_folder), "", stringResource(R.string.create_group),
            { dialogs.creatingGroup = false }
        ) { name ->
            actions.folders.onCreateGroup(name)
            dialogs.creatingGroup = false
        }
    }
}

private fun DrawerScope.boostSession(exits: SavedBoostExits? = null) = BoostSession(
    catalog.activeFolderId, catalog.vpnStatus, expert = actions.expertActive,
    launch = actions.connection.boostLaunch, savedExits = exits,
)
