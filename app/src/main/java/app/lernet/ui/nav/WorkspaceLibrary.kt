package app.lernet.ui.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lernet.config.model.Profile
import app.lernet.config.repo.RouteOwners
import app.lernet.engine.ConnectionState
import app.lernet.ui.components.InstrumentMessages
import app.lernet.ui.controls.BoostLaunch
import app.lernet.ui.controls.LibraryCopyStrip
import app.lernet.ui.controls.LibraryUndoStrip
import app.lernet.ui.home.ConfigDrawer
import app.lernet.ui.home.DrawerActions
import app.lernet.ui.home.DrawerCatalog
import app.lernet.ui.home.DrawerConnection
import app.lernet.ui.home.DrawerFiles
import app.lernet.ui.home.DrawerFolders
import app.lernet.ui.home.DrawerProfiles
import app.lernet.ui.home.DrawerSubscriptions
import app.lernet.ui.home.DrawerWindow
import app.lernet.ui.home.HomeIntent
import app.lernet.ui.home.HomeViewModel
import kotlinx.coroutines.delay

@Composable
internal fun AppWorkspace.WorkspaceLibrary(archives: WorkspaceArchives, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        ModalNavigationDrawer(
            drawerState = drawer.state,
            gesturesEnabled = !drawer.dragging,
            drawerContent = { LibraryPanel(archives) },
            content = content,
        )
        if (!drawer.headingToLibrary) {
            LibraryReceipts(
                homeViewModel, homeState.profiles, ::openAppPage,
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(10.dp)
            )
        }
    }
}

@Composable
private fun AppWorkspace.LibraryPanel(archives: WorkspaceArchives) {
    ConfigDrawer(
        DrawerCatalog(
            homeState.profiles,
            groups = homeState.groups,
            activeProfileId = homeState.activeProfile?.id,
            probes = homeState.probes,
            activeFolderId = homeState.settings.selectedFolderId,
            vpnStatus = homeState.snapshot.vpnStatus,
            personalRules = homeState.personalRules,
            folderReadings = homeViewModel.diagnostics::folderReadings,
            liveProfileId = homeState.snapshot.activeProfileId.takeIf {
                homeState.snapshot.state == ConnectionState.CONNECTED
            },
        ),
        actions = drawerActions(archives),
        window = DrawerWindow(
            onDragActiveChange = { drawer.dragging = it },
            visible = drawer.headingToLibrary,
            onClose = drawer::close,
            choosingSource = drawer.choosingSource && expert.control == null,
            drawerState = drawer.state,
        ),
        footer = {
            InstrumentMessages(drawer.librarySnackbar)
            if (drawer.headingToLibrary) LibraryReceipts(homeViewModel, homeState.profiles, ::openAppPage)
        },
    )
}

private fun AppWorkspace.drawerActions(archives: WorkspaceArchives) = DrawerActions(
    files = DrawerFiles(
        onImport = { openAppPage(Dest.Import.of()) },
        onImportIntoGroup = { group -> openAppPage(Dest.Import.of(group)) },
        onImportArchive = {
            drawer.close()
            archives.restore()
        },
        onExportAll = {
            drawer.close()
            archives.export(null)
        },
        onExportGroup = { group ->
            drawer.close()
            archives.export(group)
        },
    ),
    profiles = profileActions(),
    folders = folderActions(),
    connection = connectionActions(),
    subscriptions = DrawerSubscriptions(
        onRefreshSubscription = { homeViewModel.onIntent(HomeIntent.RefreshSubscription(it)) },
        subscriptionEntry = homeViewModel::subscriptionEntry,
        scheduleSubscription = homeViewModel::scheduleSubscription,
        waitForConnection = homeViewModel::waitForSubscriptionConnection,
        subscriptionNotices = homeViewModel.subscriptionNotices,
    ),
    onProbe = { homeViewModel.onIntent(HomeIntent.ProbeProfiles(it)) },
    managementOnly = expert.mode || expert.control != null,
    expertActive = expert.control != null,
)

private fun AppWorkspace.profileActions() = DrawerProfiles(
    onSelect = {
        homeViewModel.onIntent(HomeIntent.SelectProfile(it))
        drawer.close()
    },
    onConfig = { profile -> openAppPage(Dest.Config.of(profile)) },
    onRoutes = { profile -> openAppPage(Dest.Routes.of(profile)) },
    onDelete = { homeViewModel.onIntent(HomeIntent.DeleteProfile(it)) },
    onDuplicate = { homeViewModel.onIntent(HomeIntent.DuplicateProfile(it)) },
    onRename = { id, name -> homeViewModel.onIntent(HomeIntent.RenameProfile(id, name)) },
    onMoveProfile = { id, groupId, index -> homeViewModel.onIntent(HomeIntent.MoveProfile(id, groupId, index)) },
    onReorderUngrouped = { id, beforeId -> homeViewModel.onIntent(HomeIntent.ReorderUngrouped(id, beforeId)) },
)

private fun AppWorkspace.folderActions() = DrawerFolders(
    onCreateGroup = { name -> homeViewModel.onIntent(HomeIntent.CreateGroup(name)) },
    onGroupRoutes = { group -> openAppPage(Dest.Routes.of(RouteOwners.group(group))) },
    onRenameGroup = { id, name -> homeViewModel.onIntent(HomeIntent.RenameGroup(id, name)) },
    onDeleteGroup = { homeViewModel.onIntent(HomeIntent.DeleteGroup(it)) },
    onSetAutoFailover = { id, enabled -> homeViewModel.onIntent(HomeIntent.SetGroupAutoFailover(id, enabled)) },
    onMoveGroup = { id, index -> homeViewModel.onIntent(HomeIntent.MoveGroup(id, index)) },
    onSelectFolder = { id ->
        homeViewModel.onIntent(HomeIntent.SelectFolder(id))
        drawer.close()
    },
)

private fun AppWorkspace.connectionActions() = DrawerConnection(
    onFolderSettings = { id, swap, policy -> homeViewModel.onIntent(HomeIntent.SetFolderConnection(homeState, id, swap, policy)) },
    onApplyFolder = { id, swap, policy ->
        homeViewModel.onIntent(HomeIntent.SetFolderConnection(homeState, id, swap, policy, reconnect = true))
    },
    onChooseBoost = { id, swap, policy ->
        drawer.close()
        visits.open(Dest.Home.route, tab = true) {
            homeViewModel.onIntent(HomeIntent.ChooseBoostFolder(homeState, id, swap, policy))
        }
    },
    boostRuntime = homeViewModel.diagnostics.boostRuntime,
    boostLaunch = BoostLaunch(homeState.snapshot.counterGeneration, homeState.intentEpoch),
)

@Composable
private fun LibraryReceipts(
    home: HomeViewModel,
    profiles: List<Profile>,
    visit: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val copied by home.edits.copiedProfile.collectAsStateWithLifecycle()
    copied?.let { id ->
        val profile = profiles.singleOrNull { it.id == id && it.subscriptionUrl.isNullOrBlank() }
        LibraryCopyStrip(id, profile?.name, home.edits::consumeCopy, { visit(Dest.Config.of(it)) }, modifier)
        return
    }
    val undo by home.edits.undoOffer.collectAsStateWithLifecycle()
    if (undo == null) return
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        undo?.let { offer ->
            val accessibility = LocalAccessibilityManager.current
            LaunchedEffect(offer) {
                delay(
                    accessibility?.calculateRecommendedTimeoutMillis(
                        12_000L, containsIcons = true,
                        containsText = true, containsControls = true
                    ) ?: 12_000L
                )
                home.edits.dismissUndo(offer)
            }
            LibraryUndoStrip(offer.message, { home.edits.undo(offer) }, { home.edits.dismissUndo(offer) })
        }
    }
}
