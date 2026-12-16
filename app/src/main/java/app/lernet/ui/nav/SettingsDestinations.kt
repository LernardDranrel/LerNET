package app.lernet.ui.nav

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import app.lernet.engine.site.SiteObservation
import app.lernet.ui.diag.DiagNavigation
import app.lernet.ui.diag.DiagScreen
import app.lernet.ui.diag.DiagViewModel
import app.lernet.ui.diag.JournalSource
import app.lernet.ui.home.HomeViewModel
import app.lernet.ui.network.NetworkObservationRoute
import app.lernet.ui.settings.AppsThroughVpnScreen
import app.lernet.ui.settings.SettingField
import app.lernet.ui.settings.SettingsIntent
import app.lernet.ui.settings.SettingsNavigation
import app.lernet.ui.settings.SettingsScreen
import app.lernet.ui.settings.SettingsViewModel

internal fun NavGraphBuilder.settingsDestinations(
    navController: NavHostController,
    onShareLogs: () -> Unit,
    isExpert: () -> Boolean,
) {
    composable(Dest.Settings.route) {
        val vm: SettingsViewModel = hiltViewModel()
        val state by vm.state.collectAsStateWithLifecycle()
        SettingsScreen(
            state = state,
            onIntent = vm::onIntent,
            navigation = SettingsNavigation(
                onBack = { navController.popBackStack() },
                onShareLogs = onShareLogs,
                onOpenDiag = { navController.navigate(Dest.Diag.route) },
                onOpenNetwork = { navController.navigate(Dest.Network.route) { launchSingleTop = true } },
                onOpenApps = { navController.navigate(Dest.Apps.route) { launchSingleTop = true } },
            ),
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
}

internal fun NavGraphBuilder.observationDestinations(
    navController: NavHostController,
    homeViewModel: HomeViewModel,
    onCheckSite: (SiteObservation) -> Unit,
) {
    composable(Dest.Diag.route) { entry ->
        val vm: DiagViewModel = hiltViewModel()
        LaunchedEffect(entry) {
            entry.savedStateHandle.remove<Long>(Dest.Diag.MOMENT)?.let(vm.tape::focus)
        }
        val state by vm.state.collectAsStateWithLifecycle()
        DiagScreen(
            state = state,
            onIntent = vm::onIntent,
            navigation = DiagNavigation(
                { navController.popBackStack() },
                onOpenNetwork = { navController.navigate(Dest.Network.route) },
                onOpenTrace = { navController.navigate(Dest.Trace.route) { launchSingleTop = true } },
                onCheckSite = onCheckSite,
            ),
            source = JournalSource(
                vm.events,
                readSessionJournal = vm::sessionJournal,
                exitNames = homeViewModel.diagnostics::siteExitNames,
            ),
            deck = vm.tape,
        )
    }
    composable(Dest.Network.route) {
        NetworkObservationRoute(onBack = { navController.popBackStack() })
    }
}
