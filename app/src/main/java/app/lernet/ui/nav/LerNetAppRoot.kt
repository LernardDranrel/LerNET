package app.lernet.ui.nav

import android.Manifest
import android.app.Activity
import android.net.VpnService
import android.os.Build
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.lernet.LerNetApp
import app.lernet.R
import app.lernet.config.model.Profile
import app.lernet.config.repo.RouteOwners
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.engine.ConnectionState
import app.lernet.engine.log.CrashTrail
import app.lernet.engine.policy.ExpertPult
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.site.SiteCheck
import app.lernet.engine.site.SiteObservation
import app.lernet.log.rememberJournalExport
import app.lernet.ui.components.InstrumentMessages
import app.lernet.ui.config.ConfigEditorIntent
import app.lernet.ui.config.ConfigEditorScreen
import app.lernet.ui.config.ConfigEditorViewModel
import app.lernet.ui.controls.ArchiveExportDialog
import app.lernet.ui.controls.ArchiveReviewDialog
import app.lernet.ui.controls.BoostLaunch
import app.lernet.ui.controls.ExpertControl
import app.lernet.ui.controls.InspectorReading
import app.lernet.ui.controls.InstrumentAction
import app.lernet.ui.controls.InstrumentActions
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.LibraryCopyStrip
import app.lernet.ui.controls.LibraryUndoStrip
import app.lernet.ui.controls.SiteCheckWorkspace
import app.lernet.ui.controls.SubscriptionReviewHost
import app.lernet.ui.diag.DiagScreen
import app.lernet.ui.diag.DiagViewModel
import app.lernet.ui.diag.siteObservation
import app.lernet.ui.expert.ExpertBottomMenu
import app.lernet.ui.expert.ExpertRoute
import app.lernet.ui.expert.ExpertSection
import app.lernet.ui.expert.ExpertViewModel
import app.lernet.ui.home.ConfigDrawer
import app.lernet.ui.home.DrawerActions
import app.lernet.ui.home.HomeActivationDialogs
import app.lernet.ui.home.HomeEvent
import app.lernet.ui.home.HomeIntent
import app.lernet.ui.home.HomeScreen
import app.lernet.ui.home.HomeUiState
import app.lernet.ui.home.HomeViewModel
import app.lernet.ui.home.LibraryExportOffer
import app.lernet.ui.home.LibraryOpening
import app.lernet.ui.home.homeRouteOwnerId
import app.lernet.ui.home.selectedPathEvidence
import app.lernet.ui.importcfg.ArchiveStage
import app.lernet.ui.importcfg.ImportIntent
import app.lernet.ui.importcfg.ImportScreen
import app.lernet.ui.importcfg.ImportViewModel
import app.lernet.ui.launchSystemActivity
import app.lernet.ui.motion.motionTween
import app.lernet.ui.motion.rememberReduceMotion
import app.lernet.ui.motion.rememberSystemMotionReduced
import app.lernet.ui.network.NetworkObservationRoute
import app.lernet.ui.routes.RouteEditorEvent
import app.lernet.ui.routes.RouteEditorScreen
import app.lernet.ui.routes.RouteEditorViewModel
import app.lernet.ui.routes.RouteOwnerChoice
import app.lernet.ui.settings.AndroidUpdatePrompt
import app.lernet.ui.settings.AppsThroughVpnScreen
import app.lernet.ui.settings.SettingField
import app.lernet.ui.settings.SettingsIntent
import app.lernet.ui.settings.SettingsScreen
import app.lernet.ui.settings.SettingsViewModel
import app.lernet.ui.settings.SettingsWriteNotice
import app.lernet.ui.status.TraceScreen
import app.lernet.vpn.expert.ExpertVpnSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun LerNetAppRoot(openExits: Boolean = false, handled: () -> Unit = {}) {
    val homeViewModel: HomeViewModel = hiltViewModel()
    val homeState by homeViewModel.state.collectAsStateWithLifecycle()
    ObserveVpnPermission(homeViewModel)
    ReportDrawnWhen { !homeState.loading || homeState.libraryIssue != null }
    if (homeState.loading) {
        InstrumentAppearance(homeState.settings.interfaceScale, true) {
            LibraryOpening(homeState.libraryIssue, homeViewModel::retryLibrary, recovery = homeViewModel.recovery)
        }
        return
    }
    val navController = rememberNavController()
    val entry by navController.currentBackStackEntryAsState()
    val visits = rememberWorkspaceVisits(navController, entry)
    var expertContext by rememberSaveable { mutableStateOf(false) }
    val expertMode = when (entry?.destination?.route) {
        Dest.Expert.route -> true
        Dest.Home.route -> false
        else -> expertContext
    }
    // Audit N4: ☰ always opens the configs and folders, in both modes; Expert sections live in its bottom menu.
    // Audit G3: the Expert section is remembered for the whole session, a mode change does not reset it.
    var expertSection by rememberSaveable { mutableStateOf(ExpertSection.OVERVIEW) }
    val expertViewModel: ExpertViewModel = hiltViewModel()
    val expertState by expertViewModel.state.collectAsStateWithLifecycle()
    val reserved by ExpertVpnSession.ownership.collectAsStateWithLifecycle()
    val runtime = expertState.runtime
    val control = ExpertPult.controlStatus(runtime, reserved)?.let { status ->
        ExpertControl(status, runtime?.networkRecovering == true && runtime.networkReason != null, runtime?.appliedRevision) {
            visits.open(Dest.Expert.route) { expertSection = ExpertSection.OVERVIEW }
        }
    }
    LaunchedEffect(openExits, entry != null) {
        if (openExits && entry != null) {
            visits.open(Dest.Expert.route) { expertSection = ExpertSection.EXITS }
            handled()
        }
    }
    LaunchedEffect(expertMode) { expertContext = expertMode }
    val expertNow = rememberUpdatedState(expertMode)
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    DismissInputOnDrawerOpen(drawerState)
    var choosingSource by rememberSaveable { mutableStateOf(false) }
    var drawerDragActive by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun openLibrary() {
        choosingSource = false
        scope.launch { drawerState.open() }
    }
    fun chooseSource() {
        choosingSource = true
        scope.launch { drawerState.open() }
    }
    LaunchedEffect(drawerState.currentValue, drawerState.targetValue, control != null) {
        if (control != null || drawerState.isClosed && drawerState.targetValue == DrawerValue.Closed) choosingSource = false
    }
    fun openAppPage(route: String) {
        scope.launch { drawerState.close() }
        visits.open(route)
    }
    val snackbar = remember { SnackbarHostState() }
    val librarySnackbar = remember { SnackbarHostState() }
    (LocalContext.current.applicationContext as? LerNetApp)?.settingsWriter?.let { writer ->
        val writes by writer.status.collectAsStateWithLifecycle()
        val issue = writes.issues.lastOrNull()
        val route = entry?.destination?.route
        val inline = route == Dest.Settings.route || (route == Dest.Apps.route && issue?.field == SettingField.APPS)
        val drawer = drawerState.targetValue == DrawerValue.Open
        SettingsWriteNotice(issue, inline && !drawer, if (drawer) librarySnackbar else snackbar) {
            openAppPage(Dest.Settings.route)
        }
    }
    val pickerMissing = stringResource(R.string.expert_picker_missing)
    var exportRequest by remember { mutableStateOf<LibraryExportOffer?>(null) }
    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        homeViewModel.finishExport(uri)
    }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) homeViewModel.importTransfer(uri)
    }
    fun restoreArchive() {
        if (!launchSystemActivity { importFile.launch(arrayOf("*/*")) }) {
            val host = if (drawerState.targetValue == DrawerValue.Open) librarySnackbar else snackbar
            scope.launch { host.showSnackbar(pickerMissing) }
        }
    }
    val saveJournal = rememberJournalExport { homeViewModel.onIntent(HomeIntent.DismissLastLogs) }
    LaunchedEffect(homeViewModel) {
        homeViewModel.transferMessages.collect { message ->
            val host = if (drawerState.targetValue == DrawerValue.Open) librarySnackbar else snackbar
            host.showSnackbar(message)
        }
    }
    val archiveStage by homeViewModel.archive.collectAsStateWithLifecycle()
    val systemReduced = rememberSystemMotionReduced()
    InstrumentAppearance(homeState.settings.interfaceScale, homeState.settings.reduceMotion || systemReduced) {
        val panelRoute = entry?.destination?.route
        val atPanel = panelRoute == Dest.Home.route || panelRoute == Dest.Expert.route && expertSection == ExpertSection.OVERVIEW
        AndroidUpdatePrompt(
            available = atPanel &&
                drawerState.isClosed &&
                drawerState.targetValue == DrawerValue.Closed &&
                LocalWindowInfo.current.isWindowFocused,
        )
        visits.Confirmation()
        when (val offer = archiveStage) {
            is ArchiveStage.Reviewing -> ArchiveReviewDialog(offer.review, offer.expert, {
                homeViewModel.dismissArchive(offer)
            }) { links, replace ->
                homeViewModel.acceptArchive(offer, links, replace)
            }
            is ArchiveStage.Reading, ArchiveStage.Saving -> {
                val reading = offer is ArchiveStage.Reading
                InstrumentDialog(
                    onDismissRequest = { homeViewModel.dismissArchive(offer) },
                    title = { Text(stringResource(if (reading) R.string.archive_reading else R.string.archive_saving)) },
                    text = { LinearProgressIndicator() },
                    confirmButton = {
                        if (reading) InstrumentAuxKey({ homeViewModel.dismissArchive(offer) }) { Text(stringResource(R.string.cancel)) }
                    },
                )
            }
            null -> Unit
        }
        exportRequest?.let { offer ->
            ArchiveExportDialog(offer.contents, { exportRequest = null }) { options ->
                exportRequest = null
                homeViewModel.beginExport(offer, options) { name -> exportFile.launch(name) }
            }
        }
        val shareLogs: () -> Unit = { saveJournal(false) }
        var crashDeferred by rememberSaveable { mutableStateOf(false) }
        val acknowledgeCrash = { homeViewModel.onIntent(HomeIntent.DismissLastLogs) }
        PendingCrashDialog(
            visible = homeState.offerLastLogs && !crashDeferred,
            onSave = { saveJournal(true) },
            onClose = acknowledgeCrash,
            onDismissRequest = { crashDeferred = true },
        )
        // The library is also reachable from diagnostics, routes and settings.
        HomeActivationDialogs(homeState, homeViewModel::onIntent)
        SubscriptionReviewHost(homeViewModel.subscriptionApproval)
        Box(Modifier.fillMaxSize()) {
            ModalNavigationDrawer(
                drawerState = drawerState,
                gesturesEnabled = !drawerDragActive,
                drawerContent = {
                    ConfigDrawer(
                        drawerState = drawerState,
                        visible = drawerState.targetValue == DrawerValue.Open,
                        footer = {
                            // Private to the shelf so an old import receipt never covers the next tap.
                            InstrumentMessages(librarySnackbar)
                            if (drawerState.targetValue == DrawerValue.Open) {
                                LibraryReceipts(homeViewModel, homeState.profiles, ::openAppPage)
                            }
                        },
                        choosingSource = choosingSource && control == null,
                        onClose = { scope.launch { drawerState.close() } },
                        profiles = homeState.profiles,
                        personalRules = homeState.personalRules,
                        groups = homeState.groups,
                        activeProfileId = homeState.activeProfile?.id,
                        probes = homeState.probes,
                        onDragActiveChange = { drawerDragActive = it },
                        activeFolderId = homeState.settings.selectedFolderId,
                        folderReadings = homeViewModel::folderReadings,
                        liveProfileId = homeState.snapshot.activeProfileId.takeIf {
                            homeState.snapshot.state == ConnectionState.CONNECTED
                        },
                        vpnStatus = homeState.snapshot.vpnStatus,
                        actions = drawerActions(
                            homeViewModel,
                            shown = homeState,
                            visits = visits,
                            onImport = { visits.open(Dest.Import.of()) },
                            onImportIntoGroup = { groupId -> visits.open(Dest.Import.of(groupId)) },
                            onImportArchive = ::restoreArchive,
                            onExportAll = { exportRequest = homeViewModel.offerExport(null, homeState) },
                            onExportGroup = { groupId -> exportRequest = homeViewModel.offerExport(groupId, homeState) },
                            close = { scope.launch { drawerState.close() } },
                        ).copy(managementOnly = expertMode || control != null, expertActive = control != null),
                    )
                },
            ) {
                val route = entry?.destination?.route
                val secondary = route != null && route != Dest.Home.route && route != Dest.Expert.route
                val snapshot = homeState.snapshot
                val showExpert = control != null || expertMode && snapshot.vpnStatus == VpnStatus.OFF
                val readings = buildList {
                    if (showExpert) {
                        if (control != null) {
                            addAll(control.readings())
                        } else {
                            add(InspectorReading("Сеанс", "Эксперт выключен"))
                        }
                        add(InspectorReading("Библиотека", "${homeState.profiles.size} конфигов"))
                    } else {
                        addAll(homeState.selectedPathEvidence().readings(snapshot.waitingForNetwork))
                    }
                }
                SessionInspectorDrawer(
                    if (showExpert) "Эксперт" else "Проверка пути", readings,
                    if (showExpert) ({ openAppPage(Dest.Network.route) }) else null,
                    onJournal = { openAppPage(Dest.Diag.route) },
                    onTrace = if (!showExpert && homeState.activeProfile != null) ({ openAppPage(Dest.Trace.route) }) else null
                ) {
                    CompositionLocalProvider(
                        LocalWorkspaceStatus provides stripStatus(snapshot, homeState.activeProfile?.name, runtime, reserved)
                    ) {
                        val showSections = !expertMode && homeState.profiles.isNotEmpty()
                        WorkspaceFrame(secondary, showSections || (secondary && expertMode), header = {
                            WorkspaceToolbar(
                                expertMode, ::openLibrary, if (expertMode || !showSections) ({ openAppPage(Dest.Diag.route) }) else null,
                                { openAppPage(Dest.Settings.route) }, { openAppPage(Dest.Home.route) }, { openAppPage(Dest.Expert.route) }
                            )
                        }, footer = {
                            if (showSections) entry?.let { VpnSections(navController, it, homeState, visits) }
                            if (secondary && expertMode) {
                                ExpertBottomMenu(expertSection) { section ->
                                    visits.open(Dest.Expert.route) { expertSection = section }
                                }
                            }
                        }) {
                            CompositionLocalProvider(LocalAppSnackbar provides snackbar) {
                                AppNavHost(
                                    navController = navController,
                                    homeViewModel = homeViewModel,
                                    homeState = homeState,
                                    expertControl = control,
                                    onOpenDrawer = ::openLibrary,
                                    onChooseSource = ::chooseSource,
                                    expertSection = expertSection, onExpertSection = { expertSection = it },
                                    isExpert = { expertNow.value },
                                    onShareLogs = shareLogs,
                                    showCrashBanner = homeState.offerLastLogs && crashDeferred,
                                    onRestore = ::restoreArchive,
                                    onAddConfig = {
                                        val destination = homeState.groups.firstOrNull {
                                            it.id == homeState.settings.selectedFolderId && it.subscriptionUrl == null
                                        }?.id
                                            ?: homeState.groups.singleOrNull { it.subscriptionUrl == null }?.id
                                        navController.navigate(Dest.Import.of(destination))
                                    },
                                )
                            }
                            // Audit G6: one snackbar queue for the whole app. Expert shows it above its bottom menu itself.
                            if (route != Dest.Expert.route) {
                                InstrumentMessages(
                                    hostState = snackbar,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .navigationBarsPadding()
                                        .padding(bottom = 16.dp),
                                )
                            }
                        }
                    }
                }
            }
            if (drawerState.targetValue != DrawerValue.Open) {
                LibraryReceipts(
                    homeViewModel, homeState.profiles, ::openAppPage,
                    Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(10.dp)
                )
            }
        }
        homeState.libraryIssue?.let { LibraryOpening(it, homeViewModel::retryLibrary, overlay = true, recovery = homeViewModel.recovery) }
    }
}

@Composable
internal fun PendingCrashDialog(
    visible: Boolean,
    onSave: () -> Unit,
    onClose: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    if (!visible) return
    InstrumentDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(R.string.crash_title)) },
        scroll = rememberScrollState(),
        text = { Text(stringResource(R.string.crash_body)) },
        confirmButton = {
            InstrumentActions(
                listOf(
                    InstrumentAction(stringResource(R.string.share_last_log), onSave, tag = "crash_save", primary = true),
                    InstrumentAction(stringResource(R.string.dismiss_crash), onClose, tag = "crash_dismiss"),
                )
            )
        },
    )
}

@Composable
internal fun ObserveVpnPermission(homeViewModel: HomeViewModel) {
    val context = LocalContext.current
    val vpnLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        homeViewModel.onVpnPermissionResult(result.resultCode == Activity.RESULT_OK)
    }
    val quickVpnLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        homeViewModel.onQuickVpnPermissionResult(it.resultCode == Activity.RESULT_OK)
    }
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> homeViewModel.onNotificationPermissionResult(granted) }
    LaunchedEffect(homeViewModel) {
        homeViewModel.events.collect { event ->
            when (event) {
                HomeEvent.RequestVpnPermission, HomeEvent.RequestQuickVpnPermission -> {
                    val quick = event == HomeEvent.RequestQuickVpnPermission
                    val deliver = if (quick) homeViewModel::onQuickVpnPermissionResult else homeViewModel::onVpnPermissionResult
                    try {
                        val prepare = VpnService.prepare(context)
                        CrashTrail.mark("ui vpn permission needed=${prepare != null}")
                        if (prepare == null) {
                            deliver(true)
                        } else if (quick) {
                            quickVpnLauncher.launch(prepare)
                        } else {
                            vpnLauncher.launch(prepare)
                        }
                    } catch (_: RuntimeException) {
                        deliver(false)
                    }
                }
                HomeEvent.RequestNotificationPermission -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        try {
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } catch (_: RuntimeException) {
                            homeViewModel.onNotificationPermissionResult(false)
                        }
                    } else {
                        homeViewModel.onNotificationPermissionResult(true)
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryReceipts(
    home: HomeViewModel,
    profiles: List<Profile>,
    visit: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val copied by home.libraryCopy.collectAsStateWithLifecycle()
    copied?.let { id ->
        val profile = profiles.singleOrNull { it.id == id && it.subscriptionUrl.isNullOrBlank() }
        LibraryCopyStrip(id, profile?.name, home::consumeCopy, { visit(Dest.Config.of(it)) }, modifier)
        return
    }
    val undo by home.libraryUndo.collectAsStateWithLifecycle()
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
                home.dismissUndo(offer)
            }
            LibraryUndoStrip(offer.message, { home.undo(offer) }, { home.dismissUndo(offer) })
        }
    }
}

private fun drawerActions(
    homeViewModel: HomeViewModel,
    shown: HomeUiState,
    visits: WorkspaceVisits,
    onImport: () -> Unit,
    onImportIntoGroup: (String) -> Unit,
    onImportArchive: () -> Unit,
    onExportAll: () -> Unit,
    onExportGroup: (String) -> Unit,
    close: () -> Unit,
): DrawerActions = DrawerActions(
    boostRuntime = homeViewModel.boostRuntime,
    boostLaunch = BoostLaunch(shown.snapshot.counterGeneration, shown.intentEpoch),
    onSelectFolder = { id ->
        homeViewModel.onIntent(HomeIntent.SelectFolder(id))
        close()
    },
    onFolderSettings = { id, swap, policy -> homeViewModel.onIntent(HomeIntent.SetFolderConnection(shown, id, swap, policy)) },
    onChooseBoost = { id, swap, policy ->
        close()
        visits.open(Dest.Home.route, tab = true) {
            homeViewModel.onIntent(HomeIntent.ChooseBoostFolder(shown, id, swap, policy))
        }
    },
    onApplyFolder = { id, swap, policy ->
        homeViewModel.onIntent(HomeIntent.SetFolderConnection(shown, id, swap, policy, reconnect = true))
    },
    onSelect = {
        homeViewModel.onIntent(HomeIntent.SelectProfile(it))
        close()
    },
    onImport = {
        close()
        onImport()
    },
    onImportIntoGroup = { groupId ->
        close()
        onImportIntoGroup(groupId)
    },
    onImportArchive = {
        close()
        onImportArchive()
    },
    onExportAll = {
        close()
        onExportAll()
    },
    onExportGroup = { id ->
        close()
        onExportGroup(id)
    },
    onCreateGroup = { name -> homeViewModel.onIntent(HomeIntent.CreateGroup(name)) },
    onGroupRoutes = { groupId ->
        close()
        visits.open(Dest.Routes.of(RouteOwners.group(groupId)))
    },
    onRoutes = { profileId ->
        close()
        visits.open(Dest.Routes.of(profileId))
    },
    onConfig = { profileId ->
        close()
        visits.open(Dest.Config.of(profileId))
    },
    onDelete = { homeViewModel.onIntent(HomeIntent.DeleteProfile(it)) },
    onDuplicate = { homeViewModel.onIntent(HomeIntent.DuplicateProfile(it)) },
    onRename = { id, name -> homeViewModel.onIntent(HomeIntent.RenameProfile(id, name)) },
    onProbe = { homeViewModel.onIntent(HomeIntent.ProbeProfiles(it)) },
    onMoveProfile = { id, groupId, index -> homeViewModel.onIntent(HomeIntent.MoveProfile(id, groupId, index)) },
    onRenameGroup = { id, name -> homeViewModel.onIntent(HomeIntent.RenameGroup(id, name)) },
    onDeleteGroup = { homeViewModel.onIntent(HomeIntent.DeleteGroup(it)) },
    onSetAutoFailover = { id, enabled -> homeViewModel.onIntent(HomeIntent.SetGroupAutoFailover(id, enabled)) },
    onMoveGroup = { id, index -> homeViewModel.onIntent(HomeIntent.MoveGroup(id, index)) },
    onReorderUngrouped = { id, beforeId -> homeViewModel.onIntent(HomeIntent.ReorderUngrouped(id, beforeId)) },
    onRefreshSubscription = { homeViewModel.onIntent(HomeIntent.RefreshSubscription(it)) },
    subscriptionEntry = homeViewModel::subscriptionEntry,
    subscriptionNotices = homeViewModel.subscriptionNotices,
    scheduleSubscription = homeViewModel::scheduleSubscription,
    waitForConnection = homeViewModel::waitForSubscriptionConnection,
)

@Composable
private fun AppNavHost(
    navController: NavHostController,
    homeViewModel: HomeViewModel,
    homeState: HomeUiState,
    expertControl: ExpertControl?,
    onOpenDrawer: () -> Unit,
    onChooseSource: () -> Unit,
    onShareLogs: () -> Unit,
    showCrashBanner: Boolean,
    onAddConfig: () -> Unit = {},
    onRestore: () -> Unit,
    expertSection: ExpertSection,
    onExpertSection: (ExpertSection) -> Unit,
    isExpert: () -> Boolean = { false },
) {
    val reduceMotion = rememberReduceMotion()
    var pendingInput by remember { mutableStateOf("") }
    val siteScope = rememberCoroutineScope()
    var siteCheck by remember { mutableStateOf<SiteCheck?>(null) }
    fun openSite(observation: SiteObservation? = null) {
        siteCheck?.stop()
        siteCheck = SiteCheck(siteScope, observation?.let { homeViewModel.siteExitNames()?.apply(it) ?: it })
        navController.navigate(Dest.SiteCheck.route) { launchSingleTop = true }
    }
    val enter = if (reduceMotion) {
        fadeIn(motionTween(true, 0))
    } else {
        fadeIn(motionTween(false, 200)) + slideInHorizontally(motionTween(false, 260)) { it / 6 }
    }
    val exit = if (reduceMotion) fadeOut(motionTween(true, 0)) else fadeOut(motionTween(false, 180))
    val popEnter = if (reduceMotion) fadeIn(motionTween(true, 0)) else fadeIn(motionTween(false, 200))
    val popExit = if (reduceMotion) {
        fadeOut(motionTween(true, 0))
    } else {
        fadeOut(motionTween(false, 180)) + slideOutHorizontally(motionTween(false, 240)) { it / 6 }
    }
    NavHost(
        navController = navController,
        startDestination = Dest.Home.route,
        enterTransition = { enter },
        exitTransition = { exit },
        popEnterTransition = { popEnter },
        popExitTransition = { popExit },
    ) {
        composable(Dest.Home.route) {
            val reading by homeViewModel.pathReading.collectAsStateWithLifecycle()
            HomeScreen(
                state = homeState,
                sessionTrail = homeViewModel.sessionTrail,
                pathReading = reading,
                boostRuntime = homeViewModel.boostRuntime,
                onJournalAt = { at ->
                    navController.navigate(Dest.Diag.route)
                    navController.currentBackStackEntry?.savedStateHandle?.set("journal_moment", at)
                },
                onIntent = homeViewModel::onIntent,
                onOpenDrawer = onOpenDrawer,
                onChooseSource = onChooseSource,
                onOpenSettings = { navController.navigate(Dest.Settings.route) },
                onOpenDiag = { navController.navigate(Dest.Diag.route) },
                onRefreshHop = homeViewModel::refreshHop,
                onCancelHop = homeViewModel::cancelHop,
                onOpenTrace = { navController.navigate(Dest.Trace.route) { launchSingleTop = true } },
                onOpenRoutes = { owner -> navController.navigate(Dest.Routes.of(owner)) { launchSingleTop = true } },
                onOpenConfig = { profile -> navController.navigate(Dest.Config.of(profile)) { launchSingleTop = true } },
                onOpenNetwork = { navController.navigate(Dest.Network.route) { launchSingleTop = true } },
                onOpenExpert = { navController.navigate(Dest.Expert.route) { launchSingleTop = true } },
                onCheckSite = { openSite() },
                expertControl = expertControl,
                showCrashBanner = showCrashBanner,
                onAddConfig = onAddConfig,
                onFirstImport = {
                    pendingInput = it
                    onAddConfig()
                }, onRestore = onRestore,
            )
        }
        composable(Dest.Expert.route) {
            ExpertRoute(
                reviewArchive = { homeViewModel.importTransfer(it, expert = true) },
                section = expertSection, onSectionChange = onExpertSection, onOpenDrawer = onOpenDrawer,
                onSettings = { navController.navigate(Dest.Settings.route) { launchSingleTop = true } },
                onOpenDiag = { navController.navigate(Dest.Diag.route) { launchSingleTop = true } },
                onNetwork = { navController.navigate(Dest.Network.route) { launchSingleTop = true } },
                onVpn = {
                    navController.navigate(Dest.Home.route) {
                        popUpTo(Dest.Home.route) { inclusive = true }
                        launchSingleTop = true
                    }
                },
                simpleActive = homeState.snapshot.state in setOf(
                    ConnectionState.CONNECTED,
                    ConnectionState.CONNECTING,
                    ConnectionState.RECONNECTING
                ),
            )
        }
        composable(Dest.Trace.route) {
            TraceScreen(
                homeState, homeViewModel::refreshHop, homeViewModel::cancelHop,
                onBack = { navController.popBackStack() },
                onJournal = { navController.navigate(Dest.Diag.route) { launchSingleTop = true } }
            )
        }
        composable(Dest.SiteCheck.route) {
            val rows by homeViewModel.siteRows.collectAsStateWithLifecycle()
            val recent = remember(rows, homeState.snapshot.runningSinceEpochMs, homeState.profiles) {
                val labels = homeViewModel.siteExitNames()
                rows.asReversed().mapNotNull { it.siteObservation()?.let { entry -> labels?.apply(entry) ?: entry } }
            }
            val owner = homeRouteOwnerId(homeState)
            SiteCheckWorkspace(
                null, recent, homeViewModel::siteContext, homeViewModel::siteProbeSession,
                retainedCheck = siteCheck,
                onBack = { navController.popBackStack() }, sourceVersion = homeState.profiles to homeState.groups,
                onOpenJournal = {
                    if (navController.previousBackStackEntry?.destination?.route == Dest.Diag.route) {
                        navController.popBackStack()
                    } else {
                        navController.navigate(Dest.Diag.route) { launchSingleTop = true }
                    }
                },
                onOpenRules = owner?.let { routeOwner ->
                    { navController.navigate(Dest.Routes.of(routeOwner)) { launchSingleTop = true } }
                }
            )
        }
        secondaryDestinations(
            navController, homeViewModel, onShareLogs, isExpert,
            takeInput = { pendingInput.also { pendingInput = "" } }, onCheckSite = { openSite(it) }
        )
    }
}

private fun NavGraphBuilder.secondaryDestinations(
    navController: NavHostController,
    homeViewModel: HomeViewModel,
    onShareLogs: () -> Unit,
    isExpert: () -> Boolean,
    takeInput: () -> String,
    onCheckSite: (SiteObservation) -> Unit,
) {
    composable(
        Dest.Import.route,
        arguments = listOf(
            navArgument(Dest.Import.FOLDER) {
                type = NavType.StringType
                nullable = true
                defaultValue = null
            }
        )
    ) {
        val library by homeViewModel.state.collectAsStateWithLifecycle()
        val vm: ImportViewModel = hiltViewModel()
        LaunchedEffect(vm) {
            takeInput().takeIf(String::isNotBlank)?.let { vm.onIntent(ImportIntent.SetInput(it, conceal = true)) }
        }
        val state by vm.state.collectAsStateWithLifecycle()
        ImportScreen(
            state = state,
            onIntent = vm::onIntent,
            onBack = { navController.popBackStack() },
            folders = library.groups.filter { it.subscriptionUrl.isNullOrBlank() }.map { it.id to it.name },
            dnsPolicy = library.settings.defaultDnsPolicy,
            onOpenRoutes = { id ->
                val latest = homeViewModel.state.value
                if (latest.profiles.any { it.id == id }) {
                    val owner = latest.groups.firstOrNull { id in it.profileIds }?.let {
                        RouteOwners.group(it.id)
                    } ?: id
                    navController.navigate(Dest.Routes.of(owner))
                }
            },
        )
    }
    composable(Dest.Settings.route) {
        val vm: SettingsViewModel = hiltViewModel()
        val state by vm.state.collectAsStateWithLifecycle()
        SettingsScreen(
            state = state,
            onIntent = vm::onIntent,
            onBack = { navController.popBackStack() },
            onShareLogs = onShareLogs,
            onOpenDiag = { navController.navigate(Dest.Diag.route) },
            onOpenNetwork = { navController.navigate(Dest.Network.route) { launchSingleTop = true } },
            onOpenApps = { navController.navigate(Dest.Apps.route) { launchSingleTop = true } },
            fromExpert = isExpert(),
        )
    }
    composable(Dest.Apps.route) {
        val vm: SettingsViewModel = hiltViewModel()
        val state by vm.state.collectAsStateWithLifecycle()
        val saved = state.settings.engineDefaults.bypassApps
        val shown = (state.writes.pendingApps?.merge(saved) ?: saved).toSet()
        AppsThroughVpnScreen(
            bypass = shown, failure = state.writes.issues.lastOrNull { it.field == SettingField.APPS },
            saving = state.writes.pendingApps != null,
            onChange = { vm.onIntent(SettingsIntent.SetBypassApps(shown, it)) },
            onBack = { navController.popBackStack() },
        )
    }
    composable(Dest.Diag.route) { entry ->
        val vm: DiagViewModel = hiltViewModel()
        LaunchedEffect(entry) {
            entry.savedStateHandle.remove<Long>("journal_moment")?.let(vm.tape::focus)
        }
        val state by vm.state.collectAsStateWithLifecycle()
        DiagScreen(
            state = state,
            onIntent = vm::onIntent,
            onBack = { navController.popBackStack() },
            events = vm.events,
            onOpenNetwork = { navController.navigate(Dest.Network.route) },
            readSessionJournal = vm::sessionJournal,
            deck = vm.tape,
            exitNames = homeViewModel::siteExitNames,
            onOpenTrace = { navController.navigate(Dest.Trace.route) { launchSingleTop = true } },
            onCheckSite = onCheckSite,
        )
    }
    composable(Dest.Network.route) {
        NetworkObservationRoute(onBack = { navController.popBackStack() })
    }
    composable(
        Dest.Routes.route,
        arguments = listOf(navArgument("profileId") { type = NavType.StringType }),
    ) { routeEntry ->
        val vm: RouteEditorViewModel = hiltViewModel()
        val state by vm.state.collectAsStateWithLifecycle()
        LaunchedEffect(vm) {
            vm.events.collect { event ->
                if (navController.currentBackStackEntry !== routeEntry) return@collect
                when (event) {
                    RouteEditorEvent.Leave -> navController.popBackStack()
                    is RouteEditorEvent.OpenOwner -> navController.navigate(Dest.Routes.of(event.owner)) {
                        popUpTo(Dest.Routes.route) { inclusive = true }
                    }
                }
            }
        }
        val home by homeViewModel.state.collectAsStateWithLifecycle()
        val owners = remember(home.profiles, home.groups) {
            // Use the first membership in the same order as the repository for legacy data.
            val folderOwners = buildMap {
                home.groups.forEach { group ->
                    group.profileIds.forEach { putIfAbsent(it, RouteOwners.group(group.id)) }
                }
            }
            home.profiles.map {
                RouteOwnerChoice(
                    it.id, it.name, routingOwner = folderOwners[it.id] ?: it.id,
                    editable = !SubscriptionFolders.owned(it.subscriptionUrl)
                )
            } +
                home.groups.map { RouteOwnerChoice(RouteOwners.group(it.id), it.name, folder = true) }
        }
        RouteEditorScreen(
            state = state,
            onIntent = vm::onIntent,
            onBack = { navController.popBackStack() },
            owners = owners,
            vpnExceptions = home.settings.engineDefaults.bypassApps,
            readScheme = vm::readScheme, importScheme = vm::importScheme,
            onOwner = { owner ->
                if (owner != state.ownerId && navController.currentBackStackEntry === routeEntry) {
                    navController.navigate(Dest.Routes.of(owner)) { popUpTo(Dest.Routes.route) { inclusive = true } }
                }
            },
        )
    }
    composable(
        Dest.Config.route,
        arguments = listOf(navArgument("profileId") { type = NavType.StringType }),
    ) { configEntry ->
        val vm: ConfigEditorViewModel = hiltViewModel()
        val state by vm.state.collectAsStateWithLifecycle()
        val profileId = configEntry.arguments?.getString("profileId").orEmpty()
        var refreshRoutes by rememberSaveable(profileId) { mutableStateOf(false) }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
            if (refreshRoutes) {
                refreshRoutes = false
                vm.onIntent(ConfigEditorIntent.Reload)
            }
        }
        ConfigEditorScreen(
            state = state,
            onIntent = vm::onIntent,
            onBack = { navController.popBackStack() },
            onOpenRoutes = {
                refreshRoutes = true
                navController.navigate(Dest.Routes.of(profileId))
            },
            events = vm.events,
            onOpenCopy = { copyId ->
                if (navController.currentBackStackEntry === configEntry && vm.state.value.canUseSubscription) {
                    // A distinct back-stack entry owns its own draft and selected outlet.
                    navController.navigate(Dest.Config.of(copyId))
                }
            },
        )
    }
}
