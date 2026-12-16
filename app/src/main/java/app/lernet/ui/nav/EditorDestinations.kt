package app.lernet.ui.nav

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import app.lernet.config.repo.RouteOwners
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.ui.config.ConfigEditorIntent
import app.lernet.ui.config.ConfigEditorScreen
import app.lernet.ui.config.ConfigEditorViewModel
import app.lernet.ui.home.HomeUiState
import app.lernet.ui.home.HomeViewModel
import app.lernet.ui.importcfg.ImportIntent
import app.lernet.ui.importcfg.ImportScreen
import app.lernet.ui.importcfg.ImportViewModel
import app.lernet.ui.routes.RouteEditorEvent
import app.lernet.ui.routes.RouteEditorScreen
import app.lernet.ui.routes.RouteEditorSources
import app.lernet.ui.routes.RouteEditorViewModel
import app.lernet.ui.routes.RouteOwnerChoice

internal fun NavGraphBuilder.importDestination(
    navController: NavHostController,
    homeViewModel: HomeViewModel,
    takeInput: () -> String,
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
}

internal fun NavGraphBuilder.routesDestination(navController: NavHostController, homeViewModel: HomeViewModel) {
    composable(
        Dest.Routes.route,
        arguments = listOf(navArgument(PROFILE_ID_ARGUMENT) { type = NavType.StringType }),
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
        val owners = remember(home.profiles, home.groups) { home.routeOwnerChoices() }
        RouteEditorScreen(
            state = state,
            onIntent = vm::onIntent,
            onBack = { navController.popBackStack() },
            sources = RouteEditorSources(
                owners = owners,
                onOwner = { owner ->
                    if (owner != state.ownerId && navController.currentBackStackEntry === routeEntry) {
                        navController.navigate(Dest.Routes.of(owner)) { popUpTo(Dest.Routes.route) { inclusive = true } }
                    }
                },
                readScheme = vm::readScheme,
                importScheme = vm::importScheme,
            ),
            vpnExceptions = home.settings.engineDefaults.bypassApps,
        )
    }
}

private fun HomeUiState.routeOwnerChoices(): List<RouteOwnerChoice> {
    // Use the first membership in the same order as the repository for legacy data.
    val folderOwners = buildMap {
        groups.forEach { group ->
            group.profileIds.forEach { putIfAbsent(it, RouteOwners.group(group.id)) }
        }
    }
    return profiles.map {
        RouteOwnerChoice(
            it.id, it.name, routingOwner = folderOwners[it.id] ?: it.id,
            editable = !SubscriptionFolders.owned(it.subscriptionUrl)
        )
    } +
        groups.map { RouteOwnerChoice(RouteOwners.group(it.id), it.name, folder = true) }
}

internal fun NavGraphBuilder.configDestination(navController: NavHostController) {
    composable(
        Dest.Config.route,
        arguments = listOf(navArgument(PROFILE_ID_ARGUMENT) { type = NavType.StringType }),
    ) { configEntry ->
        val vm: ConfigEditorViewModel = hiltViewModel()
        val state by vm.state.collectAsStateWithLifecycle()
        val profileId = configEntry.arguments?.getString(PROFILE_ID_ARGUMENT).orEmpty()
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
