package app.lernet.ui.nav

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import app.lernet.engine.ConnectionState
import app.lernet.engine.site.SiteCheck
import app.lernet.engine.site.SiteObservation
import app.lernet.ui.controls.SiteCheckNavigation
import app.lernet.ui.controls.SiteCheckSource
import app.lernet.ui.controls.SiteCheckWorkspace
import app.lernet.ui.diag.siteObservation
import app.lernet.ui.expert.ExpertNavigation
import app.lernet.ui.expert.ExpertRoute
import app.lernet.ui.home.HomeLibraryNavigation
import app.lernet.ui.home.HomeNavigation
import app.lernet.ui.home.HomeReadings
import app.lernet.ui.home.HomeScreen
import app.lernet.ui.home.homeRouteOwnerId
import app.lernet.ui.motion.motionTween
import app.lernet.ui.motion.rememberReduceMotion
import app.lernet.ui.status.TraceScreen

@Composable
internal fun AppWorkspace.AppNavHost(archives: WorkspaceArchives, onShareLogs: () -> Unit, showCrashBanner: Boolean) {
    val reduceMotion = rememberReduceMotion()
    var pendingInput by remember { mutableStateOf("") }
    val siteScope = rememberCoroutineScope()
    var siteCheck by remember { mutableStateOf<SiteCheck?>(null) }
    fun openSite(observation: SiteObservation? = null) {
        siteCheck?.stop()
        siteCheck = SiteCheck(siteScope, observation?.let { homeViewModel.diagnostics.siteExitNames()?.apply(it) ?: it })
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
            HomePage(
                archives, showCrashBanner,
                onFirstImport = { pendingInput = it },
                onCheckSite = { openSite() },
            )
        }
        composable(Dest.Expert.route) { ExpertPage() }
        composable(Dest.Trace.route) {
            TraceScreen(
                homeState, homeViewModel.diagnostics::refreshHop, homeViewModel.diagnostics::cancelHop,
                onBack = { navController.popBackStack() },
                onJournal = { navController.navigate(Dest.Diag.route) { launchSingleTop = true } }
            )
        }
        composable(Dest.SiteCheck.route) { SitePage(siteCheck) }
        importDestination(navController, homeViewModel) { pendingInput.also { pendingInput = "" } }
        settingsDestinations(navController, onShareLogs, expert::isExpert)
        observationDestinations(navController, homeViewModel) { openSite(it) }
        routesDestination(navController, homeViewModel)
        configDestination(navController)
    }
}

@Composable
private fun AppWorkspace.HomePage(
    archives: WorkspaceArchives,
    showCrashBanner: Boolean,
    onFirstImport: (String) -> Unit,
    onCheckSite: () -> Unit,
) {
    val reading by homeViewModel.diagnostics.pathReading.collectAsStateWithLifecycle()
    HomeScreen(
        state = homeState,
        onIntent = homeViewModel::onIntent,
        navigation = HomeNavigation(
            HomeLibraryNavigation(
                drawer::openLibrary,
                onChooseSource = drawer::chooseSource,
                onAddConfig = ::addConfig,
                onFirstImport = {
                    onFirstImport(it)
                    addConfig()
                },
                onRestore = archives.restore,
                onOpenConfig = { profile -> navController.navigate(Dest.Config.of(profile)) { launchSingleTop = true } },
                onOpenRoutes = { owner -> navController.navigate(Dest.Routes.of(owner)) { launchSingleTop = true } },
            ),
            onOpenSettings = { navController.navigate(Dest.Settings.route) },
            onOpenDiag = { navController.navigate(Dest.Diag.route) },
            onOpenExpert = { navController.navigate(Dest.Expert.route) { launchSingleTop = true } },
            onOpenTrace = { navController.navigate(Dest.Trace.route) { launchSingleTop = true } },
            onOpenNetwork = { navController.navigate(Dest.Network.route) { launchSingleTop = true } },
            onCheckSite = onCheckSite,
            onJournalAt = { at ->
                navController.navigate(Dest.Diag.route)
                navController.currentBackStackEntry?.savedStateHandle?.set(Dest.Diag.MOMENT, at)
            },
        ),
        readings = HomeReadings(
            homeViewModel.diagnostics::refreshHop,
            onCancelHop = homeViewModel.diagnostics::cancelHop,
            sessionTrail = homeViewModel.diagnostics.sessionTrail,
            boostRuntime = homeViewModel.diagnostics.boostRuntime,
            pathReading = reading,
        ),
        expertControl = expert.control,
        showCrashBanner = showCrashBanner,
    )
}

@Composable
private fun AppWorkspace.ExpertPage() {
    ExpertRoute(
        simpleActive = homeState.snapshot.state in setOf(
            ConnectionState.CONNECTED,
            ConnectionState.CONNECTING,
            ConnectionState.RECONNECTING
        ),
        reviewArchive = { homeViewModel.archives.importTransfer(it, expert = true) },
        navigation = ExpertNavigation(
            onVpn = {
                navController.navigate(Dest.Home.route) {
                    popUpTo(Dest.Home.route) { inclusive = true }
                    launchSingleTop = true
                }
            },
            selectedSection = expert.section,
            onSectionChange = { expert.section = it },
            onOpenDrawer = drawer::openLibrary,
            onSettings = { navController.navigate(Dest.Settings.route) { launchSingleTop = true } },
            onOpenDiag = { navController.navigate(Dest.Diag.route) { launchSingleTop = true } },
            onNetwork = { navController.navigate(Dest.Network.route) { launchSingleTop = true } },
            frameAnimateIn = true,
        ),
    )
}

@Composable
private fun AppWorkspace.SitePage(siteCheck: SiteCheck?) {
    val rows by homeViewModel.diagnostics.siteRows.collectAsStateWithLifecycle()
    val recent = remember(rows, homeState.snapshot.runningSinceEpochMs, homeState.profiles) {
        val labels = homeViewModel.diagnostics.siteExitNames()
        rows.asReversed().mapNotNull { it.siteObservation()?.let { entry -> labels?.apply(entry) ?: entry } }
    }
    val owner = homeRouteOwnerId(homeState)
    SiteCheckWorkspace(
        null,
        recent,
        SiteCheckSource(
            readContext = homeViewModel.diagnostics::siteContext,
            readSession = homeViewModel.diagnostics::siteProbeSession,
            sourceVersion = homeState.profiles to homeState.groups,
        ),
        SiteCheckNavigation(
            onBack = { navController.popBackStack() },
            onOpenJournal = {
                if (navController.previousBackStackEntry?.destination?.route == Dest.Diag.route) {
                    navController.popBackStack()
                } else {
                    navController.navigate(Dest.Diag.route) { launchSingleTop = true }
                }
            },
            onOpenRules = owner?.let { routeOwner ->
                { navController.navigate(Dest.Routes.of(routeOwner)) { launchSingleTop = true } }
            },
        ),
        retainedCheck = siteCheck,
    )
}
